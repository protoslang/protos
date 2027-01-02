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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Value;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** External execution name validation precedes host launch and group-provider admission. */
final class ProtosExternalExecutionNameValidationTest {
    @ParameterizedTest
    @ValueSource(strings = {"start", "startGroup"})
    void invalidNamesReturnFreshFailuresWithoutLaunching(String operation) {
        AtomicInteger launches = new AtomicInteger();
        try (Context context = Context.newBuilder(ProtosLanguage.ID)
                .option("protos.CoreRoot", Path.of("protos", "lib", "core").toAbsolutePath().toString())
                .option("protos.AllowExecution", "true")
                .allowCreateProcess(true)
                .processHandler(command -> {
                    launches.incrementAndGet();
                    throw new IOException("invalid names must not reach the process handler");
                })
                .build()) {
            context.eval(ProtosLanguage.ID, """
                    run: () => {
                        invalid: (launch) => {
                            first: launch()
                            second: launch()
                            firstError: InvalidIOArgument.handle(
                                () => { first.value(); null }, (error) => { error })
                            secondError: InvalidIOArgument.handle(
                                () => { second.value(); null }, (error) => { error })
                            (first !== second) && (firstError !== null) &&
                                (secondError !== null) && (firstError !== secondError)
                        }
                        emptyName: Map()
                        emptyName[""] = "value"
                        equalsName: Map()
                        equalsName["NAME=PART"] = "value"
                        [
                            invalid(() => { execution.%s("", [], Map(), null) }),
                            invalid(() => { execution.%s("/bin/echo", [], Map(), "") }),
                            invalid(() => { execution.%s("/bin/echo", [], emptyName, null) }),
                            invalid(() => { execution.%s("/bin/echo", [], equalsName, null) })
                        ]
                    }
                    null
                    """.formatted(operation, operation, operation, operation));
            Value results = context.getBindings(ProtosLanguage.ID).getMember("run").execute();
            String[] cases = {"empty executable", "empty working directory", "empty name", "name with ="};
            assertEquals(cases.length, results.getArraySize());
            for (int index = 0; index < cases.length; index++) {
                assertTrue(results.getArrayElement(index).asBoolean(), operation + ": " + cases[index]);
            }
            assertEquals(0, launches.get(), "validation must precede host child and endpoint creation");
        }
    }
}
