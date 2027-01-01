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

import com.protoslang.protos.execution.ProtosInvocation;
import com.protoslang.protos.execution.ProtosModuleRuntime;
import com.protoslang.protos.runtime.ProtosActivation;
import com.protoslang.protos.runtime.ProtosEncodingValue;
import com.protoslang.protos.runtime.ProtosProcessRuntime;
import com.protoslang.protos.runtime.ProtosProcessStandardStreamValue;
import com.protoslang.protos.runtime.modules.ProtosModuleKey;
import java.util.List;
import java.util.Objects;

/**
 * Installs the source-backed standalone print closure over the Process stdout TextWriter.
 * The text of a value and the write/await extent execute as ordinary Protos through the Bytecode
 * backend.
 */
final class ProtosCliPrintFacility {
    private ProtosCliPrintFacility() {}

    static void install(ProtosActivation activation, ProtosProcessRuntime process) {
        Objects.requireNonNull(activation, "activation");
        Objects.requireNonNull(process, "process");
        if (activation.context().hasLocalSlot("print")) {
            throw new IllegalStateException("initial CLI context already defines print");
        }
        Object writer = borrowingStdoutWriter(activation, process);
        Object source = ProtosModuleRuntime.loadCanonicalModuleThroughPreludeForRuntime(
                ProtosModuleKey.source("std:text/internal/CliPrint.protos"), activation);
        Object print = ProtosInvocation.invokeMessage(
                source, "create", List.of(writer), activation);
        activation.context().createLocalSlot("print", print);
    }

    private static Object borrowingStdoutWriter(
            ProtosActivation activation, ProtosProcessRuntime process) {
        ProtosProcessStandardStreamValue stdout;
        ProtosEncodingValue encoding;
        synchronized (process) {
            if (process.lifecycleState() != ProtosProcessRuntime.LifecycleState.RUNNING) {
                throw new IllegalStateException(
                        "cannot install CLI print after Process termination begins");
            }
            stdout =
                    process.stdoutForRuntime()
                            .orElseThrow(
                                    () ->
                                            new IllegalStateException(
                                                    "standalone CLI stdout is unavailable"));
            if (process.stdoutEncodingStateForRuntime()
                    != ProtosProcessRuntime.StandardStreamEncodingState.AVAILABLE) {
                throw new IllegalStateException(
                        "standalone CLI stdout Encoding is unavailable");
            }
            encoding =
                    process.stdoutEncodingForRuntime()
                            .orElseThrow(
                                    () ->
                                            new IllegalStateException(
                                                    "standalone CLI stdout Encoding is unavailable"));
        }

        Object factory =
                activation.prelude()
                        .orElseThrow()
                        .bindings()
                        .readLocalSlot("TextWriter")
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Core TextWriter binding is missing"));
        return ProtosInvocation.invoke(factory, List.of(stdout, encoding), activation);
    }
}
