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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** I282 / D333-B: {@code print} writes the text that each value answers to {@code toString}. */
final class ProtosPrintTextCliTest {
    private record Result(int code, String stdout, String stderr) {}

    @Test
    void printSendsToStringOnceAndWritesAStringAsItIs() {
        assertOutput("""
                calls: 0
                point: { toString: () => { calls = calls + 1; "(3, 4)" } }
                print(point)
                print(calls)
                print([point, "a"])
                print(calls)
                print("a \\"b\\"")
                print({})
                print(null)
                print(Path.relative().child("a").child("b"))
                print((() => { 1 }).future())
                """, """
                (3, 4)
                1
                [(3, 4), "a"]
                2
                a "b"
                <object>
                null
                a/b
                <future>
                """, "--restricted");
    }

    @Test
    void failureOfToStringLeavesPrintAndWritesNothing() {
        assertOutput("""
                failure: Error {}
                caught: (value) => { Error.handle(() => { print(value); "printed" }, error => error) }
                print(caught({ toString: () => { failure.signal() } }) === failure)
                print(caught([1, 2, { toString: () => { failure.signal() } }]) === failure)
                print(caught({ toString: () => { 42 } }) === "printed")
                print(caught({ toString: () => { null } }) === "printed")
                print(caught({ toString: () => { ("text") {} } }) === "printed")
                print({ toString: () => { (() => { "waited" }).future().value() } })
                """, """
                true
                true
                false
                false
                false
                waited
                """, "--restricted");
    }

    @Test
    void uncaughtErrorReportDoesNotSendToString() {
        Result result = run(
                "Loud: Error { toString: () => { print(\"sent\"); \"loud\" } }\nLoud().signal()",
                "--restricted");

        assertNotEquals(0, result.code());
        assertEquals("", result.stdout());
    }

    @Test
    void capabilitiesShowOnlyTheirFamily(@TempDir Path directory) throws Exception {
        Files.writeString(directory.resolve("secret.txt"), "content");
        assertOutput("""
                IpAddress: import("std:network/ip_addresses").IpAddress
                IpEndpoint: import("std:network/ip_endpoints").IpEndpoint
                loopback: IpAddress(4, 2130706433)
                print([process, process.stdout(), process.stdoutEncoding(), process.environment()])
                print([filesystem, hostPaths, network, resolver, execution, entropy, clock, timing])
                file: filesystem.open(Path.relative().child("secret.txt")).value()
                print(file)
                file.close().value()
                print(file)
                listener: network.listenTcp(ipVersion: 4, address: loopback, port: null).value()
                (() => {
                    accepting: listener.accept()
                    client: network.connectTcp(IpEndpoint(loopback, listener.localPort())).value()
                    server: accepting.value()
                    print([listener, client, server])
                    server.close().value()
                    client.close().value()
                }).ensure(() => { listener.close().value() })
                """, """
                [<process>, <process-stream>, <encoding>, <environment>]
                [<filesystem>, <host-paths>, <network>, <resolver>, <execution>, <entropy>, <clock>, <timing>]
                <file>
                <file>
                [<tcp-listener>, <tcp-connection>, <tcp-connection>]
                """,
                "--allow-network", "--allow-resolver", "--allow-entropy", "--allow-clock",
                "--allow-timing", "--allow-execution", "--allow-host-paths",
                "--allow-filesystem=" + directory, "--filesystem-mode=portable");
    }

    private static void assertOutput(String program, String expected, String... options) {
        Result result = run(program, options);
        assertEquals(0, result.code(), result.stderr());
        assertEquals("", result.stderr());
        assertEquals(expected, result.stdout());
    }

    private static Result run(String program, String... options) {
        String[] arguments = new String[options.length + 2];
        System.arraycopy(options, 0, arguments, 0, options.length);
        arguments[options.length] = "-e";
        arguments[options.length + 1] = program;
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int code = new ProtosCli().run(arguments, InputStream.nullInputStream(),
                new PrintStream(stdout, true, StandardCharsets.UTF_8),
                new PrintStream(stderr, true, StandardCharsets.UTF_8));
        return new Result(
                code, stdout.toString(StandardCharsets.UTF_8), stderr.toString(StandardCharsets.UTF_8));
    }
}
