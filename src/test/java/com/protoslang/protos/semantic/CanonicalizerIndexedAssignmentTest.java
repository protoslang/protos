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
import com.protoslang.protos.semantic.ast.CanonicalIndexedAssign;
import com.protoslang.protos.semantic.ast.CanonicalLookup;
import com.protoslang.protos.semantic.ast.CanonicalSend;
import org.junit.jupiter.api.Test;

class CanonicalizerIndexedAssignmentTest {
    private final Canonicalizer canonicalizer = new Canonicalizer();

    @Test
    void lowersIndexedAssignmentToDedicatedCanonicalOperation() {
        CanonicalIndexedAssign assignment =
                assertInstanceOf(
                        CanonicalIndexedAssign.class,
                        canonicalizeOnly("array[index] = value"));

        assertEquals("array", assertInstanceOf(CanonicalLookup.class, assignment.receiver()).name());
        assertEquals("index", assertInstanceOf(CanonicalLookup.class, assignment.index()).name());
        assertEquals("value", assertInstanceOf(CanonicalLookup.class, assignment.value()).name());
    }

    @Test
    void canonicalizesIndexedAssignmentComponentsRecursively() {
        CanonicalIndexedAssign assignment =
                assertInstanceOf(
                        CanonicalIndexedAssign.class,
                        canonicalizeOnly("arrays[i][j] = values[k]"));

        assertInstanceOf(CanonicalSend.class, assignment.receiver());
        assertEquals("j", assertInstanceOf(CanonicalLookup.class, assignment.index()).name());
        assertInstanceOf(CanonicalSend.class, assignment.value());
    }

    private Object canonicalizeOnly(String source) {
        return canonicalizer.canonicalize(only(source));
    }

    private SurfaceExpression only(String source) {
        SurfaceSequence program = ProtosTestFrontend.parse(source);
        assertEquals(1, program.expressions().size());
        return program.expressions().get(0);
    }
}
