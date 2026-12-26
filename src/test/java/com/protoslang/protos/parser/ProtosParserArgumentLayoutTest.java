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

package com.protoslang.protos.parser;

import com.protoslang.protos.execution.ProtosTestFrontend;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.protoslang.protos.parser.ast.SurfaceCall;
import com.protoslang.protos.parser.ast.SurfaceExpression;
import com.protoslang.protos.parser.ast.SurfaceSequence;
import com.protoslang.protos.parser.ast.SurfaceSuperSend;
import org.junit.jupiter.api.Test;

class ProtosParserArgumentLayoutTest {
    @Test
    void callAllowsLayoutOnlyAtGrammarDefinedArgumentListPositions() {
        SurfaceCall call = assertInstanceOf(
                SurfaceCall.class,
                only("f(\n  a,\n\n  b\n)"));
        assertEquals(2, call.arguments().size());

        assertThrows(ParseError.class, () -> only("f(a\n, b)"));
    }

    @Test
    void superSendAllowsLayoutOnlyAtGrammarDefinedArgumentListPositions() {
        SurfaceSuperSend send = assertInstanceOf(
                SurfaceSuperSend.class,
                only("super.message(\n  a,\n\n  b\n)"));
        assertEquals(2, send.arguments().size());

        assertThrows(ParseError.class, () -> only("super.message(a\n, b)"));
    }

    @Test
    void layoutBeforeClosingParenthesisRemainsValid() {
        SurfaceCall call = assertInstanceOf(
                SurfaceCall.class,
                only("f(a\n)"));
        assertEquals(1, call.arguments().size());

        SurfaceSuperSend send = assertInstanceOf(
                SurfaceSuperSend.class,
                only("super.message(a\n)"));
        assertEquals(1, send.arguments().size());
    }

    private SurfaceExpression only(String source) {
        SurfaceSequence program = ProtosTestFrontend.parse(source);
        assertEquals(1, program.expressions().size());
        return program.expressions().get(0);
    }
}
