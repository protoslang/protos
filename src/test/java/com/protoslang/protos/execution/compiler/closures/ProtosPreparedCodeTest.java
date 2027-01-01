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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.protoslang.protos.parser.ast.SurfaceSequence;
import com.protoslang.protos.runtime.ProtosActivation;
import com.protoslang.protos.runtime.ProtosClosureValue;
import com.protoslang.protos.runtime.ProtosNumericValueSupport;
import com.oracle.truffle.api.bytecode.Instruction;
import com.oracle.truffle.api.source.Source;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Prepared code written in one Context and rebuilt in another has the roots, facts and results of
 * the ordinary lowering, without its canonical syntax.
 */
final class ProtosPreparedCodeTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final Path SEED = Path.of("scripts", "build", "frontend-seed.bin");
    private static final String NAME = "prepared-code.protos";

    private static final String CAPTURES = """
            make: (seed) => {
                () => { seed = seed + 1; seed }
            }
            pair: (seed) => {
                count: seed
                incA: () => { count = count + 1; count }
                incB: () => { count = count + 10; count }
                Array(incA, incB)
            }
            first: make(1)
            p: pair(0)
            incA: p[0]
            incB: p[1]
            first() * 1000000 + incA() * 10000 + incB() * 100 + incA()
            """;

    private static final String PARAMETERS = """
            f: (a, b: 2, c: a + 1, ...rest) => {
                rest.size() * 1000 + c * 10 + b
            }
            f(5) * 100000 + f(1, 3, 4, 7, 8) + f(1, c: 7)
            """;

    private static final String CONTROL = """
            early: (x) => {
                each: (g) => g()
                each(() => { ^ (x + 1) })
                0
            }
            obj: {
                v: 40
                make: () => { () => v + 2 }
            }
            made: obj.make()
            early(41) * 1000 + made()
            """;

    /** Reaches the slow path of callbacks with captures, nesting and a caret return. */
    private static final String SLOW_CALLBACKS = """
            custom: {
                ifTrue: (callback) => callback()
                each: (callback) => {
                    callback(5)
                    callback(6)
                }
            }
            nested: (flag, values, x) => {
                total: x
                values.each(element => {
                    seen: element + total
                    flag.ifTrue(() => {
                        total = total + seen
                        add: () => { total = total + 1 }
                        add()
                        flag.ifTrue(() => { total = total + element })
                    })
                })
                total
            }
            leave: (flag) => {
                flag.ifTrue(() => { ^42 })
                0
            }
            standard: nested(true, [5, 6], 1)
            selected: nested(custom, custom, 1)
            standard * 1000000 + selected * 1000 + leave(custom) + leave(false)
            """;

    private static final List<String> PROGRAMS =
            List.of(CAPTURES, PARAMETERS, CONTROL, SLOW_CALLBACKS);

    @Test
    void preparedProgramsGiveTheOrdinaryResults() throws Exception {
        for (String program : PROGRAMS) {
            assertPreparedResult(program);
        }
    }

    @Test
    void closuresPreparedBeforePublicationAreRejectedAfterwards() throws Exception {
        byte[] bytes = prepare(CAPTURES, false);
        Source source = source(CAPTURES, NAME);
        inContext(() -> {
            ProtosActivation module = module();
            ProtosBytecodeRootNode entry =
                    group(ProtosPreparedCode.read(bytes, source)).entryRoot();
            IllegalStateException rejected = assertThrows(
                    IllegalStateException.class, () -> entry.getCallTarget().call(module));
            assertEquals(
                    "prepared code was lowered for another publication phase",
                    rejected.getMessage());
        });
    }

    @Test
    void frontendSourcesRoundTripWithTheSameCode() throws Exception {
        List<Source> sources = new ArrayList<>();
        List<SurfaceSequence> programs = new ArrayList<>();
        ProtosFrontendSeed.read(SEED).entries().forEach((name, entry) -> {
            if (name.startsWith("core/") || name.startsWith("source/")) {
                sources.add(source(entry.characters(), name));
                programs.add(entry.program());
            }
        });
        List<byte[]> prepared = new ArrayList<>();
        List<List<String>> ordinary = new ArrayList<>();
        inContext(() -> {
            module();
            for (int index = 0; index < sources.size(); index++) {
                Source source = sources.get(index);
                ProtosBytecodeRootNode entry =
                        language().lowerModule(source, programs.get(index), true);
                ordinary.add(instructions(entry));
                prepared.add(ProtosPreparedCode.capture(entry, source));
            }
        });
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        inContext(() -> {
            module();
            for (int index = 0; index < sources.size(); index++) {
                Source source = sources.get(index);
                byte[] bytes = prepared.get(index);
                digest.update(bytes);
                assertArrayEquals(
                        bytes,
                        ProtosPreparedCode.capture(
                                language().lowerModule(source, programs.get(index), true), source),
                        source.getName());
                assertEquals(
                        ordinary.get(index),
                        instructions(group(ProtosPreparedCode.read(bytes, source)).entryRoot()),
                        source.getName());
            }
        });
        assertTrue(!sources.isEmpty());
        // Equal in every process that prepares the same sources.
        System.out.println("PREPARED_CODE_BYTES="
                + prepared.stream().mapToInt(bytes -> bytes.length).sum()
                + " SHA256=" + HexFormat.of().formatHex(digest.digest()));
    }

    @Test
    void theBuildWritesTheSameCode() throws Exception {
        ProtosFrontendSeed seed = ProtosFrontendSeed.read(SEED);
        Path library = Path.of("protos", "lib");
        List<String> names = ProtosPreparedCodeGenerator.sourceNames(library);
        assertTrue(!names.isEmpty());
        inContext(() -> {
            module();
            for (String name : names) {
                String characters = Files.readString(library.resolve(name));
                Source source = source(characters, name);
                SurfaceSequence stored = seed.program(characters);
                SurfaceSequence program =
                        stored != null ? stored : ProtosTestFrontend.parse(characters);
                assertArrayEquals(
                        ProtosPreparedCode.capture(
                                language().lowerModule(source, program, true), source),
                        preparedResource(name),
                        name);
            }
            Path tools = Path.of("protos", "tools");
            for (String name : ProtosPreparedCodeGenerator.sourceNames(tools)) {
                Source source = source(Files.readString(tools.resolve(name)), name);
                assertTrue(ProtosPreparedCodeLibrary.find(source, true) != null,
                        () -> name + " has no prepared code");
            }
        });
    }

    /**
     * The seed may be older than the library, but its trees are those of the current parser. The
     * parser that wrote the seed is stored in it: while its sources are the current ones, Core and
     * the parser itself are enough. Any other parser recognizes every stored source again.
     */
    @Test
    void storedTreesAreThoseOfTheCurrentParser() throws Exception {
        Path library = Path.of("protos", "lib");
        ProtosFrontendSeed seed = ProtosFrontendSeed.read(SEED);
        boolean sameParser = true;
        for (String name : ProtosPreparedCodeGenerator.sourceNames(library)) {
            if (name.startsWith("source/")) {
                sameParser &= seed.program(Files.readString(library.resolve(name))) != null;
            }
        }
        boolean everything = !sameParser;
        inContext(() -> seed.entries().forEach((name, entry) -> {
            if (everything || name.startsWith("core/") || name.startsWith("source/")) {
                assertTrue(entry.program().equals(ProtosTestFrontend.parse(entry.characters())),
                        () -> name + " has another tree in the seed; run make frontend-seed");
            }
        }));
    }

    @Test
    void sourcesUsePreparedCodeOnlyForTheirExactContent() throws Exception {
        String name = "collections/internal/ArrayOrdering.protos";
        String characters = Files.readString(Path.of("protos", "lib").resolve(name));
        inContext(() -> {
            // Core itself runs prepared code, so its Closures carry no canonical syntax.
            ProtosClosureValue fail = (ProtosClosureValue) new ProtosCoreBootstrap()
                    .bootstrap(CORE).bindings().readLocalSlot("fail").orElseThrow();
            assertTrue(fail.hasSourceDefinitionForRuntime());
            assertNull(fail.definition());

            Source elsewhere = source(characters, "elsewhere.protos");
            assertSame(elsewhere, ProtosPreparedCodeLibrary.find(elsewhere, true).source());
            String changed = (characters.startsWith("/") ? "\n" : "/") + characters.substring(1);
            assertEquals(characters.length(), changed.length());
            assertNull(ProtosPreparedCodeLibrary.find(source(changed, name), true));
            assertNull(ProtosPreparedCodeLibrary.find(source(characters + "\n", name), true));
        });
    }

    /** Object.protos runs before the standard Object is published, and its methods afterwards. */
    @Test
    void objectMethodsPreparedBeforePublicationRunTheirLaterCode() throws Exception {
        Source source = source(
                Files.readString(CORE.resolve("Object.protos")), "Object.protos");
        inContext(() -> {
            ProtosActivation module = module();
            ProtosPreparedCode before = ProtosPreparedCodeLibrary.find(source, false);
            assertArrayEquals(
                    ProtosPreparedCode.capture(lower(source, false), source),
                    preparedResource(ProtosPreparedCodeLibrary.entryName("core/Object.protos", false)));
            group(before).entryRoot().getCallTarget().call(module);

            ProtosActivation ordinary = module();
            lower(source, true).getCallTarget().call(ordinary);
            for (String name : List.of("_coreObjectInit", "_coreObjectEquals", "_coreObjectMatch",
                    "_coreObjectCreateSlot", "_coreObjectUpdateSlot", "ifNull", "ifNotNull",
                    "toString")) {
                ProtosClosureExecutionPlan created =
                        closure(module, name).executionPlan().orElseThrow();
                ProtosClosureExecutionPlan projected = language().effectiveExecutionPlan(created);
                assertNotSame(created, projected, name);
                assertSame(created.templateForRuntime(), projected.templateForRuntime(), name);
                assertTrue(projected.admissibleForCurrentStandardPublication(), name);
                assertSame(projected, language().effectiveExecutionPlan(created), name);
                assertSameRoot(
                        closure(ordinary, name).executionPlan().orElseThrow()
                                .bytecodeActivationRootForTesting(),
                        projected.bytecodeActivationRootForTesting(),
                        name);
            }
        });
    }

    @Test
    void classesCompiledAgainAreRecognized(@TempDir Path directory) throws Exception {
        Path file = directory.resolve("com/protoslang/protos/execution/Example.class");
        Files.createDirectories(file.getParent());
        Files.write(file, new byte[] {1, 2, 3});
        String fingerprint = ProtosPreparedCodeLibrary.classesFingerprint(directory);
        assertEquals(fingerprint, ProtosPreparedCodeLibrary.classesFingerprint(directory));
        Files.write(file, new byte[] {1, 2, 4});
        assertNotEquals(fingerprint, ProtosPreparedCodeLibrary.classesFingerprint(directory));
    }

    @Test
    void rebuiltClosuresKeepTheirFactsWithoutSyntax() throws Exception {
        byte[] bytes = prepare(CAPTURES + PARAMETERS, true);
        Source source = source(CAPTURES + PARAMETERS, NAME);
        inContext(() -> {
            ProtosActivation ordinary = module();
            lower(source, true).getCallTarget().call(ordinary);
            ProtosActivation rebuilt = module();
            group(ProtosPreparedCode.read(bytes, source)).entryRoot().getCallTarget().call(rebuilt);
            for (String name : List.of("make", "pair", "first", "incA", "incB", "f")) {
                ProtosClosureValue expected = closure(ordinary, name);
                ProtosClosureValue actual = closure(rebuilt, name);
                assertNull(actual.definition(), name);
                assertTrue(actual.hasSourceDefinitionForRuntime(), name);
                assertEquals(expected.sourceDefinitionOrNullForRuntime().span(),
                        actual.sourceDefinitionOrNullForRuntime().span(), name);
                assertEquals(expected.sourceDefinitionOrNullForRuntime().parameters(),
                        actual.sourceDefinitionOrNullForRuntime().parameters(), name);

                ProtosClosureExecutionPlan.Template expectedTemplate =
                        expected.executionTemplateOrNullForRuntime();
                ProtosClosureExecutionPlan.Template template =
                        actual.executionTemplateOrNullForRuntime();
                assertNull(template.bindingAnalysis(), name);
                assertSame(source, template.source(), name);
                assertEquals(expectedTemplate.capturedBindingsForTooling(),
                        template.capturedBindingsForTooling(), name);
                assertEquals(expectedTemplate.declaredInCreatorScopeForTooling(),
                        template.declaredInCreatorScopeForTooling(), name);
                assertEquals(expectedTemplate.mayObserveReturnHome(),
                        template.mayObserveReturnHome(), name);
                assertSameRoot(
                        expected.executionPlan().orElseThrow().bytecodeActivationRootForTesting(),
                        actual.executionPlan().orElseThrow().bytecodeActivationRootForTesting(),
                        name);
            }
        });
    }

    @Test
    void sourceInformationIsRebuiltWithoutReplacingPlans() throws Exception {
        byte[] bytes = prepare(CAPTURES, true);
        Source source = source(CAPTURES, NAME);
        inContext(() -> {
            ProtosActivation module = module();
            ProtosPreparedCode.Group group = group(ProtosPreparedCode.read(bytes, source));
            ProtosBytecodeRootNode entry = group.entryRoot();
            ProtosBytecodeRootNode ordinary = lower(source, true);
            entry.getRootNodes().ensureComplete();
            ordinary.getRootNodes().ensureComplete();
            assertSame(entry, group.entryRoot());
            for (int index = 0; index < ordinary.getRootNodes().count(); index++) {
                assertEquals(
                        ((ProtosBytecodeRootNode) ordinary.getRootNodes().getNode(index)).getSourceSection(),
                        ((ProtosBytecodeRootNode) entry.getRootNodes().getNode(index)).getSourceSection());
            }
            entry.getCallTarget().call(module);
            ProtosClosureExecutionPlan plan = closure(module, "first").executionPlan().orElseThrow();
            assertSame(plan, group.plan(plan.templateForRuntime().preparedMemberOrNull()));
        });
    }

    @Test
    void eachLanguageRebuildsItsOwnPlans() throws Exception {
        ProtosPreparedCode code =
                ProtosPreparedCode.read(prepare(CAPTURES, true), source(CAPTURES, NAME));
        List<ProtosClosureExecutionPlan> plans = new ArrayList<>();
        inContext(() -> {
            ProtosActivation module = module();
            assertSame(group(code), group(code));
            group(code).entryRoot().getCallTarget().call(module);
            plans.add(closure(module, "first").executionPlan().orElseThrow());
        });
        inContext(() -> {
            module();
            ProtosClosureExecutionPlan foreign = plans.get(0);
            ProtosClosureExecutionPlan plan = language().effectiveExecutionPlan(foreign);
            assertNotSame(foreign, plan);
            assertSame(foreign.templateForRuntime(), plan.templateForRuntime());
            assertSame(language(), plan.languageForRuntime());
            assertSame(plan, language().effectiveExecutionPlan(foreign));
        });
    }

    @Test
    void bytesOfAnotherSourceOrFormatAreRejected() throws Exception {
        byte[] bytes = prepare(CAPTURES, true);
        Source source = source(CAPTURES, NAME);
        assertThrows(IllegalArgumentException.class,
                () -> ProtosPreparedCode.read(bytes, source(CAPTURES + " ", NAME)));
        assertThrows(IllegalArgumentException.class,
                () -> ProtosPreparedCode.read(Arrays.copyOf(bytes, bytes.length - 1), source));
        assertThrows(IllegalArgumentException.class,
                () -> ProtosPreparedCode.read(Arrays.copyOf(bytes, bytes.length + 1), source));
        byte[] otherVersion = bytes.clone();
        otherVersion[7]++;
        assertThrows(IllegalArgumentException.class,
                () -> ProtosPreparedCode.read(otherVersion, source));
    }

    private static void assertPreparedResult(String program) throws Exception {
        byte[] bytes = prepare(program, true);
        Source source = source(program, NAME);
        inContext(() -> {
            String expected = run(lower(source, true));
            assertEquals(
                    expected,
                    run(group(ProtosPreparedCode.read(bytes, source)).entryRoot()),
                    program);
        });
    }

    private static String run(ProtosBytecodeRootNode entry) throws Exception {
        return ProtosNumericValueSupport.integerDecimalText(entry.getCallTarget().call(module()));
    }

    private static void assertSameRoot(
            ProtosBytecodeRootNode expected, ProtosBytecodeRootNode actual, String name) {
        assertTrue(actual.isSemanticActivationRoot(), name);
        assertEquals(expected.loweredAfterStandardPublication(),
                actual.loweredAfterStandardPublication(), name);
        assertEquals(expected.provablyNonSuspendingBody(), actual.provablyNonSuspendingBody(), name);
        assertEquals(expected.taskObservationProvenAbsent(),
                actual.taskObservationProvenAbsent(), name);
        assertEquals(expected.returnHomeProvenUnobservable(),
                actual.returnHomeProvenUnobservable(), name);
        ProtosBytecodeRootNode.LexicalFrameLayout expectedLayout = expected.lexicalFrameLayoutOrNull();
        ProtosBytecodeRootNode.LexicalFrameLayout layout = actual.lexicalFrameLayoutOrNull();
        assertEquals(expectedLayout.size(), layout.size(), name);
        assertEquals(expectedLayout.region(), layout.region(), name);
        for (int index = 0; index < layout.size(); index++) {
            assertEquals(expectedLayout.name(index), layout.name(index), name);
            assertEquals(expectedLayout.scopeSlot(index), layout.scopeSlot(index), name);
            assertEquals(expectedLayout.isParameter(index), layout.isParameter(index), name);
            assertEquals(expectedLayout.ordinal(index), layout.ordinal(index), name);
        }
    }

    private static byte[] preparedResource(String entryName) throws Exception {
        try (InputStream resource = ProtosPreparedCode.class.getClassLoader()
                .getResourceAsStream(ProtosPreparedCodeLibrary.resourceName(entryName))) {
            assertNotNull(resource, entryName);
            return resource.readAllBytes();
        }
    }

    /** The instruction names of every root of the group of {@code entry}. */
    private static List<String> instructions(ProtosBytecodeRootNode entry) {
        List<String> names = new ArrayList<>();
        for (var node : entry.getRootNodes().getNodes()) {
            names.add("root");
            for (Instruction instruction
                    : ((ProtosBytecodeRootNode) node).getBytecodeNode().getInstructionsAsList()) {
                names.add(instruction.getName());
            }
        }
        return names;
    }

    /** The prepared bytes of {@code program}, written in a Context that is closed afterwards. */
    private static byte[] prepare(String program, boolean afterPublication) throws Exception {
        List<byte[]> prepared = new ArrayList<>();
        Source source = source(program, NAME);
        inContext(() -> {
            module();
            prepared.add(ProtosPreparedCode.capture(lower(source, afterPublication), source));
        });
        return prepared.get(0);
    }

    private static ProtosBytecodeRootNode lower(Source source, boolean afterPublication) {
        return language().lowerModule(source, afterPublication);
    }

    private static ProtosPreparedCode.Group group(ProtosPreparedCode code) {
        return language().preparedGroup(code);
    }

    private static ProtosLanguage language() {
        return ProtosLanguageContext.current().languageForRuntime();
    }

    private static Source source(String characters, String name) {
        return Source.newBuilder(ProtosLanguage.ID, characters, name).build();
    }

    private static ProtosActivation module() throws Exception {
        return new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation();
    }

    private static ProtosClosureValue closure(ProtosActivation module, String name) {
        return (ProtosClosureValue) module.context().readLocalSlot(name).orElseThrow();
    }

    private static void inContext(Check check) throws Exception {
        try (Context context = Context.newBuilder(ProtosLanguage.ID).allowCreateThread(true).build()) {
            context.initialize(ProtosLanguage.ID);
            context.enter();
            try {
                check.run();
            } finally {
                context.leave();
            }
        }
    }

    @FunctionalInterface
    private interface Check {
        void run() throws Exception;
    }
}
