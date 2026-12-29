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

import com.protoslang.protos.runtime.ProtosActivation;
import com.protoslang.protos.runtime.ProtosClosureValue;
import com.protoslang.protos.runtime.ProtosCoreErrors;
import com.protoslang.protos.runtime.ProtosFileFlow;
import com.protoslang.protos.runtime.io.ProtosFileValue;
import com.protoslang.protos.runtime.ProtosFutureValue;
import com.protoslang.protos.runtime.ProtosObjectValue;
import com.protoslang.protos.runtime.ProtosSignalException;
import java.util.Objects;

/**
 * I016-C installer for one already-acquired positioned File capability.
 *
 * <p>Only capabilities that the immutable File capability descriptor promises are installed. A raw
 * File deliberately does not gain Flushable merely because byte-I/O adapters elsewhere expose it.
 */
public final class ProtosStandardFileProtocol {
    private ProtosStandardFileProtocol() {}

    public static ProtosObjectValue create(
            ProtosObjectValue bytesPrototype,
            ProtosActivation constructionActivation,
            ProtosFileFlow.Resource resource,
            ProtosFileFlow.Capabilities capabilities) {
        Objects.requireNonNull(bytesPrototype, "bytesPrototype");
        Objects.requireNonNull(constructionActivation, "constructionActivation");
        Objects.requireNonNull(resource, "resource");
        Objects.requireNonNull(capabilities, "capabilities");

        ProtosFileValue file = new ProtosFileValue();
        ProtosFileFlow flow =
                new ProtosFileFlow(
                        file, bytesPrototype, constructionActivation, resource, capabilities);
        // Host-only custody of this exact flow for the private Standard Library bridge.
        file.bindFlowForRuntime(flow);

        if (capabilities.readable()) {
            file.createLocalSlot(
                    "read",
                    ProtosClosureValue.nativeClosure(
                            ProtosBuiltinDeclaration.STANDARD_FILE_PROTOCOL_READ,
                            (activation, arguments) -> {
                                requireReceiver(activation, file);
                                return arguments.size() == 1
                                        ? flow.read(activation, arguments.get(0))
                                        : invalid(activation);
                            }));
        }
        if (capabilities.writable()) {
            file.createLocalSlot(
                    "write",
                    ProtosClosureValue.nativeClosure(
                            ProtosBuiltinDeclaration.STANDARD_FILE_PROTOCOL_WRITE,
                            (activation, arguments) -> {
                                requireReceiver(activation, file);
                                return arguments.size() == 1
                                        ? flow.write(activation, arguments.get(0))
                                        : invalid(activation);
                            }));
        }
        if (capabilities.seekable()) {
            file.createLocalSlot(
                    "position",
                    ProtosClosureValue.nativeClosure(
                            ProtosBuiltinDeclaration.STANDARD_FILE_PROTOCOL_POSITION,
                            (activation, arguments) -> {
                                requireReceiver(activation, file);
                                return arguments.isEmpty()
                                        ? flow.position(activation)
                                        : invalid(activation);
                            }));
            file.createLocalSlot(
                    "seek",
                    ProtosClosureValue.nativeClosure(
                            ProtosBuiltinDeclaration.STANDARD_FILE_PROTOCOL_SEEK,
                            (activation, arguments) -> {
                                requireReceiver(activation, file);
                                return arguments.size() == 1
                                        ? flow.seek(activation, arguments.get(0))
                                        : invalid(activation);
                            }));
            file.createLocalSlot(
                    "seekBy",
                    ProtosClosureValue.nativeClosure(
                            ProtosBuiltinDeclaration.STANDARD_FILE_PROTOCOL_SEEK_BY,
                            (activation, arguments) -> {
                                requireReceiver(activation, file);
                                return arguments.size() == 1
                                        ? flow.seekBy(activation, arguments.get(0))
                                        : invalid(activation);
                            }));
            file.createLocalSlot(
                    "seekToEnd",
                    ProtosClosureValue.nativeClosure(
                            ProtosBuiltinDeclaration.STANDARD_FILE_PROTOCOL_SEEK_TO_END,
                            (activation, arguments) -> {
                                requireReceiver(activation, file);
                                return arguments.isEmpty()
                                        ? flow.seekToEnd(activation)
                                        : invalid(activation);
                            }));
        }
        if (capabilities.sized()) {
            file.createLocalSlot(
                    "size",
                    ProtosClosureValue.nativeClosure(
                            ProtosBuiltinDeclaration.STANDARD_FILE_PROTOCOL_SIZE,
                            (activation, arguments) -> {
                                requireReceiver(activation, file);
                                return arguments.isEmpty()
                                        ? flow.size(activation)
                                        : invalid(activation);
                            }));
        }
        if (capabilities.truncatable()) {
            file.createLocalSlot(
                    "truncate",
                    ProtosClosureValue.nativeClosure(
                            ProtosBuiltinDeclaration.STANDARD_FILE_PROTOCOL_TRUNCATE,
                            (activation, arguments) -> {
                                requireReceiver(activation, file);
                                return arguments.size() == 1
                                        ? flow.truncate(activation, arguments.get(0))
                                        : invalid(activation);
                            }));
        }
        if (capabilities.syncable()) {
            file.createLocalSlot(
                    "sync",
                    ProtosClosureValue.nativeClosure(
                            ProtosBuiltinDeclaration.STANDARD_FILE_PROTOCOL_SYNC,
                            (activation, arguments) -> {
                                requireReceiver(activation, file);
                                return arguments.isEmpty()
                                        ? flow.sync(activation)
                                        : invalid(activation);
                            }));
        }

        file.createLocalSlot(
                "close",
                ProtosClosureValue.nativeClosure(
                        ProtosBuiltinDeclaration.STANDARD_FILE_PROTOCOL_CLOSE,
                        (activation, arguments) -> {
                            requireReceiver(activation, file);
                            return arguments.isEmpty()
                                    ? flow.close(activation)
                                    : invalid(activation);
                        }));
        return file;
    }

    /** An object that only delegates to the File is no receiver of its operations. */
    private static void requireReceiver(ProtosActivation activation, ProtosFileValue file) {
        if (activation.receiver() != file) {
            throw new ProtosSignalException(ProtosCoreErrors.newError(activation));
        }
    }

    private static ProtosFutureValue invalid(ProtosActivation activation) {
        ProtosFutureValue future =
                new ProtosFutureValue(
                        activation.prelude().orElseThrow().futurePrototype(),
                        activation.executionDomain());
        future.fail(
                ProtosCoreErrors.newOccurrence(
                        activation, ProtosCoreErrors.StandardError.INVALID_I_O_ARGUMENT));
        return future;
    }
}
