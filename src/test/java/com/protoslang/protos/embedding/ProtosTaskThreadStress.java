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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.io.IOAccess;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

/**
 * BUG083: explicit Linux thread-exit stress evidence, outside ordinary Surefire discovery.
 *
 * <p>Select with {@code -Dtest=ProtosTaskThreadStress}; the native-tls-tests Maven profile also
 * builds and runs the selected test in Native Image. The duration defaults to five seconds;
 * {@code -Dprotos.test.duration.seconds=60} selects a one-minute JVM run. A Native test image
 * accepts that property on its command line. Background thread failures must fail this test even
 * when unrelated P work can still return a value.
 * {@code -Dprotos.test.nested=true} makes each child suspend on another child.
 */
@EnabledOnOs(OS.LINUX)
@Timeout(value = 90, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
final class ProtosTaskThreadStress {
    private static final String CORE = Path.of("protos", "lib", "core").toAbsolutePath().toString();

    @Test
    void repeatedFutureThreadCensus() throws Exception {
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        Context context = Context.newBuilder(ProtosLanguage.ID)
                .option("protos.CoreRoot", CORE)
                .allowIO(IOAccess.NONE)
                .allowCreateThread(true)
                .err(errors)
                .build();
        try {
            String body = Boolean.getBoolean("protos.test.nested")
                    ? "(() => { null }).future().value()" : "null";
            context.eval(ProtosLanguage.ID, """
                    start: () => {
                        (() => { while(true) { (() => { %s }).future().value() } }).parallel()
                        0
                    }
                    0
                    """.formatted(body));
            for (int i = 0; i < 20; i++) {
                context.getBindings(ProtosLanguage.ID).getMember("start").execute();
            }
            System.out.println("submitted");
            var bean = ManagementFactory.getThreadMXBean();
            long independentResult = context.eval(ProtosLanguage.ID,
                    "(() => { 1 }).parallel().value()").asLong();
            assertEquals(1, independentResult);
            System.out.println(independentResult);
            com.protoslang.protos.runtime.ProtosTaskThreads threads;
            context.enter();
            try {
                threads = ProtosLanguageContext.current().embeddedProcessOrNull().taskThreadsForTesting();
            } finally {
                context.leave();
            }
            long initialExecutions = threads.startedCountForTesting();
            long probes = 0;
            Path cgroup = Path.of("/sys/fs/cgroup/pids.current");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(
                    Long.getLong("protos.test.duration.seconds", 5L));
            while (System.nanoTime() < deadline) {
                assertEquals(1, context.eval(ProtosLanguage.ID,
                        "(() => { 1 }).parallel().value()").asLong());
                probes++;
                String osThreads = Files.readAllLines(Path.of("/proc/self/status")).stream()
                        .filter(line -> line.startsWith("Threads:")).findFirst().orElse("");
                String pids = Files.exists(cgroup) ? Files.readString(cgroup).trim() : "unavailable";
                System.out.printf("BUG083 live=%d started=%d executions=%d os=%s cgroup=%s%n",
                        bean.getThreadCount(), bean.getTotalStartedThreadCount(),
                        threads.startedCountForTesting(), osThreads, pids);
                assertFalse(errors.toString().contains("OutOfMemoryError"), errors::toString);
                Thread.sleep(50);
            }
            assertTrue(threads.startedCountForTesting() > initialExecutions + probes + 20,
                    "the endless jobs keep computing while independent work progresses");
        } finally {
            context.close(true);
        }
        assertFalse(errors.toString().contains("OutOfMemoryError"), errors::toString);
    }
}
