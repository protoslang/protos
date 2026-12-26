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

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.source.Source;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Prepared code of application source files, kept in a private directory of the user so that a
 * later launch does not recognize and lower them again.
 *
 * <p>An entry is one file, {@code <build identity>/<source digest>.bin}: a checksum and the bytes
 * of {@link ProtosPreparedCode}. It is code that will run with the authority of the program. The
 * checksum only detects damage; protection comes from admitting nothing that another user owns
 * or could have written.
 *
 * <p>The cache can disappear or be damaged at any time, so every failure is a miss, and a source
 * whose code cannot be kept simply runs. Entries are published by an atomic rename, without
 * locks: two writers of one name have the same input.
 */
final class ProtosPreparedCodeCache {
    private static final long LIMIT = 128L << 20;
    private static final String ENTRY = ".bin";
    private static final String UNFINISHED = ".tmp";
    private static final int CHECKSUM_LENGTH = 32;
    private static final int WRITABLE_BY_OTHERS = 0022;

    private final Path directory;
    private final long limit;
    /* Bytes in the directory, as far as this process knows; negative until it first writes. */
    private long size = -1;

    ProtosPreparedCodeCache(Path directory) {
        this(directory, LIMIT);
    }

    ProtosPreparedCodeCache(Path directory, long limit) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.limit = limit;
    }

    /** The executable code of {@code source} in {@code language}, or null when none is usable. */
    @TruffleBoundary
    ProtosPreparedCode.Group read(Source source, ProtosLanguage language) {
        try {
            Path entries = entriesOrNull();
            if (entries == null || !isPrivate(entries, "isDirectory")) {
                return null;
            }
            byte[] digest = ProtosPreparedCode.contentDigest(source);
            Path entry = entry(entries, digest);
            if (!isPrivate(entry, "isRegularFile")) {
                return null;
            }
            byte[] content = Files.readAllBytes(entry);
            if (content.length < CHECKSUM_LENGTH) {
                return null;
            }
            byte[] code = Arrays.copyOfRange(content, CHECKSUM_LENGTH, content.length);
            if (!Arrays.equals(
                    checksum(code), 0, CHECKSUM_LENGTH, content, 0, CHECKSUM_LENGTH)) {
                return null;
            }
            return language.preparedGroup(ProtosPreparedCode.read(code, source, digest));
        } catch (IOException | RuntimeException unusable) {
            return null;
        }
    }

    /** Keeps the code of {@code entry}, the root just lowered from {@code source}. */
    @TruffleBoundary
    void write(ProtosBytecodeRootNode entry, Source source) {
        try {
            Path entries = entriesOrNull();
            if (entries == null) {
                return;
            }
            Files.createDirectories(
                    entries,
                    PosixFilePermissions.asFileAttribute(
                            PosixFilePermissions.fromString("rwx------")));
            if (!isPrivate(entries, "isDirectory")) {
                return;
            }
            byte[] code = ProtosPreparedCode.capture(entry, source);
            byte[] content = ByteBuffer.allocate(CHECKSUM_LENGTH + code.length)
                    .put(checksum(code))
                    .put(code)
                    .array();
            if (!makeRoom(content.length)) {
                return;
            }
            // Created readable and writable only by the user.
            Path unfinished = Files.createTempFile(entries, null, UNFINISHED);
            try {
                Files.write(unfinished, content);
                Files.move(
                        unfinished,
                        entry(entries, ProtosPreparedCode.contentDigest(source)),
                        StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(unfinished);
            }
        } catch (IOException | RuntimeException notKept) {
            // The program already has its code.
        }
    }

    private Path entriesOrNull() {
        String build = ProtosPreparedCodeLibrary.buildIdentityOrNull();
        return build == null ? null : directory.resolve(build);
    }

    private static Path entry(Path entries, byte[] digest) {
        return entries.resolve(HexFormat.of().formatHex(digest) + ENTRY);
    }

    private static byte[] checksum(byte[] code) {
        return ProtosPreparedCode.sha256().digest(code);
    }

    /* Whether {@code path} is of the expected type and only the current user can change it. */
    private static boolean isPrivate(Path path, String expectedType) throws IOException {
        Map<String, Object> attributes = Files.readAttributes(
                path, "unix:uid,mode," + expectedType, LinkOption.NOFOLLOW_LINKS);
        // The system lists a process as owned by the user it runs as.
        return Boolean.TRUE.equals(attributes.get(expectedType))
                && ((int) attributes.get("mode") & WRITABLE_BY_OTHERS) == 0
                && attributes.get("uid").equals(
                        Files.getAttribute(Path.of("/proc/self"), "unix:uid"));
    }

    private record Kept(Path file, long size, long modified) {}

    /*
     * Admits {@code added} more bytes. The directory is listed for the first write of a process
     * and when the limit is reached; then the oldest files go, of any build, until a quarter of
     * the limit is free, so that a full cache is not listed for every write.
     */
    private synchronized boolean makeRoom(long added) throws IOException {
        if (added > limit) {
            return false;
        }
        if (size < 0 || size + added > limit) {
            List<Kept> files = files();
            size = files.stream().mapToLong(Kept::size).sum();
            if (size + added > limit) {
                files.sort(Comparator.comparingLong(Kept::modified));
                for (Kept oldest : files) {
                    if (size + added <= limit - limit / 4) {
                        break;
                    }
                    Files.deleteIfExists(oldest.file());
                    size -= oldest.size();
                }
            }
        }
        size += added;
        return true;
    }

    private List<Kept> files() throws IOException {
        List<Kept> files = new ArrayList<>();
        Files.walkFileTree(directory, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                String name = file.getFileName().toString();
                if (attributes.isRegularFile()
                        && (name.endsWith(ENTRY) || name.endsWith(UNFINISHED))) {
                    files.add(new Kept(
                            file, attributes.size(), attributes.lastModifiedTime().toMillis()));
                }
                return FileVisitResult.CONTINUE;
            }

            /* Another process may delete a file that is being listed. */
            @Override
            public FileVisitResult visitFileFailed(Path file, IOException failure) {
                return FileVisitResult.CONTINUE;
            }
        });
        return files;
    }
}
