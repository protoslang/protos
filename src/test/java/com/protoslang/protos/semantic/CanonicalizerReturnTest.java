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

package com.protoslang.protos.semantic;

import com.protoslang.protos.execution.ProtosTestFrontend;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import com.protoslang.protos.parser.ast.SurfaceExpression;
import com.protoslang.protos.parser.ast.SurfaceSequence;
import com.protoslang.protos.semantic.ast.CanonicalLookup;
import com.protoslang.protos.semantic.ast.CanonicalReturn;
import com.protoslang.protos.semantic.ast.CanonicalSend;
import org.junit.jupiter.api.Test;

class CanonicalizerReturnTest {
    private final Canonicalizer canonicalizer = new Canonicalizer();

    @Test
    void lowersNonLocalReturnToCanonicalReturn() {
        CanonicalReturn result =
                assertInstanceOf(CanonicalReturn.class, canonicalizeOnly("^ value"));

        assertEquals(
                "value",
                assertInstanceOf(CanonicalLookup.class, result.value()).name());
    }

    @Test
    void canonicalizesReturnedExpressionRecursively() {
        CanonicalReturn result =
                assertInstanceOf(CanonicalReturn.class, canonicalizeOnly("^ a + b * c"));

        CanonicalSend addition =
                assertInstanceOf(CanonicalSend.class, result.value());
        assertEquals("+", addition.message());

        CanonicalSend multiplication =
                assertInstanceOf(CanonicalSend.class, addition.arguments().get(0));
        assertEquals("*", multiplication.message());
    }

    @Test
    void contextualReturnCanonicalizesExactlyLikeCaret() {
        // I138: "^" padded to the width of "return " keeps every span equal,
        // so the canonical records compare equal component by component.
        String[][] pairs = {
            {"^      value", "return value"},
            {"^      a + b * c", "return a + b * c"},
            {"^     (x)", "return(x)"},
            {"^      -x", "return -x"},
            {"^      ~x", "return ~x"},
            {"^     [0]", "return[0]"},
            {"^      { a: 1 }", "return { a: 1 }"},
            {"^      () => { ^      1 }", "return () => { return 1 }"},
        };
        for (String[] pair : pairs) {
            assertEquals(canonicalizeOnly(pair[0]), canonicalizeOnly(pair[1]), pair[1]);
        }
    }

    private Object canonicalizeOnly(String source) {
        SurfaceExpression surface = only(source);
        return canonicalizer.canonicalize(surface);
    }

    private SurfaceExpression only(String source) {
        SurfaceSequence program = ProtosTestFrontend.parse(source);
        assertEquals(1, program.expressions().size());
        return program.expressions().get(0);
    }
}
