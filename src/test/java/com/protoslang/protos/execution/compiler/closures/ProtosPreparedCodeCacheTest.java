/*
 * THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
 * ("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. ANY USE, PUBLIC
 * DISPLAY, PUBLIC PERFORMANCE, REPRODUCTION OR DISTRIBUTION OF, OR PREPARATION OF
 * DERIVATIVE WORKS BASED ON, THE LICENSED WORK CONSTITUTES RECIPIENT'S ACCEPTANCE
 * OF THIS LICENSE AND ITS TERMS, WHETHER OR NOT SUCH RECIPIENT READS THE TERMS OF
 * THE LICENSE. "LICENSED WORK" AND "RECIPIENT" ARE DEFINED IN THE LICENSE. A COPY
 * OF THE LICENSE IS LOCATED IN THE TEXT FILE ENTITLED "LICENSE.TXT" ACCOMPANYING
 * THE CONTENTS OF THIS FILE. IF A COPY OF THE LICENSE DOES NOT ACCOMPANY THIS
 * FILE, A COPY OF THE LICENSE MAY ALSO BE OBTAINED AT THE FOLLOWING WEB SITE:
 * https://github.com/protoslang/protos
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
 * the specific language governing rights and limitations under the License.
 */

package com.protoslang.protos.execution;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/** The per-user disk cache of prepared code (PLAT090-C). */
@EnabledOnOs(OS.LINUX)
final class ProtosPreparedCodeCacheTest {
    /** Captures, a caret return and callbacks that reach the slow path of prepared code. */
    private static final String PROGRAM = """
            custom: { ifTrue: (callback) => callback() }
            leave: (flag, x) => {
                flag.ifTrue(() => { ^(x + 2) })
                0
            }
            counter: (n) => {
                count: n
                () => { count = count + 1; count }
            }
            next: counter(4)
            next()
            leave(custom, 40) * 100 + leave(true, 0) * 10 + next()
            """;
    private static final int RESULT = 4226;

    private static final String FAILING = """
            fail: (x) => {
                x.doesNotExist()
            }
            fail(1)
            """;

    /** An unmodified time that no write of these tests can produce. */
    private static final FileTime OLD = FileTime.fromMillis(1_000_000_000_000L);

    @TempDir Path temporary;
    private Path cache;
    private Path program;

    /** The launcher starts Core before it compiles a program; an embedded Context, afterwards. */
    @BeforeAll
    static void publishTheStandardObject() {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.eval(ProtosLanguage.ID, "0");
        }
    }

    @BeforeEach
    void writeProgram() throws Exception {
        cache = temporary.resolve("user").resolve("protos").resolve("code");
        program = temporary.resolve("program.protos");
        Files.writeString(program, PROGRAM);
    }

    @Test
    void aSecondLaunchUsesTheKeptCode() throws Exception {
        assertEquals(RESULT, run());
        Path entry = onlyEntry();
        assertEquals(
                "rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(entry)));
        assertEquals("rwx------",
                PosixFilePermissions.toString(Files.getPosixFilePermissions(entry.getParent())));
        Files.setLastModifiedTime(entry, OLD);

        assertEquals(RESULT, run());
        assertUsed(entry);
    }

    @Test
    void anEditedSourceHasItsOwnCode() throws Exception {
        assertEquals(RESULT, run());
        Files.writeString(program, PROGRAM.replace("* 10 +", "* 20 +"));
        assertEquals(RESULT + 20, run());
        assertEquals(2, entries().size());
    }

    @Test
    void damagedEntriesAreReplaced() throws Exception {
        assertEquals(RESULT, run());
        Path entry = onlyEntry();
        byte[] good = Files.readAllBytes(entry);
        byte[] changed = good.clone();
        changed[good.length / 2] ^= 1;
        byte[] truncated = Arrays.copyOf(good, good.length - 1);
        for (byte[] damaged : List.of(new byte[0], new byte[] {1}, truncated, changed)) {
            Files.write(entry, damaged);
            assertEquals(RESULT, run());
            assertArrayEquals(good, Files.readAllBytes(entry));
        }
    }

    @Test
    void codeThatOthersCouldHaveWrittenIsNotUsed() throws Exception {
        assertEquals(RESULT, run());
        Path entry = onlyEntry();

        Files.setPosixFilePermissions(entry, PosixFilePermissions.fromString("rw-rw----"));
        Files.setLastModifiedTime(entry, OLD);
        assertEquals(RESULT, run());
        assertReplaced(entry);

        Path elsewhere = temporary.resolve("elsewhere.bin");
        Files.move(entry, elsewhere);
        Files.createSymbolicLink(entry, elsewhere);
        assertEquals(RESULT, run());
        assertFalse(Files.isSymbolicLink(entry));

        Files.setPosixFilePermissions(
                entry.getParent(), PosixFilePermissions.fromString("rwxrwxrwx"));
        Files.setLastModifiedTime(entry, OLD);
        Files.write(entry, new byte[] {1});
        Files.setLastModifiedTime(entry, OLD);
        assertEquals(RESULT, run());
        assertArrayEquals(new byte[] {1}, Files.readAllBytes(entry));
    }

    @Test
    void aDirectoryThatCannotBeCreatedIsIgnored() throws Exception {
        Files.writeString(temporary.resolve("user"), "a file");
        assertEquals(RESULT, run());
        assertEquals("a file", Files.readString(temporary.resolve("user")));
    }

    @Test
    void failuresAreTheSame() throws Exception {
        Files.writeString(program, FAILING);
        List<String> lowered = failure();
        Path entry = onlyEntry();
        Files.setLastModifiedTime(entry, OLD);
        assertEquals(lowered, failure());
        assertUsed(entry);
    }

    @Test
    void sourceTextAndInvalidFilesAreNotKept() throws Exception {
        try (Context context = context()) {
            assertEquals(RESULT, context.eval(ProtosLanguage.ID, PROGRAM).asInt());
        }
        Files.writeString(program, "f(\n");
        assertThrows(PolyglotException.class, this::run);
        assertTrue(entries().isEmpty());
    }

    @Test
    void anEmbeddedContextKeepsNothingByDefault() throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            assertEquals(RESULT, context.eval(source()).asInt());
        }
        assertTrue(entries().isEmpty());
    }

    @Test
    void simultaneousLaunchesAgree() throws Exception {
        int launches = 4;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService threads = Executors.newFixedThreadPool(launches);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int launch = 0; launch < launches; launch++) {
                results.add(threads.submit(() -> {
                    start.await();
                    return run();
                }));
            }
            start.countDown();
            for (Future<Integer> result : results) {
                assertEquals(RESULT, result.get());
            }
        } finally {
            threads.shutdownNow();
        }
        Path entry = onlyEntry();
        Files.setLastModifiedTime(entry, OLD);
        assertEquals(RESULT, run());
        assertUsed(entry);
    }

    @Test
    void theOldestFilesLeaveAFullCache() throws Exception {
        assertEquals(RESULT, run());
        Path entry = onlyEntry();
        long size = Files.size(entry);
        Path otherBuild = Files.createDirectory(cache.resolve("other"));
        Path oldest = Files.write(otherBuild.resolve("a.bin"), new byte[(int) size]);
        Path abandoned = Files.write(otherBuild.resolve("b.tmp"), new byte[(int) size]);
        Path unrelated = Files.write(otherBuild.resolve("notes"), new byte[1]);
        Files.setLastModifiedTime(oldest, OLD);
        Files.setLastModifiedTime(abandoned, FileTime.fromMillis(OLD.toMillis() + 1));

        // The fourth entry does not fit; two must go to leave a quarter of the limit free.
        write(new ProtosPreparedCodeCache(cache, 4 * size - 4));

        assertFalse(Files.exists(oldest));
        assertFalse(Files.exists(abandoned));
        assertTrue(Files.exists(unrelated));
        assertTrue(Files.exists(entry));

        write(new ProtosPreparedCodeCache(cache.resolveSibling("small"), size - 1));
        assertTrue(entries(cache.resolveSibling("small")).isEmpty());
    }

    @Test
    void theLauncherUsesTheCacheDirectoryOfTheUser() {
        assertEquals(Path.of("/c/protos/code"),
                ProtosToolchainRoots.codeCacheOrNull(Map.of("XDG_CACHE_HOME", "/c", "HOME", "/h")));
        assertEquals(Path.of("/h/.cache/protos/code"),
                ProtosToolchainRoots.codeCacheOrNull(Map.of("XDG_CACHE_HOME", "", "HOME", "/h")));
        assertNull(ProtosToolchainRoots.codeCacheOrNull(
                Map.of("XDG_CACHE_HOME", "relative", "HOME", "/h")));
        assertNull(ProtosToolchainRoots.codeCacheOrNull(Map.of()));
        assertNull(ProtosToolchainRoots.codeCacheOrNull(
                Map.of("PROTOS_CODE_CACHE", "off", "HOME", "/h")));
    }

    /** Lowers the program again and keeps it in {@code target}. */
    private void write(ProtosPreparedCodeCache target) throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                var source = com.oracle.truffle.api.source.Source
                        .newBuilder(ProtosLanguage.ID, PROGRAM, "program.protos").build();
                target.write(
                        ProtosLanguageContext.current().languageForRuntime()
                                .lowerModule(source, true),
                        source);
            } finally {
                context.leave();
            }
        }
    }

    private int run() throws Exception {
        try (Context context = context()) {
            return context.eval(source()).asInt();
        }
    }

    /** The message and the guest positions of the failure of the program. */
    private List<String> failure() throws Exception {
        try (Context context = context()) {
            Source source = source();
            PolyglotException failure =
                    assertThrows(PolyglotException.class, () -> context.eval(source));
            List<String> description = new ArrayList<>();
            description.add(failure.getMessage());
            description.add(String.valueOf(failure.getSourceLocation()));
            for (PolyglotException.StackFrame frame : failure.getPolyglotStackTrace()) {
                if (frame.isGuestFrame()) {
                    description.add(frame.getRootName() + " " + frame.getSourceLocation());
                }
            }
            return description;
        }
    }

    private Context context() {
        return Context.newBuilder(ProtosLanguage.ID)
                .option("protos.CodeCache", cache.toString())
                .build();
    }

    private Source source() throws Exception {
        return Source.newBuilder(ProtosLanguage.ID, program.toFile()).build();
    }

    private static void assertUsed(Path entry) throws Exception {
        assertEquals(OLD, Files.getLastModifiedTime(entry));
    }

    private static void assertReplaced(Path entry) throws Exception {
        assertTrue(Files.getLastModifiedTime(entry).compareTo(OLD) > 0);
    }

    private Path onlyEntry() throws Exception {
        List<Path> entries = entries();
        assertEquals(1, entries.size(), entries::toString);
        return entries.get(0);
    }

    private List<Path> entries() throws Exception {
        return entries(cache);
    }

    private static List<Path> entries(Path directory) throws Exception {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (Stream<Path> tree = Files.walk(directory)) {
            return tree.filter(Files::isRegularFile).toList();
        }
    }
}
