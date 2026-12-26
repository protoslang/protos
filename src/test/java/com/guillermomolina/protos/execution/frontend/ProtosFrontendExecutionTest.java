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

package com.guillermomolina.protos.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.PolyglotException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Programs run through the Protos frontend, on the one standard Object of the distribution. */
final class ProtosFrontendExecutionTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final String OBJECT = "Object.protos";

    @TempDir private Path directory;

    @Test
    void syntaxFailuresAreDescribedByTheProtosParser() {
        try (Context context = Context.create(ProtosLanguage.ID)) {
            PolyglotException failure = assertThrows(
                    PolyglotException.class, () -> context.eval(ProtosLanguage.ID, "%a"));
            assertTrue(failure.isSyntaxError());
            // The Java parser describes this failure differently.
            assertTrue(failure.getMessage().contains("Expected '{' but found IDENTIFIER"),
                    failure.getMessage());
            assertEquals(1, failure.getSourceLocation().getCharIndex());
            assertEquals(42, context.eval(ProtosLanguage.ID, "40 + 2").asInt());
        }
    }

    @Test
    void contextsOfOneEngineRunTheSameCompilerCode() {
        try (Engine engine = Engine.create(ProtosLanguage.ID)) {
            int compiled = compilerTargets(engine);
            assertTrue(compiled > 0);
            assertEquals(compiled, compilerTargets(engine));
        }
    }

    private static int compilerTargets(Engine engine) {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).engine(engine).build()) {
            assertEquals(3, context.eval(ProtosLanguage.ID, "1 + 2").asInt());
            context.enter();
            try {
                return ProtosLanguageContext.current().languageForTesting()
                        .compilerSourceTargetCountForTesting();
            } finally {
                context.leave();
            }
        }
    }

    @Test
    void aSelectedCoreMayChangeOnlyTheLayoutOfObject() throws IOException {
        Path core = copyCore();
        String standard = Files.readString(core.resolve(OBJECT));
        Files.writeString(core.resolve(OBJECT), "// Another comment.\n\n" + standard);
        assertEquals(42, evaluate(core));
    }

    @Test
    void aSelectedCoreCannotChangeObject() throws IOException {
        Path core = copyCore();
        String standard = Files.readString(core.resolve(OBJECT));
        Files.writeString(core.resolve(OBJECT), standard + "\n_another: 1\n");
        PolyglotException failure =
                assertThrows(PolyglotException.class, () -> evaluate(core));
        assertTrue(failure.getMessage().contains("differs from the standard Object"),
                failure.getMessage());
        assertFalse(failure.isInternalError());
    }

    @Test
    void aSelectedCoreNeedsAValidObject() throws IOException {
        Path core = copyCore();
        Files.writeString(core.resolve(OBJECT), "a b");
        assertThrows(PolyglotException.class, () -> evaluate(core));
        Files.delete(core.resolve(OBJECT));
        PolyglotException missing =
                assertThrows(PolyglotException.class, () -> evaluate(core));
        assertTrue(missing.getMessage().contains(OBJECT), missing.getMessage());
    }

    private static int evaluate(Path core) {
        try (Context context = Context.newBuilder(ProtosLanguage.ID)
                .option("protos.CoreRoot", core.toString())
                .build()) {
            return context.eval(ProtosLanguage.ID, "40 + 2").asInt();
        }
    }

    private Path copyCore() throws IOException {
        Path copy = directory.resolve("lib").resolve("core");
        try (Stream<Path> tree = Files.walk(CORE)) {
            for (Path file : tree.toList()) {
                Path target = copy.resolve(CORE.relativize(file).toString());
                if (Files.isDirectory(file)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(file, target);
                }
            }
        }
        return copy;
    }
}
