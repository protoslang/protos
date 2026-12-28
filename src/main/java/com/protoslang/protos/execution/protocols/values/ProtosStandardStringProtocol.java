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

import com.protoslang.protos.runtime.ProtosArrayValue;
import com.protoslang.protos.runtime.ProtosClosureValue;
import com.protoslang.protos.runtime.ProtosNumericValueSupport;
import com.protoslang.protos.runtime.ProtosObjectValue;
import com.protoslang.protos.runtime.ProtosPrelude;
import com.protoslang.protos.runtime.ProtosStringValue;
import com.protoslang.protos.runtime.ProtosActivation;
import com.protoslang.protos.runtime.callables.ProtosNativeClosureBody;
import java.util.List;
import java.util.Objects;
import com.oracle.truffle.api.strings.TruffleString;
import com.oracle.truffle.api.strings.TruffleStringBuilder;
import com.oracle.truffle.api.strings.TruffleStringIterator;
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.GenerateNodeFactory;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.VirtualFrame;

public final class ProtosStandardStringProtocol {
    /* Concrete kernels of the standard String builtins. */
    @GenerateNodeFactory
    abstract static class SizeNode extends ProtosBuiltinKernelNode {
        @Specialization
        static Object doSize(
                VirtualFrame frame,
                ProtosNativeClosureBody body,
                @Cached TruffleString.CodePointLengthNode length) {
            Object[] arguments = frame.getArguments();
            return size(
                    ProtosFrameArguments.currentReceiver(arguments),
                    ProtosFrameArguments.preludeOrNull(arguments),
                    argumentCount(arguments), length);
        }
    }

    @GenerateNodeFactory
    abstract static class AtNode extends ProtosBuiltinKernelNode {
        @Specialization
        static Object doAt(
                VirtualFrame frame,
                ProtosNativeClosureBody body,
                @Cached TruffleString.CodePointLengthNode length,
                @Cached TruffleString.SubstringNode substring) {
            Object[] arguments = frame.getArguments();
            int count = argumentCount(arguments);
            return at(
                    ProtosFrameArguments.currentReceiver(arguments),
                    ProtosFrameArguments.preludeOrNull(arguments),
                    count,
                    count == 1 ? argument(arguments, 0) : null,
                    length, substring);
        }
    }

    @GenerateNodeFactory
    abstract static class ConcatenationNode extends ProtosBuiltinKernelNode {
        @Specialization
        static Object doConcatenate(
                VirtualFrame frame,
                ProtosNativeClosureBody body,
                @Cached TruffleString.ConcatNode concat) {
            Object[] arguments = frame.getArguments();
            int count = argumentCount(arguments);
            return concatenate(
                    ProtosFrameArguments.currentReceiver(arguments),
                    ProtosFrameArguments.preludeOrNull(arguments),
                    count,
                    count == 1 ? argument(arguments, 0) : null,
                    concat);
        }
    }

    @GenerateNodeFactory
    abstract static class AggregateNode extends ProtosBuiltinKernelNode {
        @Specialization
        static Object doConcatenateAll(
                VirtualFrame frame,
                ProtosNativeClosureBody body,
                @Cached TruffleStringBuilder.AppendStringNode append,
                @Cached TruffleStringBuilder.ToStringNode finish) {
            Object[] arguments = frame.getArguments();
            return concatenateAll(
                    ProtosFrameArguments.currentReceiver(arguments),
                    ProtosFrameArguments.preludeOrNull(arguments),
                    argumentArray(arguments), append, finish);
        }
    }

    @GenerateNodeFactory
    abstract static class RangeNode extends ProtosBuiltinKernelNode {
        @Specialization
        static Object doRange(
                VirtualFrame frame,
                ProtosNativeClosureBody body,
                @Cached TruffleString.CodePointLengthNode length,
                @Cached TruffleString.SubstringNode substring) {
            Object[] arguments = frame.getArguments();
            ProtosPrelude prelude = ProtosFrameArguments.preludeOrNull(arguments);
            requireArity(prelude, argumentCount(arguments), 3);
            return range(prelude,
                    argument(arguments, 0), argument(arguments, 1), argument(arguments, 2),
                    length, substring);
        }
    }

    @GenerateNodeFactory
    abstract static class ScalarsNode extends ProtosBuiltinKernelNode {
        @Specialization
        static Object doScalars(
                VirtualFrame frame,
                ProtosNativeClosureBody body,
                @Cached TruffleString.CodePointLengthNode length,
                @Cached TruffleString.CreateCodePointIteratorNode createIterator,
                @Cached TruffleStringIterator.NextNode next) {
            Object[] arguments = frame.getArguments();
            ProtosPrelude prelude = ProtosFrameArguments.preludeOrNull(arguments);
            requireArity(prelude, argumentCount(arguments), 1);
            return scalars(prelude, argument(arguments, 0), length, createIterator, next);
        }
    }

    private static final ProtosNativeClosureBody STANDARD_SIZE_BODY =
            (activation, supplied) -> size(activation, supplied, TruffleString.CodePointLengthNode.getUncached());
    private static final ProtosNativeClosureBody STANDARD_AT_BODY =
            (activation, supplied) -> at(activation, supplied,
                    TruffleString.CodePointLengthNode.getUncached(), TruffleString.SubstringNode.getUncached());
    private static final ProtosNativeClosureBody STANDARD_CONCATENATION_BODY =
            ProtosStandardStringProtocol::concatenate;
    private static final ProtosNativeClosureBody STANDARD_AGGREGATE_BODY =
            (activation, supplied) -> concatenateAll(activation, supplied,
                    TruffleStringBuilder.AppendStringNode.getUncached(),
                    TruffleStringBuilder.ToStringNode.getUncached());
    private static final ProtosClosureValue STANDARD_SIZE = ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_STRING_PROTOCOL_STANDARD_SIZE, STANDARD_SIZE_BODY);
    private static final ProtosClosureValue STANDARD_AT = ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_STRING_PROTOCOL_STANDARD_AT, STANDARD_AT_BODY);
    private static final ProtosClosureValue STANDARD_AGGREGATE = ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_STRING_PROTOCOL_STANDARD_AGGREGATE, STANDARD_AGGREGATE_BODY);
    private static final ProtosNativeClosureBody STANDARD_EACH_BODY =
            ProtosStandardStringProtocol::each;
    private static final ProtosClosureValue STANDARD_EACH =
            ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_STRING_PROTOCOL_STANDARD_EACH, STANDARD_EACH_BODY);

    static boolean isStandardEachImplementation(ProtosClosureValue closure) {
        return closure.nativeBody().orElse(null) == STANDARD_EACH_BODY;
    }

    private static Object each(ProtosActivation activation, List<?> supplied) {
        requireStringReceiver(activation);
        requireArity(activation, supplied.size(), 1);
        ProtosStandardArrayProtocol.requireInvokableForStructured(supplied.get(0), activation);
        // Callback execution belongs to the resumable structured call path.
        throw new IllegalStateException("standard String.each requires structured dispatch");
    }

    private static final ProtosClosureValue STANDARD_CONCATENATION =
            ProtosClosureValue.nativeClosure(ProtosBuiltinDeclaration.STANDARD_STRING_PROTOCOL_STANDARD_CONCATENATION, STANDARD_CONCATENATION_BODY);

    private ProtosStandardStringProtocol() {}

    /**
     * Whether {@code behavior} is exactly the standard String
     * {@code +} behavior. Identity only: a program-defined, wrapping or
     * otherwise overriding {@code +} is never standard, whatever it does.
     */
    public static boolean isStandardConcatenationBehavior(Object behavior) {
        return behavior == STANDARD_CONCATENATION;
    }

    public static boolean isStandardSizeBehavior(Object behavior) { return behavior == STANDARD_SIZE; }
    public static boolean isStandardAtBehavior(Object behavior) { return behavior == STANDARD_AT; }

    static Object size(
            ProtosActivation activation,
            List<?> supplied,
            TruffleString.CodePointLengthNode length) {
        return size(activation.receiver(), activation.preludeOrNullForRuntime(),
                supplied.size(), length);
    }

    private static Object size(
            Object candidate, ProtosPrelude prelude, int suppliedCount,
            TruffleString.CodePointLengthNode length) {
        ProtosStringValue receiver = requireStringReceiver(candidate, prelude);
        requireArity(prelude, suppliedCount, 0);
        return (long) receiver.scalarCountForRuntime(length);
    }

    static Object at(
            ProtosActivation activation, List<?> supplied,
            TruffleString.CodePointLengthNode length,
            TruffleString.SubstringNode substring) {
        int count = supplied.size();
        return at(activation.receiver(), activation.preludeOrNullForRuntime(),
                count, count == 1 ? supplied.get(0) : null,
                length, substring);
    }

    private static Object at(
            Object candidate, ProtosPrelude prelude,
            int suppliedCount, Object argument,
            TruffleString.CodePointLengthNode length,
            TruffleString.SubstringNode substring) {
        ProtosStringValue receiver = requireStringReceiver(candidate, prelude);
        requireArity(prelude, suppliedCount, 1);
        long index = requireIndex(prelude, argument);
        if (Long.compareUnsigned(index, receiver.scalarCountForRuntime(length)) >= 0) {
            throw ProtosBuiltinKernelNode.error(prelude);
        }
        return receiver.scalarAtForRuntime((int) index, substring);
    }

    /**
     * The private text primitives of {@code std:text}, which captures them and removes their
     * bootstrap slot: {@code between(text, start, end)} answers the scalars at
     * {@code [start, end)}, and {@code scalars(text)} answers a new Array with the Integer of
     * each scalar. They are not String messages.
     */
    public static ProtosObjectValue createRangeFacility() {
        ProtosObjectValue facility = new ProtosObjectValue(ProtosObjectValue.rootObject());
        facility.createLocalSlot(
                "between",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.STANDARD_STRING_PROTOCOL_RANGE,
                        ProtosStandardStringProtocol::range));
        facility.createLocalSlot(
                "scalars",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.STANDARD_STRING_PROTOCOL_SCALARS,
                        ProtosStandardStringProtocol::scalars));
        return facility.freeze();
    }

    private static Object range(ProtosActivation activation, List<?> supplied) {
        requireArity(activation, supplied.size(), 3);
        return range(activation.preludeOrNullForRuntime(),
                supplied.get(0), supplied.get(1), supplied.get(2),
                TruffleString.CodePointLengthNode.getUncached(),
                TruffleString.SubstringNode.getUncached());
    }

    private static Object range(
            ProtosPrelude prelude, Object text, Object start, Object end,
            TruffleString.CodePointLengthNode length,
            TruffleString.SubstringNode substring) {
        ProtosStringValue string = requireStringReceiver(text, prelude);
        long first = requireIndex(prelude, start);
        long last = requireIndex(prelude, end);
        if (first < 0 || first > last || last > string.scalarCountForRuntime(length)) {
            throw ProtosBuiltinKernelNode.error(prelude);
        }
        return string.scalarRangeForRuntime((int) first, (int) last, substring);
    }

    private static Object scalars(ProtosActivation activation, List<?> supplied) {
        requireArity(activation, supplied.size(), 1);
        return scalars(activation.preludeOrNullForRuntime(), supplied.get(0),
                TruffleString.CodePointLengthNode.getUncached(),
                TruffleString.CreateCodePointIteratorNode.getUncached(),
                TruffleStringIterator.NextNode.getUncached());
    }

    private static Object scalars(
            ProtosPrelude prelude, Object text,
            TruffleString.CodePointLengthNode length,
            TruffleString.CreateCodePointIteratorNode createIterator,
            TruffleStringIterator.NextNode next) {
        long[] scalars =
                requireStringReceiver(text, prelude).scalarsForRuntime(length, createIterator, next);
        return new ProtosArrayValue(prelude.arrayPrototype(), scalars);
    }

    static Object concatenateAll(
            ProtosActivation activation, List<?> supplied,
            TruffleStringBuilder.AppendStringNode append,
            TruffleStringBuilder.ToStringNode finish) {
        return concatenateAll(
                activation.receiver(), activation.preludeOrNullForRuntime(),
                supplied.toArray(), append, finish);
    }

    private static Object concatenateAll(
            Object candidate, ProtosPrelude prelude,
            Object[] supplied,
            TruffleStringBuilder.AppendStringNode append,
            TruffleStringBuilder.ToStringNode finish) {
        ProtosStringValue receiver = requireStringReceiver(candidate, prelude);
        for (Object value : supplied) {
            if (!(value instanceof ProtosStringValue)) {
                throw ProtosBuiltinKernelNode.error(prelude);
            }
        }
        return ProtosStringValue.concatenateAllForRuntime(receiver, supplied, append, finish);
    }

    private static Object concatenate(
            ProtosActivation activation, List<?> supplied) {
        return concatenate(activation, supplied, TruffleString.ConcatNode.getUncached());
    }

    static Object concatenate(
            ProtosActivation activation, List<?> supplied,
            TruffleString.ConcatNode concat) {
        int count = supplied.size();
        return concatenate(
                activation.receiver(), activation.preludeOrNullForRuntime(),
                count, count == 1 ? supplied.get(0) : null, concat);
    }

    private static Object concatenate(
            Object candidate, ProtosPrelude prelude,
            int suppliedCount, Object argument,
            TruffleString.ConcatNode concat) {
        ProtosStringValue receiver = requireStringReceiver(candidate, prelude);
        requireArity(prelude, suppliedCount, 1);
        if (!(argument instanceof ProtosStringValue right)) {
            throw ProtosBuiltinKernelNode.error(prelude);
        }
        return ProtosStringValue.concatenateForRuntime(receiver, right, concat);
    }

    public static void install(ProtosObjectValue stringPrototype) {
        Objects.requireNonNull(stringPrototype, "stringPrototype");

        if (stringPrototype.hasLocalSlot("recognizes")
                || stringPrototype.hasLocalSlot("size")
                || stringPrototype.hasLocalSlot("at")
                || stringPrototype.hasLocalSlot("+")
                || stringPrototype.hasLocalSlot("concat")
                || stringPrototype.hasLocalSlot("each")) {
            throw new IllegalStateException("Core String already defines a standard protocol slot");
        }

        stringPrototype.createLocalSlot(
                "recognizes",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.STANDARD_STRING_PROTOCOL_RECOGNIZES,
                        ProtosStandardRecognition.body(stringPrototype)));

        stringPrototype.createLocalSlot("size", STANDARD_SIZE);
        stringPrototype.createLocalSlot("at", STANDARD_AT);

        stringPrototype.createLocalSlot("+", STANDARD_CONCATENATION);
        stringPrototype.createLocalSlot("each", STANDARD_EACH);

        stringPrototype.createLocalSlot("concat", STANDARD_AGGREGATE);
    }

    private static ProtosStringValue requireStringReceiver(
            ProtosActivation activation) {
        return requireStringReceiver(
                activation.receiver(), activation.preludeOrNullForRuntime());
    }

    private static ProtosStringValue requireStringReceiver(
            Object candidate, ProtosPrelude prelude) {
        if (!(candidate instanceof ProtosStringValue string)) {
            throw ProtosBuiltinKernelNode.error(prelude);
        }
        return string;
    }

    private static void requireArity(
            ProtosActivation activation, int actual, int expected) {
        requireArity(activation.preludeOrNullForRuntime(), actual, expected);
    }

    private static void requireArity(
            ProtosPrelude prelude, int actual, int expected) {
        if (actual != expected) {
            throw ProtosBuiltinKernelNode.error(prelude);
        }
    }

    private static long requireIndex(
            ProtosPrelude prelude, Object value) {
        if (ProtosNumericValueSupport.isIntegerInLongRange(value)) {
            return ProtosNumericValueSupport.exactLong(value);
        }
        throw ProtosBuiltinKernelNode.error(prelude);
    }


}
