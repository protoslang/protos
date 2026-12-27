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
package com.protoslang.protos.cli;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** I233 / D322-C: {@code std:io/host_files} over the real {@code hostPaths} grant. */
@org.junit.jupiter.api.parallel.Isolated
final class ProtosHostFilesCliTest {
    /** Binds {@code base} to the test directory and reports the category of a failure. */
    private static final String PRELUDE =
            """
            HostFiles: import("std:io/host_files")
            base: process.args()[0]
            attempt: (body) => {
                IOError.handle(() => {
                    InvalidIOArgument.handle(() => { body().value() }, (error) => { "invalid" })
                }, (error) => { "io-error" })
            }
            """;

    @TempDir Path temporary;
    private Path root;

    @BeforeEach
    void requirePosixPaths() throws Exception {
        assumeTrue(File.separatorChar == '/', "the fixture uses POSIX paths and links");
        root = temporary.toRealPath();
    }

    private void assertOutput(String expected, String source) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code =
                new ProtosCli()
                        .run(
                                new String[] {"-e", PRELUDE + source, root.toString()},
                                new ByteArrayInputStream(new byte[0]),
                                new PrintStream(out),
                                new PrintStream(err));
        assertEquals(0, code, err.toString(StandardCharsets.UTF_8));
        assertEquals(expected, out.toString(StandardCharsets.UTF_8));
    }

    @Test
    void theModuleExportsExactlyFiveFunctions() {
        assertOutput(
                "5\ntrue\n",
                """
                print(HostFiles.slotNames().size())
                complete: true
                for(name in ["readText", "readBytes", "writeText", "writeBytes", "createDirectories"]) {
                    complete = complete && HostFiles.hasSlot(name)
                }
                print(complete)
                """);
    }

    @Test
    void textAndBytesRoundTripAndWritingReplacesTheContents() throws Exception {
        assertOutput(
                "true\ntrue\nñ\n3\n",
                """
                file: base + "/note.txt"
                print(HostFiles.writeText(hostPaths, file, "a longer text", Encoding.UTF8).value() === null)
                print(HostFiles.writeText(hostPaths, file, "ñ", Encoding.Latin1).value() === null)
                print(HostFiles.readText(hostPaths, file, Encoding.Latin1).value())
                bytes: Encoding.Latin1.encode("\\u{0}\\u{FF}a")
                written: HostFiles.writeBytes(hostPaths, base + "/data", bytes)
                bytes.add(1)
                written.value()
                print(HostFiles.readBytes(hostPaths, base + "/data").value().size())
                """);
        assertArrayEquals(new byte[] {(byte) 0xF1}, Files.readAllBytes(root.resolve("note.txt")));
        assertArrayEquals(new byte[] {0, (byte) 0xFF, 'a'}, Files.readAllBytes(root.resolve("data")));
    }

    @Test
    void anEncodingFailureChangesNoFile() throws Exception {
        Files.writeString(root.resolve("note.txt"), "kept");
        assertOutput(
                "refused\n",
                """
                print(EncodingError.handle(() => {
                    HostFiles.writeText(hostPaths, base + "/note.txt", "\\u{1F600}", Encoding.Latin1)
                    "written"
                }, (error) => { "refused" }))
                """);
        assertEquals("kept", Files.readString(root.resolve("note.txt")));
    }

    @Test
    void aFinalLinkIsReadOnlyWhenRequestedAndNeverWritten() throws Exception {
        Files.writeString(root.resolve("real.txt"), "real");
        Files.createSymbolicLink(root.resolve("link.txt"), Path.of("real.txt"));
        assertOutput(
                "io-error\nio-error\nreal\n4\nio-error\n",
                """
                link: base + "/link.txt"
                print(attempt(() => HostFiles.readText(hostPaths, link, Encoding.UTF8)))
                print(attempt(() => HostFiles.readBytes(hostPaths, link)))
                print(HostFiles.readText(hostPaths, link, Encoding.UTF8, followLink: true).value())
                print(HostFiles.readBytes(hostPaths, link, followLink: true).value().size())
                print(attempt(() => HostFiles.writeText(hostPaths, link, "x", Encoding.UTF8)))
                """);
        assertEquals("real", Files.readString(root.resolve("real.txt")));
    }

    @Test
    void writingDoesNotCreateDirectoriesAndErrorsAreThoseOfLocate() {
        assertOutput(
                "io-error\nio-error\ninvalid\ninvalid\ninvalid\ninvalid\n",
                """
                bytes: Encoding.UTF8.encode("x")
                print(attempt(() => HostFiles.writeBytes(hostPaths, base + "/absent/x", bytes)))
                print(attempt(() => HostFiles.readBytes(hostPaths, base + "/absent")))
                print(attempt(() => HostFiles.readBytes(hostPaths, "")))
                print(attempt(() => HostFiles.readBytes(hostPaths, base, followLink: 1)))
                print(attempt(() => HostFiles.writeBytes(hostPaths, 1, bytes)))
                print(attempt(() => HostFiles.createDirectories(hostPaths, "")))
                """);
        assertTrue(Files.notExists(root.resolve("absent")));
    }

    @Test
    void createDirectoriesCreatesEveryMissingOneAndAcceptsExistingOnes() throws Exception {
        Files.createDirectories(root.resolve("real/inner"));
        Files.createSymbolicLink(root.resolve("link"), Path.of("real/inner"));
        assertOutput(
                "true\ntrue\ntrue\ntrue\ntrue\n",
                """
                create: (text) => { print(HostFiles.createDirectories(hostPaths, base + text).value() === null) }
                create("/one/two/three")
                create("/one/two/three/")
                create("/link/below//./deep/")
                create("/link/../beside")
                create("/back\\\\slash/x")
                """);
        for (String created :
                new String[] {"one/two/three", "real/inner/below/deep", "real/beside", "back\\slash/x"}) {
            assertTrue(Files.isDirectory(root.resolve(created), LinkOption.NOFOLLOW_LINKS), created);
        }
    }

    @Test
    void createDirectoriesStartsAtTheLaunchDirectory() throws Exception {
        var result =
                ProtosI211StandaloneInterruptionTest.executable(
                        root,
                        "-e",
                        PRELUDE + "HostFiles.createDirectories(hostPaths, base).value()",
                        "relative/deep");
        assertEquals(0, result.code(), result.stderr());
        assertTrue(Files.isDirectory(root.resolve("relative/deep")));
    }

    @Test
    void createDirectoriesRejectsBeforeCreating() throws Exception {
        Files.writeString(root.resolve("file"), "x");
        Files.createSymbolicLink(root.resolve("broken"), Path.of("missing"));
        assertOutput(
                "invalid\nio-error\nio-error\nio-error\nio-error\n",
                """
                create: (text) => { print(attempt(() => HostFiles.createDirectories(hostPaths, base + text))) }
                create("/new/../other")
                create("/file")
                create("/file/x")
                create("/broken")
                create("/broken/x")
                """);
        for (String absent : new String[] {"new", "other", "missing"}) {
            assertFalse(Files.exists(root.resolve(absent), LinkOption.NOFOLLOW_LINKS), absent);
        }
    }
}
