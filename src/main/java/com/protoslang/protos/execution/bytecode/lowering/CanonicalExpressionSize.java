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

import com.protoslang.protos.semantic.ast.CanonicalAssign;
import com.protoslang.protos.semantic.ast.CanonicalCall;
import com.protoslang.protos.semantic.ast.CanonicalClosure;
import com.protoslang.protos.semantic.ast.CanonicalCompose;
import com.protoslang.protos.semantic.ast.CanonicalCreate;
import com.protoslang.protos.semantic.ast.CanonicalDerivedInequality;
import com.protoslang.protos.semantic.ast.CanonicalExpression;
import com.protoslang.protos.semantic.ast.CanonicalIdentity;
import com.protoslang.protos.semantic.ast.CanonicalIndexedAssign;
import com.protoslang.protos.semantic.ast.CanonicalIntrinsic;
import com.protoslang.protos.semantic.ast.CanonicalLiteral;
import com.protoslang.protos.semantic.ast.CanonicalLookup;
import com.protoslang.protos.semantic.ast.CanonicalMapConstruction;
import com.protoslang.protos.semantic.ast.CanonicalMember;
import com.protoslang.protos.semantic.ast.CanonicalMultipleCreate;
import com.protoslang.protos.semantic.ast.CanonicalNamedArgument;
import com.protoslang.protos.semantic.ast.CanonicalNotIdentity;
import com.protoslang.protos.semantic.ast.CanonicalObject;
import com.protoslang.protos.semantic.ast.CanonicalParameter;
import com.protoslang.protos.semantic.ast.CanonicalReturn;
import com.protoslang.protos.semantic.ast.CanonicalSend;
import com.protoslang.protos.semantic.ast.CanonicalSequence;
import com.protoslang.protos.semantic.ast.CanonicalSpread;
import com.protoslang.protos.semantic.ast.CanonicalSuperSend;
import java.util.List;
import java.util.Optional;

/**
 * Whether an expression is large, by the number of canonical expressions in
 * its lexical subtree. Layout and comments do not count. The walk stops at the
 * limit, so asking about nested loops stays cheap.
 */
final class CanonicalExpressionSize {
    private CanonicalExpressionSize() {}

    /** True when {@code expression} contains at least {@code limit} expressions, itself included. */
    static boolean isAtLeast(CanonicalExpression expression, int limit) {
        return remaining(expression, limit) <= 0;
    }

    /* What is left of {@code limit} after counting; zero or less once reached. */
    private static int remaining(CanonicalExpression expression, int limit) {
        int left = limit - 1;
        if (left <= 0) {
            return left;
        }
        return switch (expression) {
            case CanonicalSequence sequence -> remaining(sequence.expressions(), left);
            case CanonicalClosure closure -> {
                for (CanonicalParameter parameter : closure.parameters()) {
                    left = remaining(parameter.defaultValue(), left);
                }
                yield remaining(closure.body(), left);
            }
            case CanonicalAssign assign ->
                    remaining(assign.value(), remaining(assign.target(), left));
            case CanonicalCreate create ->
                    remaining(create.value(), remaining(create.target(), left));
            case CanonicalMultipleCreate create -> remaining(create.value(), left);
            case CanonicalCall call ->
                    remaining(call.arguments(), remaining(call.receiver(), left));
            case CanonicalSend send ->
                    remaining(send.arguments(), remaining(send.receiver(), left));
            case CanonicalSuperSend send -> remaining(send.arguments(), left);
            case CanonicalCompose compose -> remaining(compose.object(), left);
            case CanonicalDerivedInequality inequality ->
                    remaining(inequality.right(), remaining(inequality.left(), left));
            case CanonicalIdentity identity ->
                    remaining(identity.right(), remaining(identity.left(), left));
            case CanonicalNotIdentity identity ->
                    remaining(identity.right(), remaining(identity.left(), left));
            case CanonicalIndexedAssign assign ->
                    remaining(
                            assign.value(),
                            remaining(assign.index(), remaining(assign.receiver(), left)));
            case CanonicalMapConstruction map -> {
                left = remaining(map.factory(), left);
                for (var entry : map.entries()) {
                    left = remaining(entry.value(), remaining(entry.key(), left));
                }
                yield left;
            }
            case CanonicalMember member -> remaining(member.receiver(), left);
            case CanonicalObject object ->
                    remaining(object.body(), remaining(object.parent(), left));
            case CanonicalReturn returnExpression -> remaining(returnExpression.value(), left);
            case CanonicalSpread spread -> remaining(spread.expression(), left);
            case CanonicalNamedArgument named -> remaining(named.expression(), left);
            case CanonicalIntrinsic intrinsic -> left;
            case CanonicalLiteral literal -> left;
            case CanonicalLookup lookup -> left;
        };
    }

    private static int remaining(Optional<? extends CanonicalExpression> expression, int limit) {
        return expression.isPresent() ? remaining(expression.orElseThrow(), limit) : limit;
    }

    private static int remaining(List<? extends CanonicalExpression> expressions, int limit) {
        int left = limit;
        for (CanonicalExpression expression : expressions) {
            if (left <= 0) {
                return left;
            }
            left = remaining(expression, left);
        }
        return left;
    }
}
