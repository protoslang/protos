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
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** CLI output, including exact LF bytes, against the portable native-backend fixtures. */
final class ProtosNumberTextCliTest {
    @Test
    void numericPrintAndLibraryTextMatchPortableGoldenVectors() throws Exception {
        StringBuilder program = new StringBuilder("Text: import(\"std:text\")\n");
        StringBuilder expected = new StringBuilder();
        for (String line : Files.readAllLines(Path.of(
                "protos/tests/conformance/library/text/number-text-vectors.tsv"), StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] fields = line.split("\t", -1);
            assertEquals(2, fields.length, line);
            program.append("print(").append(fields[0]).append(")\n")
                    .append("print(Text.numberText(").append(fields[0]).append("))\n");
            expected.append(fields[1]).append('\n').append(fields[1]).append('\n');
        }
        assertFalse(expected.isEmpty());
        assertOutput(program.toString(), expected.toString());
    }

    @Test
    void collectionLeavesUseNumericTextWithoutChangingNonnumericOutputOrPrintReturn() {
        assertOutput("""
                print([5e-324, -0.0, 1 / 2, Complex(1, 2.0), [1e23], "x", null, true])
                print(%{ 5e-324: -0.0 })
                keys: IdentityMap()
                keys[5e-324] = Complex(1, 2.0)
                print(keys)
                cycle: [null, 5e-324]
                cycle[0] = cycle
                print(cycle)
                print(print("raw") === null)
                print(Error.handle(() => { print() }, error => "arity"))
                """, """
                [5.0E-324, -0.0, 1/2, Complex(1, 2.0), [1.0E23], "x", null, true]
                {5.0E-324: -0.0}
                IdentityMap{5.0E-324: Complex(1, 2.0)}
                [<cycle>, 5.0E-324]
                raw
                true
                arity
                """);
    }

    private static void assertOutput(String program, String expected) {
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int status = new ProtosCli().run(new String[] {"--restricted", "-e", program},
                InputStream.nullInputStream(), new PrintStream(stdout), new PrintStream(stderr));
        assertEquals(0, status, () -> stderr.toString(StandardCharsets.UTF_8));
        assertEquals("", stderr.toString(StandardCharsets.UTF_8));
        assertEquals(expected, stdout.toString(StandardCharsets.UTF_8));
    }
}
