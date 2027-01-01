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

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.protoslang.protos.runtime.ProtosActivation;
import com.protoslang.protos.runtime.ProtosActorRefValue;
import com.protoslang.protos.runtime.ProtosArrayValue;
import com.protoslang.protos.runtime.ProtosBytesValue;
import com.protoslang.protos.runtime.ProtosClockCapabilityValue;
import com.protoslang.protos.runtime.ProtosClosureValue;
import com.protoslang.protos.runtime.ProtosCoreErrors;
import com.protoslang.protos.runtime.ProtosEncodingValue;
import com.protoslang.protos.runtime.ProtosEntropyCapabilityValue;
import com.protoslang.protos.runtime.ProtosEnvironmentValue;
import com.protoslang.protos.runtime.ProtosExternalExecutionCapabilityValue;
import com.protoslang.protos.runtime.ProtosFutureValue;
import com.protoslang.protos.runtime.ProtosGroupRefValue;
import com.protoslang.protos.runtime.ProtosGroupSendOperationValue;
import com.protoslang.protos.runtime.ProtosIdentityMapValue;
import com.protoslang.protos.runtime.ProtosMapValue;
import com.protoslang.protos.runtime.ProtosMatrixValue;
import com.protoslang.protos.runtime.ProtosNetworkCapabilityValue;
import com.protoslang.protos.runtime.ProtosNullValue;
import com.protoslang.protos.runtime.ProtosNumericValueSupport;
import com.protoslang.protos.runtime.ProtosObjectValue;
import com.protoslang.protos.runtime.ProtosPathValue;
import com.protoslang.protos.runtime.ProtosPrelude;
import com.protoslang.protos.runtime.ProtosProcessCapabilityValue;
import com.protoslang.protos.runtime.ProtosProcessStandardStreamValue;
import com.protoslang.protos.runtime.ProtosRawForeignValue;
import com.protoslang.protos.runtime.ProtosResolverCapabilityValue;
import com.protoslang.protos.runtime.ProtosSendOperationValue;
import com.protoslang.protos.runtime.ProtosSignalException;
import com.protoslang.protos.runtime.ProtosStringValue;
import com.protoslang.protos.runtime.ProtosTimingCapabilityValue;
import com.protoslang.protos.runtime.ProtosValueLookup;
import com.protoslang.protos.runtime.ProtosVectorValue;
import com.protoslang.protos.runtime.io.ProtosFileValue;
import com.protoslang.protos.runtime.io.ProtosFilesystemValue;
import com.protoslang.protos.runtime.io.ProtosHostPathsValue;
import com.protoslang.protos.runtime.io.ProtosTcpConnectionValue;
import com.protoslang.protos.runtime.io.ProtosTcpListenerValue;
import com.protoslang.protos.runtime.modules.ProtosModuleKey;
import java.util.ArrayList;
import java.util.List;

/**
 * Private questions about a value that Protos code cannot answer without a message to that value.
 *
 * <p>{@code std:text/internal/value_text} builds every text of the standard {@code Object.toString}
 * from these answers. Nothing here builds a text, sends a message or reads a protected fact of a
 * capability. The module captures this frozen, stateless facility and removes its bootstrap slot.
 */
final class ProtosValueTextFacility {
    static final ProtosModuleKey MODULE_KEY =
            ProtosModuleKey.module("std:text/internal/value_text");
    static final String BOOTSTRAP_SLOT = "_valueTextKernel";

    private ProtosValueTextFacility() {}

    static ProtosObjectValue createFacility() {
        ProtosObjectValue facility = new ProtosObjectValue(ProtosObjectValue.rootObject());
        facility.createLocalSlot(
                "family",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.VALUE_TEXT_FACILITY_FAMILY,
                        (activation, supplied) ->
                                new ProtosStringValue(family(argument(activation, supplied)))));
        facility.createLocalSlot(
                "contents",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.VALUE_TEXT_FACILITY_CONTENTS,
                        (activation, supplied) ->
                                new ProtosArrayValue(
                                        prelude(activation).arrayPrototype(),
                                        contents(argument(activation, supplied), activation))));
        facility.createLocalSlot(
                "parent",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.VALUE_TEXT_FACILITY_PARENT,
                        (activation, supplied) ->
                                ProtosValueLookup.delegationParent(
                                                argument(activation, supplied), prelude(activation))
                                        .orElse(ProtosNullValue.INSTANCE)));
        facility.createLocalSlot(
                "hasStandardText",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.VALUE_TEXT_FACILITY_HAS_STANDARD_TEXT,
                        (activation, supplied) ->
                                ProtosValueLookup.lookup(
                                                argument(activation, supplied),
                                                "toString",
                                                prelude(activation))
                                        .map(selected -> selected.home().isRootObject())
                                        .orElse(Boolean.FALSE)));
        return facility.freeze();
    }

    /** The family that {@code value} is a genuine member of, by its representation alone. */
    @TruffleBoundary
    private static String family(Object value) {
        if (ProtosNumericValueSupport.isCurrentNumber(value)) {
            return "number";
        }
        return switch (value) {
            case ProtosStringValue _ -> "string";
            case Boolean _ -> "boolean";
            case ProtosNullValue _ -> "null";
            case ProtosArrayValue _ -> "array";
            case ProtosMapValue _ -> "map";
            case ProtosIdentityMapValue _ -> "identity-map";
            case ProtosVectorValue _ -> "vector";
            case ProtosMatrixValue _ -> "matrix";
            case ProtosBytesValue _ -> "bytes";
            case ProtosPathValue _ -> "path";
            case ProtosClosureValue _ -> "closure";
            case ProtosFutureValue _ -> "future";
            case ProtosActorRefValue _ -> "actor-ref";
            case ProtosGroupRefValue _ -> "group-ref";
            case ProtosSendOperationValue _ -> "send-operation";
            case ProtosGroupSendOperationValue _ -> "group-send-operation";
            case ProtosFileValue _ -> "file";
            case ProtosFilesystemValue _ -> "filesystem";
            case ProtosTcpConnectionValue _ -> "tcp-connection";
            case ProtosTcpListenerValue _ -> "tcp-listener";
            case ProtosProcessCapabilityValue _ -> "process";
            case ProtosProcessStandardStreamValue _ -> "process-stream";
            case ProtosNetworkCapabilityValue _ -> "network";
            case ProtosEncodingValue _ -> "encoding";
            case ProtosEnvironmentValue _ -> "environment";
            case ProtosClockCapabilityValue _ -> "clock";
            case ProtosEntropyCapabilityValue _ -> "entropy";
            case ProtosResolverCapabilityValue _ -> "resolver";
            case ProtosExternalExecutionCapabilityValue _ -> "execution";
            case ProtosTimingCapabilityValue _ -> "timing";
            case ProtosHostPathsValue _ -> "host-paths";
            case ProtosRawForeignValue _ -> "foreign";
            default -> "object";
        };
    }

    /** A copy of the contents of a collection, in its order. */
    @TruffleBoundary
    private static List<?> contents(Object value, ProtosActivation activation) {
        switch (value) {
            case ProtosArrayValue array -> {
                return array.indexedSnapshot();
            }
            case ProtosBytesValue bytes -> {
                return bytes.indexedSnapshot();
            }
            case ProtosVectorValue vector -> {
                return vector.indexedSnapshot();
            }
            case ProtosMatrixValue matrix -> {
                List<Object> items = new ArrayList<>();
                items.add(matrix.rowsValue());
                items.add(matrix.columnsValue());
                items.addAll(matrix.indexedSnapshot());
                return items;
            }
            case ProtosMapValue map -> {
                List<Object> items = new ArrayList<>();
                for (ProtosMapValue.Entry entry : map.keyedSnapshot()) {
                    items.add(entry.key());
                    items.add(entry.value());
                }
                return items;
            }
            case ProtosIdentityMapValue map -> {
                List<Object> items = new ArrayList<>();
                for (ProtosIdentityMapValue.Entry entry : map.keyedSnapshot()) {
                    items.add(entry.key());
                    items.add(entry.value());
                }
                return items;
            }
            default -> throw invalid(activation);
        }
    }

    private static Object argument(ProtosActivation activation, List<?> supplied) {
        if (supplied.size() != 1) {
            throw invalid(activation);
        }
        return supplied.get(0);
    }

    private static ProtosPrelude prelude(ProtosActivation activation) {
        return activation.prelude().orElseThrow();
    }

    private static ProtosSignalException invalid(ProtosActivation activation) {
        return new ProtosSignalException(ProtosCoreErrors.newError(activation));
    }
}
