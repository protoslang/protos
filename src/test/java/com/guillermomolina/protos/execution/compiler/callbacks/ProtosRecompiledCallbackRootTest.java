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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.parser.ProtosParser;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosNumericValueSupport;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.oracle.truffle.api.TruffleLanguage.LanguageReference;
import com.oracle.truffle.api.bytecode.Instruction;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.source.SourceSection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

/**
 * Prototype evidence for prepared code: the slow-path root of a callback literal can be created
 * from a second compilation of the same source. The callback is identified by the position of its
 * plan cell in the declaring group, and its root is lowered over the original declaring root.
 */
final class ProtosRecompiledCallbackRootTest {
    private static final Path CORE = Path.of("protos", "lib", "core");
    private static final Path FRONTEND_SOURCES =
            Path.of("protos", "lib", "source", "internal", "bootstrap", "sources.txt");
    private static final LanguageReference<ProtosLanguage> LANGUAGE_REF =
            LanguageReference.create(ProtosLanguage.class);

    /** Reads and writes root, region and captured locals, nests callbacks and leaves with a caret. */
    private static final String FIXTURE = """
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

    @Test
    void recompiledFrontendSourcesDeclareTheSameCallbacks() throws Exception {
        inContext(() -> {
            module();
            int callbacks = 0;
            for (String line : Files.readAllLines(FRONTEND_SOURCES)) {
                if (line.isBlank()) {
                    continue;
                }
                String characters = Files.readString(Path.of(line.strip()));
                callbacks += assertRecompiledCallbacksMatch(characters, line.strip());
            }
            assertTrue(callbacks > 0, "the frontend sources declare callback literals");
            System.out.println("RECOMPILED_CALLBACKS=" + callbacks);
        });
    }

    @Test
    void recompiledFixtureDeclaresTheSameCallbacks() throws Exception {
        inContext(() -> {
            module();
            assertTrue(assertRecompiledCallbacksMatch(FIXTURE, "recompiled-callback.protos") > 0);
        });
    }

    @Test
    void slowPathRunsRootsCreatedFromTheRecompiledSource() throws Exception {
        inContext(() -> {
            ProtosBytecodeRootNode ordinary = lower(FIXTURE, "recompiled-callback.protos");
            String expected = decimal(ordinary.getCallTarget().call(module()));
            assertTrue(Group.of(ordinary).callbacks.stream().anyMatch(Callback::hasPlan),
                    "the fixture must reach a slow path");

            ProtosBytecodeRootNode original = lower(FIXTURE, "recompiled-callback.protos");
            Group first = Group.of(original);
            Group second = Group.of(lower(FIXTURE, "recompiled-callback.protos"));
            assertEquals(first.callbacks.size(), second.callbacks.size());
            for (int index = 0; index < first.callbacks.size(); index++) {
                Callback callback = first.callbacks.get(index);
                callback.cell().freeze(
                        second.callbacks.get(index).cell().planDeclaredOver(callback.owner()));
            }
            assertEquals(expected, decimal(original.getCallTarget().call(module())));
        });
    }

    /** Compares two compilations of one source; answers how many callbacks it declares. */
    private static int assertRecompiledCallbacksMatch(String characters, String name) {
        Group first = Group.of(lower(characters, name));
        Group second = Group.of(lower(characters, name));
        assertEquals(first.code, second.code, name);
        assertEquals(first.callbacks.size(), second.callbacks.size(), name);
        for (int index = 0; index < first.callbacks.size(); index++) {
            Callback callback = first.callbacks.get(index);
            Callback recompiled = second.callbacks.get(index);
            String position = name + ", callback " + index;
            assertEquals(callback.ownerIndex(), recompiled.ownerIndex(), position);
            assertEquals(callback.definition().span(), recompiled.definition().span(), position);

            // Both roots are lowered over the original declaring root, as prepared code would.
            ProtosBytecodeRootNode expected =
                    callback.cell().planDeclaredOver(callback.owner())
                            .bytecodeActivationRootForTesting();
            ProtosBytecodeRootNode actual =
                    recompiled.cell().planDeclaredOver(callback.owner())
                            .bytecodeActivationRootForTesting();
            assertEquals(Group.of(expected).code, Group.of(actual).code, position);
        }
        return first.callbacks.size();
    }

    /** One callback literal without a root of its own, with the root that declares it. */
    private record Callback(
            ProtosClosureExecutionPlanCell cell,
            CanonicalClosure definition,
            ProtosBytecodeRootNode owner,
            int ownerIndex) {

        boolean hasPlan() {
            try {
                return cell.plan() != null;
            } catch (NullPointerException unresolved) {
                return false;
            }
        }
    }

    /** The code of one bytecode group as text, and its callbacks in instruction order. */
    private static final class Group {
        final List<String> code = new ArrayList<>();
        final List<Callback> callbacks = new ArrayList<>();
        private final List<ProtosBytecodeRootNode> roots = new ArrayList<>();
        private final Map<ProtosClosureExecutionPlanCell, Integer> cells = new IdentityHashMap<>();
        private final Map<ProtosClosureExecutionPlanCell, ProtosBytecodeRootNode> owners =
                new IdentityHashMap<>();

        static Group of(ProtosBytecodeRootNode entry) {
            Group group = new Group();
            for (var node : entry.getRootNodes().getNodes()) {
                group.roots.add((ProtosBytecodeRootNode) node);
            }
            for (int index = 0; index < group.roots.size(); index++) {
                ProtosBytecodeRootNode root = group.roots.get(index);
                for (Instruction instruction : root.getBytecodeNode().getInstructionsAsList()) {
                    group.code.add(index + ": " + group.describe(instruction, root, index));
                }
            }
            return group;
        }

        private String describe(Instruction instruction, ProtosBytecodeRootNode root, int index) {
            StringBuilder text = new StringBuilder(instruction.getName());
            CanonicalClosure definition = null;
            for (Instruction.Argument argument : instruction.getArguments()) {
                text.append(' ').append(argument.getName()).append('=');
                switch (argument.getKind()) {
                    case CONSTANT -> {
                        Object constant = argument.asConstant();
                        if (constant instanceof CanonicalClosure closure) {
                            definition = closure;
                        }
                        if (constant instanceof ProtosClosureExecutionPlanCell cell) {
                            record(cell, definition, root, index);
                        }
                        text.append(describeConstant(constant));
                    }
                    case INTEGER -> text.append(argument.asInteger());
                    case LOCAL_OFFSET -> text.append(argument.asLocalOffset());
                    case LOCAL_INDEX -> text.append(argument.asLocalIndex());
                    case BYTECODE_INDEX -> text.append(argument.asBytecodeIndex());
                    default -> text.append(argument.getKind());
                }
            }
            return text.toString();
        }

        private void record(
                ProtosClosureExecutionPlanCell cell,
                CanonicalClosure definition,
                ProtosBytecodeRootNode root,
                int index) {
            boolean first = cells.putIfAbsent(cell, cells.size()) == null;
            if (!cell.isDeclaredCallback()) {
                return;
            }
            // A root is lowered over one declaring root, so its cell must belong to only one.
            ProtosBytecodeRootNode owner = owners.putIfAbsent(cell, root);
            if (first) {
                assertNull(owner);
                assertTrue(definition != null, "a callback cell follows its definition");
                callbacks.add(new Callback(cell, definition, root, index));
            } else {
                assertSame(owner, root, "one callback cell is shared by two declaring roots");
            }
        }

        private String describeConstant(Object constant) {
            if (constant == null) {
                return "null";
            }
            if (constant instanceof ProtosClosureExecutionPlanCell cell) {
                return "cell " + cells.get(cell);
            }
            if (constant instanceof CanonicalClosure closure) {
                return "closure " + closure.span();
            }
            if (constant instanceof ProtosBytecodeRootNode root) {
                int own = roots.indexOf(root);
                return own >= 0 ? "root " + own : "outer root " + System.identityHashCode(root);
            }
            if (constant instanceof ProtosBytecodeRootNode.LexicalFrameLayout layout) {
                StringBuilder text = new StringBuilder("layout");
                for (int slot = 0; slot < layout.size(); slot++) {
                    text.append(' ').append(layout.name(slot))
                            .append('/').append(layout.scopeSlot(slot));
                }
                return text.toString();
            }
            if (constant instanceof SourceSection section) {
                return "section " + section.getCharIndex() + "+" + section.getCharLength();
            }
            if (constant instanceof long[] values) {
                return java.util.Arrays.toString(values);
            }
            if (constant instanceof Object[] values) {
                return java.util.Arrays.toString(values);
            }
            // Identity hashes differ between compilations and are not part of the code.
            return constant.getClass().getSimpleName() + " "
                    + constant.toString().replaceAll("@[0-9a-f]+", "");
        }
    }

    private static ProtosActivation module() throws Exception {
        return new ProtosCoreBootstrap().bootstrap(CORE).newModuleActivation();
    }

    private static ProtosBytecodeRootNode lower(String characters, String name) {
        Source source = Source.newBuilder(ProtosLanguage.ID, characters, name).build();
        CanonicalSequence sequence = (CanonicalSequence) new Canonicalizer()
                .canonicalize(new ProtosParser(characters).parseProgram());
        return new CanonicalToBytecodeLowerer(LANGUAGE_REF.get(null), source).lowerRoot(sequence);
    }

    private static String decimal(Object value) {
        return ProtosNumericValueSupport.integerDecimalText(value);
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
