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

import com.protoslang.protos.parser.ast.SurfaceAssignment;
import com.protoslang.protos.parser.ast.SurfaceArrayConstruction;
import com.protoslang.protos.parser.ast.SurfaceMapConstruction;
import com.protoslang.protos.parser.ast.SurfaceMultipleSlotCreation;
import com.protoslang.protos.parser.ast.SurfaceArgument;
import com.protoslang.protos.parser.ast.SurfaceBinary;
import com.protoslang.protos.parser.ast.SurfaceCall;
import com.protoslang.protos.parser.ast.SurfaceClosure;
import com.protoslang.protos.parser.ast.SurfaceContextualFor;
import com.protoslang.protos.parser.ast.SurfaceContextualIf;
import com.protoslang.protos.parser.ast.SurfaceContextualMatch;
import com.protoslang.protos.parser.ast.SurfaceContextualUntil;
import com.protoslang.protos.parser.ast.SurfaceContextualWhile;
import com.protoslang.protos.parser.ast.SurfaceExpression;
import com.protoslang.protos.parser.ast.SurfaceGroup;
import com.protoslang.protos.parser.ast.SurfaceIndex;
import com.protoslang.protos.parser.ast.SurfaceIntrinsic;
import com.protoslang.protos.parser.ast.SurfaceLiteral;
import com.protoslang.protos.parser.ast.SurfaceMember;
import com.protoslang.protos.parser.ast.SurfaceName;
import com.protoslang.protos.parser.ast.SurfaceNonLocalReturn;
import com.protoslang.protos.parser.ast.SurfaceObject;
import com.protoslang.protos.parser.ast.SurfaceObjectItem;
import com.protoslang.protos.parser.ast.SurfaceParameter;
import com.protoslang.protos.parser.ast.SurfaceSequence;
import com.protoslang.protos.parser.ast.SurfaceSlotCreation;
import com.protoslang.protos.parser.ast.SurfaceSuperSend;
import com.protoslang.protos.parser.ast.SurfaceUnary;
import com.protoslang.protos.semantic.ast.CanonicalAssign;
import com.protoslang.protos.semantic.ast.CanonicalCall;
import com.protoslang.protos.semantic.ast.CanonicalClosure;
import com.protoslang.protos.semantic.ast.CanonicalCompose;
import com.protoslang.protos.semantic.ast.CanonicalCreate;
import com.protoslang.protos.semantic.ast.CanonicalMultipleCreate;
import com.protoslang.protos.semantic.ast.CanonicalDerivedInequality;
import com.protoslang.protos.semantic.ast.CanonicalExpression;
import com.protoslang.protos.semantic.ast.CanonicalIdentity;
import com.protoslang.protos.semantic.ast.CanonicalNamedArgument;
import com.protoslang.protos.semantic.ast.CanonicalNotIdentity;
import com.protoslang.protos.semantic.ast.CanonicalIndexedAssign;
import com.protoslang.protos.semantic.ast.CanonicalIntrinsic;
import com.protoslang.protos.semantic.ast.CanonicalLiteral;
import com.protoslang.protos.semantic.ast.CanonicalLookup;
import com.protoslang.protos.semantic.ast.CanonicalMapConstruction;
import com.protoslang.protos.semantic.ast.CanonicalMember;
import com.protoslang.protos.semantic.ast.CanonicalObject;
import com.protoslang.protos.semantic.ast.CanonicalParameter;
import com.protoslang.protos.semantic.ast.CanonicalReturn;
import com.protoslang.protos.semantic.ast.CanonicalSend;
import com.protoslang.protos.semantic.ast.CanonicalSequence;
import com.protoslang.protos.semantic.ast.CanonicalSpread;
import com.protoslang.protos.semantic.ast.CanonicalSuperSend;
import com.protoslang.protos.source.SourceSpan;
import java.util.List;
import java.util.function.UnaryOperator;

public final class Canonicalizer {
    public CanonicalExpression canonicalize(SurfaceExpression expression) {
        return switch (expression) {
            case SurfaceLiteral literal -> lowerLiteral(literal);
            case SurfaceName name -> new CanonicalLookup(name.name(), name.span());
            case SurfaceGroup group -> canonicalize(group.expression());
            case SurfaceIndex index -> lowerIndex(index);
            case SurfaceIntrinsic intrinsic -> lowerIntrinsic(intrinsic);
            case SurfaceMember member ->
                    new CanonicalMember(
                            canonicalize(member.receiver()), member.name(), member.span());
            case SurfaceNonLocalReturn nonLocalReturn ->
                    new CanonicalReturn(
                            canonicalize(nonLocalReturn.expression()), nonLocalReturn.span());
            case SurfaceObject object -> lowerObject(object);
            case SurfaceAssignment assignment -> lowerAssignment(assignment);
            case SurfaceBinary binary -> lowerBinary(binary);
            case SurfaceCall call -> lowerCall(call);
            case SurfaceContextualWhile loop -> lowerContextualWhile(loop);
            case SurfaceContextualIf conditional -> lowerContextualIf(conditional);
            case SurfaceContextualUntil loop -> lowerContextualUntil(loop);
            case SurfaceContextualFor loop -> lowerContextualFor(loop);
            case SurfaceContextualMatch match -> lowerContextualMatch(match);
            case SurfaceArrayConstruction array -> lowerArrayConstruction(array);
            case SurfaceMapConstruction map -> lowerMapConstruction(map);
            case SurfaceClosure closure -> lowerClosure(closure);
            case SurfaceUnary unary -> lowerUnary(unary);
            case SurfaceSequence sequence ->
                    new CanonicalSequence(canonicalizeAll(sequence.expressions()), sequence.span());
            case SurfaceSlotCreation creation -> lowerSlotCreation(creation);
            case SurfaceMultipleSlotCreation creation -> lowerMultipleSlotCreation(creation);
            case SurfaceSuperSend superSend -> lowerSuperSend(superSend);
            default ->
                    throw new IllegalArgumentException(
                            "Surface expression is not supported by this canonicalizer slice: "
                                    + expression.getClass().getSimpleName());
        };
    }

    private CanonicalExpression lowerLiteral(SurfaceLiteral literal) {
        CanonicalLiteral.Kind kind = switch (literal.kind()) {
            case NUMBER -> CanonicalLiteral.Kind.NUMBER;
            case STRING -> CanonicalLiteral.Kind.STRING;
            case TRUE -> CanonicalLiteral.Kind.TRUE;
            case FALSE -> CanonicalLiteral.Kind.FALSE;
            case NULL -> CanonicalLiteral.Kind.NULL;
        };
        return new CanonicalLiteral(kind, literal.value(), literal.span());
    }

    private CanonicalExpression lowerSuperSend(SurfaceSuperSend superSend) {
        return new CanonicalSuperSend(
                superSend.message(),
                canonicalizeArguments(superSend.arguments()),
                superSend.span());
    }

    private CanonicalExpression lowerIntrinsic(SurfaceIntrinsic intrinsic) {
        CanonicalIntrinsic.Kind kind = switch (intrinsic.kind()) {
            case THIS -> CanonicalIntrinsic.Kind.THIS;
            case CONTEXT -> CanonicalIntrinsic.Kind.CONTEXT;
        };
        return new CanonicalIntrinsic(kind, intrinsic.span());
    }

    /*
     * I115: constant-list lowering.
     * Preserve literal Array provenance.
     */
    private CanonicalExpression lowerArrayConstruction(
            SurfaceArrayConstruction array) {
        return new CanonicalCall(
                new CanonicalLookup("Array", array.span()),
                canonicalizeArguments(array.arguments()),
                array.span(),
                true);
    }

    private CanonicalExpression lowerMapConstruction(
            SurfaceMapConstruction map) {
        return lowerMapConstruction(map, UnaryOperator.identity());
    }

    /**
     * Lowers a Map construction whose entry values are first projected by
     * {@code value}; keys and the ordinary lexical {@code Map} factory lookup
     * are unchanged.
     */
    private CanonicalMapConstruction lowerMapConstruction(
            SurfaceMapConstruction map,
            UnaryOperator<SurfaceExpression> value) {
        return new CanonicalMapConstruction(
                new CanonicalLookup("Map", map.span()),
                map.entries().stream()
                        .map(entry -> canonicalizeMapConstructionEntry(
                                entry,
                                value.apply(entry.value())))
                        .toList(),
                map.span());
    }

    private CanonicalMapConstruction.Entry canonicalizeMapConstructionEntry(
            SurfaceMapConstruction.Entry entry,
            SurfaceExpression value) {
        return new CanonicalMapConstruction.Entry(
                canonicalize(entry.key()),
                canonicalize(value),
                entry.span());
    }

    /**
     * {@code match(subject) { key: action ... }} is the ordinary
     * {@code subject.caseOf(%{ key: action ... })} send. Each action is the
     * original explicit Closure literal, or else an ordinary parameterless
     * Closure whose body is exactly the written expression; no
     * matching-specific canonical node exists and the send is identical to
     * an explicitly written {@code caseOf} send.
     */
    private CanonicalExpression lowerContextualMatch(
            SurfaceContextualMatch match) {
        CanonicalExpression subject = canonicalize(match.subject());
        return new CanonicalSend(
                subject,
                "caseOf",
                List.of(lowerMapConstruction(
                        match.table(),
                        SurfaceContextualMatch::action)),
                match.span());
    }

    private CanonicalExpression lowerCall(SurfaceCall call) {
        List<CanonicalExpression> arguments = canonicalizeArguments(call.arguments());

        if (call.receiver() instanceof SurfaceMember member) {
            return new CanonicalSend(
                    canonicalize(member.receiver()),
                    member.name(),
                    arguments,
                    call.span());
        }

        return new CanonicalCall(canonicalize(call.receiver()), arguments, call.span());
    }

    /**
     * D210-Q2: {@code while(condition) { body }} is the ordinary
     * {@code (() => condition).whileTrue() { body }} send; no loop-specific
     * canonical node exists.
     */
    private CanonicalExpression lowerContextualWhile(SurfaceContextualWhile loop) {
        CanonicalClosure condition =
                new CanonicalClosure(
                        List.of(),
                        new CanonicalSequence(
                                List.of(canonicalize(loop.condition())),
                                loop.condition().span()),
                        loop.condition().span());

        return new CanonicalSend(
                condition,
                "whileTrue",
                List.of(canonicalize(loop.body())),
                loop.span(),
                true);
    }

    /**
     * D212: {@code { body } until(condition)} is the ordinary
     * {@code (() => { body }).untilTrue(() => condition)} send. The body and
     * the condition become two independent zero-parameter lexical Closures,
     * so body-local declarations are never visible to the condition; no
     * loop-specific canonical node exists.
     */
    private CanonicalExpression lowerContextualUntil(SurfaceContextualUntil loop) {
        CanonicalExpression body = lowerClosure(loop.body());
        CanonicalClosure condition =
                new CanonicalClosure(
                        List.of(),
                        new CanonicalSequence(
                                List.of(canonicalize(loop.condition())),
                                loop.condition().span()),
                        loop.condition().span());

        return new CanonicalSend(
                body,
                "untilTrue",
                List.of(condition),
                loop.span());
    }

    /**
     * D211: {@code if(condition) { a }} is the ordinary
     * {@code condition.ifTrue(() => { a })} send and
     * {@code if(condition) { a } else { b }} is the ordinary
     * {@code condition.ifTrueIfFalse(() => { a }, () => { b })} send. The
     * condition is the send receiver itself, evaluated once and eagerly
     * (unlike contextual while, it is never wrapped in a Closure); no
     * conditional-specific canonical node exists.
     */
    private CanonicalExpression lowerContextualIf(SurfaceContextualIf conditional) {
        CanonicalExpression condition = canonicalize(conditional.condition());
        if (conditional.falseBranch() == null) {
            return new CanonicalSend(
                    condition,
                    "ifTrue",
                    List.of(canonicalize(conditional.trueBranch())),
                    conditional.span(),
                    true);
        }

        CanonicalExpression trueBranch = canonicalize(conditional.trueBranch());
        CanonicalExpression falseBranch = canonicalize(conditional.falseBranch());
        return new CanonicalSend(
                condition,
                "ifTrueIfFalse",
                List.of(trueBranch, falseBranch),
                conditional.span(),
                true);
    }

    /**
     * D231-F2-PURE: {@code for(item in iterable) { body }} is the ordinary
     * {@code iterable.each(item => { body })} send,
     * {@code for(i, start, stop) { body }} is
     * {@code Range(start, stop).each(i => { body })}, and
     * {@code for(i, start, stop, step) { body }} is
     * {@code Range(start, stop).eachStep(step, i => { body })}. {@code Range}
     * is an ordinary lexical lookup; the send's receiver-before-arguments
     * order constructs the Range before {@code step} is evaluated. No
     * loop-specific canonical node exists.
     */
    private CanonicalExpression lowerContextualFor(SurfaceContextualFor loop) {
        CanonicalExpression body = lowerClosure(loop.body());
        if (loop.kind() == SurfaceContextualFor.Kind.GENERIC) {
            return new CanonicalSend(
                    canonicalize(loop.iterable()),
                    "each",
                    List.of(body),
                    loop.span());
        }

        int forStart = loop.span().startOffset();
        CanonicalExpression range = new CanonicalCall(
                new CanonicalLookup(
                        "Range",
                        new SourceSpan(forStart, forStart + "for".length())),
                List.of(canonicalize(loop.start()), canonicalize(loop.stop())),
                new SourceSpan(forStart, loop.stop().span().endOffset()));
        if (loop.step() == null) {
            return new CanonicalSend(range, "each", List.of(body), loop.span());
        }
        return new CanonicalSend(
                range,
                "eachStep",
                List.of(canonicalize(loop.step()), body),
                loop.span());
    }

    private List<CanonicalExpression> canonicalizeArguments(List<SurfaceArgument> arguments) {
        return arguments.stream().map(this::canonicalizeArgument).toList();
    }

    private CanonicalExpression canonicalizeArgument(SurfaceArgument argument) {
        CanonicalExpression expression = canonicalize(argument.expression());
        if (argument.name().isPresent()) {
            return new CanonicalNamedArgument(
                    argument.name().orElseThrow(),
                    expression,
                    argument.span());
        }
        if (!argument.spread()) {
            return expression;
        }
        return new CanonicalSpread(expression, argument.span());
    }

    private CanonicalExpression lowerObject(SurfaceObject object) {
        return new CanonicalObject(
                object.parent().map(this::canonicalize),
                new CanonicalSequence(
                        object.items().stream().map(this::canonicalizeObjectItem).toList(),
                        object.span()),
                object.span());
    }

    private CanonicalExpression canonicalizeObjectItem(SurfaceObjectItem item) {
        CanonicalExpression expression = canonicalize(item.expression());
        if (!item.composition()) {
            return expression;
        }
        return new CanonicalCompose(expression, item.span());
    }

    private CanonicalExpression lowerAssignment(SurfaceAssignment assignment) {
        if (assignment.target() instanceof SurfaceIndex index) {
            return new CanonicalIndexedAssign(
                    canonicalize(index.receiver()),
                    canonicalize(index.index()),
                    canonicalize(assignment.value()),
                    assignment.span());
        }
        SlotTarget target = slotTarget(assignment.target());
        return new CanonicalAssign(
                target.receiver(),
                target.name(),
                canonicalize(assignment.value()),
                assignment.span());
    }

    private CanonicalExpression lowerSlotCreation(SurfaceSlotCreation creation) {
        SlotTarget target = slotTarget(creation.target());
        return new CanonicalCreate(
                target.receiver(),
                target.name(),
                canonicalize(creation.value()),
                creation.span());
    }

    private CanonicalExpression lowerMultipleSlotCreation(
            SurfaceMultipleSlotCreation creation) {
        return new CanonicalMultipleCreate(
                creation.targets().stream()
                        .map(SurfaceName::name)
                        .toList(),
                canonicalize(creation.value()),
                creation.span());
    }

    private SlotTarget slotTarget(SurfaceExpression target) {
        if (target instanceof SurfaceName name) {
            return new SlotTarget(java.util.Optional.empty(), name.name());
        }
        if (target instanceof SurfaceMember member) {
            return new SlotTarget(
                    java.util.Optional.of(canonicalize(member.receiver())),
                    member.name());
        }
        throw new IllegalArgumentException(
                "Unsupported slot target in this canonicalizer slice: "
                        + target.getClass().getSimpleName());
    }

    private record SlotTarget(
            java.util.Optional<CanonicalExpression> receiver,
            String name) {}

    private CanonicalExpression lowerIndex(SurfaceIndex index) {
        return new CanonicalSend(
                canonicalize(index.receiver()),
                "at",
                List.of(canonicalize(index.index())),
                index.span());
    }

    private CanonicalExpression lowerClosure(SurfaceClosure closure) {
        return new CanonicalClosure(
                closure.parameters().stream().map(this::canonicalizeParameter).toList(),
                new CanonicalSequence(
                        canonicalizeAll(closure.body().expressions()),
                        closure.body().span()),
                closure.span());
    }

    private CanonicalParameter canonicalizeParameter(SurfaceParameter parameter) {
        return new CanonicalParameter(
                parameter.name(),
                parameter.defaultValue().map(this::canonicalize),
                parameter.rest(),
                parameter.span());
    }

    private CanonicalExpression lowerBinary(SurfaceBinary binary) {
        return switch (binary.operator()) {
            case "&&" -> lowerLazyBoolean(binary, "and");
            case "||" -> lowerLazyBoolean(binary, "or");
            case "==" -> lowerEquality(binary);
            case "!=" ->
                    new CanonicalDerivedInequality(
                            canonicalize(binary.left()),
                            canonicalize(binary.right()),
                            binary.span());
            case "===" ->
                    lowerIdentity(binary);
            case "!==" ->
                    new CanonicalNotIdentity(
                            canonicalize(binary.left()),
                            canonicalize(binary.right()),
                            binary.span());
            case "+", "-", "*", "/", "%", "<", "<=", ">", ">=" ->
                    new CanonicalSend(
                            canonicalize(binary.left()),
                            binary.operator(),
                            List.of(canonicalize(binary.right())),
                            binary.span());
            case "&" -> lowerBitwise(binary, "bitAnd");
            case "|" -> lowerBitwise(binary, "bitOr");
            case "~" -> lowerBitwise(binary, "bitXor");
            case "<<" -> lowerBitwise(binary, "shiftLeft");
            case ">>" -> lowerBitwise(binary, "shiftRight");
            default ->
                    throw new IllegalArgumentException(
                            "Unsupported binary operator: " + binary.operator());
        };
    }

    private CanonicalExpression lowerBitwise(SurfaceBinary binary, String message) {
        return new CanonicalSend(
                canonicalize(binary.left()),
                message,
                List.of(canonicalize(binary.right())),
                binary.span());
    }

    private CanonicalExpression lowerLazyBoolean(
            SurfaceBinary binary, String message) {
        CanonicalExpression right = canonicalize(binary.right());
        CanonicalClosure lazyRight =
                new CanonicalClosure(
                        List.of(),
                        new CanonicalSequence(List.of(right), binary.right().span()),
                        binary.right().span());

        return new CanonicalSend(
                canonicalize(binary.left()),
                message,
                List.of(lazyRight),
                binary.span());
    }

    private CanonicalExpression lowerEquality(SurfaceBinary binary) {
        return new CanonicalSend(
                canonicalize(binary.left()),
                "==",
                List.of(canonicalize(binary.right())),
                binary.span());
    }

    private CanonicalExpression lowerIdentity(SurfaceBinary binary) {
        return new CanonicalIdentity(
                canonicalize(binary.left()),
                canonicalize(binary.right()),
                binary.span());
    }

    private CanonicalExpression lowerUnary(SurfaceUnary unary) {
        String message = switch (unary.operator()) {
            case "-" -> "negated";
            case "!" -> "not";
            case "~" -> "bitNot";
            default -> throw new IllegalArgumentException(
                    "Unsupported unary operator: " + unary.operator());
        };

        return new CanonicalSend(
                canonicalize(unary.operand()), message, List.of(), unary.span());
    }

    private List<CanonicalExpression> canonicalizeAll(List<SurfaceExpression> expressions) {
        return expressions.stream().map(this::canonicalize).toList();
    }
}
