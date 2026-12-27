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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.protoslang.protos.semantic.ast.CanonicalExpression;
import com.protoslang.protos.semantic.ast.CanonicalLiteral;
import com.protoslang.protos.semantic.ast.CanonicalReturn;
import com.protoslang.protos.semantic.ast.CanonicalSequence;
import com.protoslang.protos.source.SourceSpan;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * PERF098: a loop with a large body clears the operand slots above it before
 * it branches back; a small loop does not pay for it. Whether Truffle accepts
 * the compiled loop depends on timing, so these tests check the emitted
 * bytecode and the result, not the on-stack replacement itself.
 */
final class ProtosPerf098LoopOperandSlotsTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final String STEP = "        total = total + i\n";

    @TempDir
    Path directory;

    @Test
    void largeLoopClearsOperandSlotsOnce() throws Exception {
        // The nested loop is small: only the outer one clears.
        String nested = "        j: 0\n        while(j < 2) { j = j + 1 }\n";
        assertLoop(nested + STEP.repeat(100), 4500, 1);
    }

    @Test
    void smallLoopDoesNotClearOperandSlots() throws Exception {
        assertLoop(STEP, 45, 0);
    }

    @Test
    void commentsDoNotMakeALoopLarge() throws Exception {
        assertLoop("        // comment\n".repeat(500) + STEP, 45, 0);
    }

    @Test
    void sizeCountsEveryExpressionAndStopsAtTheLimit() {
        SourceSpan span = new SourceSpan(0, 1);
        CanonicalLiteral literal = new CanonicalLiteral(CanonicalLiteral.Kind.NUMBER, "1", span);
        CanonicalExpression expression = new CanonicalSequence(
                List.of(literal, new CanonicalReturn(literal, span)), span);

        assertTrue(CanonicalExpressionSize.isAtLeast(expression, 1));
        assertTrue(CanonicalExpressionSize.isAtLeast(expression, 4));
        assertFalse(CanonicalExpressionSize.isAtLeast(expression, 5));
    }

    /* Runs ten iterations of {@code body} and counts the clearing operations of its root. */
    private void assertLoop(String body, int expected, long clears) throws Exception {
        Path source = directory.resolve("loop.protos");
        Files.writeString(
                source,
                "run: () => {\n    i: 0\n    total: 0\n    while(i < 10) {\n"
                        + body
                        + "        i = i + 1\n    }\n    total\n}\n",
                StandardCharsets.UTF_8);
        try (ProtosStandaloneHostedSession session =
                ProtosStandaloneHostedSession.open(CORE, source)) {
            assertEquals(
                    ProtosExecutionOutcome.State.COMPLETED, session.initialOutcome().state());
            var prepared = session.prepareTopLevel("run");
            ProtosBytecodeRootNode root = assertInstanceOf(
                    ProtosBytecodeRootNode.class,
                    prepared.hostExecutableForTesting().target.getRootNode());

            assertEquals(
                    clears,
                    root.getBytecodeNode().getInstructionsAsList().stream()
                            .filter(instruction ->
                                    instruction.getName().contains("ClearOperandSlots"))
                            .count());
            assertEquals(expected, prepared.executable().execute().asInt());
        }
    }
}
