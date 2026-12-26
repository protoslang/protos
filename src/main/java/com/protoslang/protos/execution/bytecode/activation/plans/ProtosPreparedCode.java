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

import com.protoslang.protos.runtime.ProtosNullValue;
import com.protoslang.protos.runtime.ProtosObjectValue;
import com.protoslang.protos.runtime.ProtosStringValue;
import com.protoslang.protos.semantic.ast.CanonicalIntrinsic;
import com.protoslang.protos.source.SourceSpan;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.bytecode.BytecodeRootNodes;
import com.oracle.truffle.api.bytecode.serialization.BytecodeDeserializer;
import com.oracle.truffle.api.bytecode.serialization.BytecodeSerializer;
import com.oracle.truffle.api.bytecode.serialization.SerializationUtils;
import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.frame.FrameSlotKind;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.source.SourceSection;
import com.oracle.truffle.api.strings.TruffleString;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOError;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Prepared executable code of one source: the group of Bytecode DSL roots its lowering produced,
 * as inert bytes that a language rebuilds without parsing, canonicalizing or lowering the source.
 *
 * <p>{@link #capture} writes the group through its generated serialization, with the static facts
 * its roots and Closure plans need. {@link #read} admits those bytes for the same source content
 * and keeps only inert data, so one instance serves every language. {@link Group} is the
 * executable side and belongs to one language.
 *
 * <p>A callback literal that ordinarily runs as an inline region has no root in the group, in
 * prepared code as in lowered code. When a slow path first needs one, the source is lowered again
 * and that root is created from the result; see {@link Group#callbackPlan}.
 */
final class ProtosPreparedCode {
    private static final int MAGIC = 0x50524550;
    private static final int FORMAT_VERSION = 1;

    /* The closed set of constant representations. */
    private static final byte TAG_SHARED = 0;
    private static final byte TAG_STRING = 1;
    private static final byte TAG_STRING_VALUE = 2;
    private static final byte TAG_BOOLEAN = 3;
    private static final byte TAG_INTEGER = 4;
    private static final byte TAG_LONG = 5;
    private static final byte TAG_DOUBLE = 6;
    private static final byte TAG_BIG_INTEGER = 7;
    private static final byte TAG_LONG_ARRAY = 8;
    private static final byte TAG_DOUBLE_ARRAY = 9;
    private static final byte TAG_BOOLEAN_ARRAY = 10;
    private static final byte TAG_STRING_ARRAY = 11;
    private static final byte TAG_SOURCE = 12;
    private static final byte TAG_SCOPE_DESCRIPTOR = 13;
    private static final byte TAG_LAYOUT = 14;
    private static final byte TAG_RESERVED_NAMES = 15;
    private static final byte TAG_INLINE_SCOPE = 16;
    private static final byte TAG_CLOSURE_CELL = 17;
    private static final byte TAG_CALLBACK_CELL = 18;
    private static final byte TAG_TRUFFLE_STRING = 19;
    private static final byte TAG_INTRINSIC_KIND = 20;

    /* Constants with one instance in the process, written as their position here. */
    private static final List<Object> SHARED_CONSTANTS = sharedConstants();

    private static List<Object> sharedConstants() {
        List<Object> shared = new ArrayList<>();
        shared.add(ProtosNullValue.INSTANCE);
        shared.add(ProtosObjectValue.rootObject());
        shared.addAll(Arrays.asList(ProtosNamedLexicalAccess.values()));
        shared.addAll(Arrays.asList(ProtosSlotMutation.values()));
        shared.addAll(Arrays.asList(ProtosStructuredPhase.values()));
        return List.copyOf(shared);
    }

    /** The Closure root at {@code index} of the group of {@code code}. */
    record Member(ProtosPreparedCode code, int index) {}

    /** Static facts the lowering proved for one root. */
    private record RootFacts(
            boolean provablyNonSuspendingBody,
            boolean taskObservationProvenAbsent,
            boolean returnHomeProvenUnobservable,
            ProtosBytecodeRootNode.LexicalFrameLayout layout) {}

    private final Source source;
    private final boolean loweredAfterStandardPublication;
    private final RootFacts[] roots;
    /* By root index; null for a root that is not a Closure. */
    private final ProtosClosureExecutionPlan.Template[] templates;
    private final int callbackCount;
    private final byte[] payload;

    private ProtosPreparedCode(byte[] bytes, Source source, byte[] sourceDigest)
            throws IOException {
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        DataInput in = SerializationUtils.createByteBufferDataInput(buffer);
        int limit = bytes.length;
        if (in.readInt() != MAGIC || in.readInt() != FORMAT_VERSION) {
            throw new IllegalArgumentException("not prepared code of this format version");
        }
        byte[] digest = new byte[count(in, limit)];
        in.readFully(digest);
        if (!Arrays.equals(digest, sourceDigest)) {
            throw new IllegalArgumentException(
                    "prepared code belongs to another content of " + source.getName());
        }
        this.source = source;
        this.loweredAfterStandardPublication = in.readBoolean();
        this.roots = new RootFacts[count(in, limit)];
        this.templates = new ProtosClosureExecutionPlan.Template[roots.length];
        for (int index = 0; index < roots.length; index++) {
            roots[index] = new RootFacts(
                    in.readBoolean(),
                    in.readBoolean(),
                    in.readBoolean(),
                    in.readBoolean() ? readLayout(in, limit) : null);
            if (in.readBoolean()) {
                templates[index] = readTemplate(in, limit, index);
            }
        }
        this.callbackCount = count(in, limit);
        this.payload = new byte[count(in, limit)];
        in.readFully(payload);
        if (buffer.hasRemaining()) {
            throw new IllegalArgumentException("trailing bytes after prepared code");
        }
    }

    Source source() {
        return source;
    }

    boolean loweredAfterStandardPublication() {
        return loweredAfterStandardPublication;
    }

    // Writing

    /**
     * The prepared code of the group of {@code entry}, the first root of {@code source}. The
     * group must be complete: every ordinary Closure has its plan.
     */
    @TruffleBoundary
    static byte[] capture(ProtosBytecodeRootNode entry, Source source) {
        Writer writer = new Writer(entry, source);
        byte[] payload = writer.payload();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(MAGIC);
            out.writeInt(FORMAT_VERSION);
            byte[] digest = contentDigest(source);
            out.writeInt(digest.length);
            out.write(digest);
            out.writeBoolean(entry.loweredAfterStandardPublication());
            out.writeInt(writer.roots.size());
            for (int index = 0; index < writer.roots.size(); index++) {
                writeRoot(out, writer.roots.get(index), writer.plans[index]);
            }
            out.writeInt(writer.callbacks.size());
            out.writeInt(payload.length);
            out.write(payload);
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
        return bytes.toByteArray();
    }

    private static void writeRoot(
            DataOutput out, ProtosBytecodeRootNode root, ProtosClosureExecutionPlan plan)
            throws IOException {
        if (!root.isSemanticActivationRoot() || root.declaredOverMaterializedFrame()) {
            throw new IllegalArgumentException("prepared code admits only roots of the source itself");
        }
        out.writeBoolean(root.provablyNonSuspendingBody());
        out.writeBoolean(root.taskObservationProvenAbsent());
        out.writeBoolean(root.returnHomeProvenUnobservable());
        ProtosBytecodeRootNode.LexicalFrameLayout layout = root.lexicalFrameLayoutOrNull();
        out.writeBoolean(layout != null);
        if (layout != null) {
            writeLayout(out, layout);
        }
        out.writeBoolean(plan != null);
        if (plan != null) {
            writeTemplate(out, plan.templateForRuntime());
        }
    }

    private static void writeTemplate(
            DataOutput out, ProtosClosureExecutionPlan.Template template) throws IOException {
        ProtosClosureDefinition definition = template.sourceDefinition();
        out.writeInt(definition.span().startOffset());
        out.writeInt(definition.span().endOffset());
        out.writeInt(definition.parameters().size());
        for (ProtosClosureDefinition.Parameter parameter : definition.parameters()) {
            writeText(out, parameter.name());
            out.writeBoolean(parameter.rest());
            out.writeBoolean(parameter.hasDefault());
        }
        List<ProtosClosureExecutionPlan.CapturedBindingForTooling> captured =
                template.capturedBindingsForTooling();
        out.writeInt(captured.size());
        for (ProtosClosureExecutionPlan.CapturedBindingForTooling binding : captured) {
            writeText(out, binding.name());
            out.writeInt(binding.depth());
            out.writeInt(binding.slot());
        }
        out.writeBoolean(template.declaredInCreatorScopeForTooling());
        out.writeBoolean(template.mayObserveReturnHome());
    }

    /** Writes one lowered group; it holds roots and plans only while it is in use. */
    private static final class Writer implements BytecodeSerializer {
        private final Source source;
        private final BytecodeRootNodes<ProtosBytecodeRootNode> nodes;
        private final List<ProtosBytecodeRootNode> roots;
        private final Map<ProtosBytecodeRootNode, Integer> indices = new IdentityHashMap<>();
        private final ProtosClosureExecutionPlan[] plans;
        /* The cells of the callbacks without a root, in the order they are first written. */
        private final List<ProtosClosureExecutionPlanCell> callbacks = new ArrayList<>();

        /* The generated root declares its group with a wildcard. */
        @SuppressWarnings("unchecked")
        Writer(ProtosBytecodeRootNode entry, Source source) {
            this.source = Objects.requireNonNull(source, "source");
            this.nodes = (BytecodeRootNodes<ProtosBytecodeRootNode>) entry.getRootNodes();
            this.roots = nodes.getNodes();
            if (roots.get(0) != entry) {
                throw new IllegalArgumentException("prepared code starts at the first root of a source");
            }
            for (int index = 0; index < roots.size(); index++) {
                indices.put(roots.get(index), index);
            }
            this.plans = new ProtosClosureExecutionPlan[roots.size()];
        }

        byte[] payload() {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try {
                nodes.serialize(new DataOutputStream(bytes), this);
            } catch (IOException failure) {
                throw new IllegalStateException("cannot prepare " + source.getName(), failure);
            }
            return bytes.toByteArray();
        }

        @Override
        public void serialize(SerializerContext context, DataOutput out, Object constant)
                throws IOException {
            if (constant instanceof ProtosClosureExecutionPlanCell cell) {
                writeCell(out, cell);
            } else if (constant instanceof Source other) {
                if (!other.equals(source)) {
                    throw new IllegalArgumentException("a constant refers to another source");
                }
                out.writeByte(TAG_SOURCE);
            } else {
                writeConstant(out, constant);
            }
        }

        private void writeCell(DataOutput out, ProtosClosureExecutionPlanCell cell)
                throws IOException {
            if (cell.isDeclaredCallback()) {
                int index = callbacks.indexOf(cell);
                if (index < 0) {
                    index = callbacks.size();
                    callbacks.add(cell);
                }
                out.writeByte(TAG_CALLBACK_CELL);
                out.writeInt(index);
                return;
            }
            ProtosClosureExecutionPlan plan = cell.plan();
            Integer index = indices.get(plan.bytecodeActivationRootForInspection());
            if (index == null || (plans[index] != null && plans[index] != plan)) {
                throw new IllegalArgumentException("a Closure is not one root of the prepared group");
            }
            plans[index] = plan;
            out.writeByte(TAG_CLOSURE_CELL);
            out.writeInt(index);
        }
    }

    private static void writeConstant(DataOutput out, Object constant) throws IOException {
        int shared = sharedIndex(constant);
        if (shared >= 0) {
            out.writeByte(TAG_SHARED);
            out.writeInt(shared);
        } else if (constant instanceof String text) {
            out.writeByte(TAG_STRING);
            writeText(out, text);
        } else if (constant instanceof ProtosStringValue text) {
            out.writeByte(TAG_STRING_VALUE);
            writeText(out, text.value());
        } else if (constant instanceof TruffleString text) {
            out.writeByte(TAG_TRUFFLE_STRING);
            writeText(out, text.toJavaStringUncached());
        } else if (constant instanceof CanonicalIntrinsic.Kind kind) {
            // Not a shared constant: a native image initializes the syntax types at run time.
            out.writeByte(TAG_INTRINSIC_KIND);
            writeText(out, kind.name());
        } else if (constant instanceof Boolean value) {
            out.writeByte(TAG_BOOLEAN);
            out.writeBoolean(value);
        } else if (constant instanceof Integer value) {
            out.writeByte(TAG_INTEGER);
            out.writeInt(value);
        } else if (constant instanceof Long value) {
            out.writeByte(TAG_LONG);
            out.writeLong(value);
        } else if (constant instanceof Double value) {
            out.writeByte(TAG_DOUBLE);
            out.writeLong(Double.doubleToRawLongBits(value));
        } else if (constant instanceof BigInteger value) {
            byte[] magnitude = value.toByteArray();
            out.writeByte(TAG_BIG_INTEGER);
            out.writeInt(magnitude.length);
            out.write(magnitude);
        } else if (constant instanceof long[] values) {
            out.writeByte(TAG_LONG_ARRAY);
            out.writeInt(values.length);
            for (long value : values) {
                out.writeLong(value);
            }
        } else if (constant instanceof double[] values) {
            out.writeByte(TAG_DOUBLE_ARRAY);
            out.writeInt(values.length);
            for (double value : values) {
                out.writeLong(Double.doubleToRawLongBits(value));
            }
        } else if (constant instanceof boolean[] values) {
            out.writeByte(TAG_BOOLEAN_ARRAY);
            out.writeInt(values.length);
            for (boolean value : values) {
                out.writeBoolean(value);
            }
        } else if (constant instanceof String[] values) {
            out.writeByte(TAG_STRING_ARRAY);
            writeTexts(out, Arrays.asList(values));
        } else if (constant instanceof FrameDescriptor descriptor) {
            // The only descriptor constants are scope frames, whose slots are all objects.
            out.writeByte(TAG_SCOPE_DESCRIPTOR);
            out.writeInt(descriptor.getNumberOfSlots());
        } else if (constant instanceof ProtosBytecodeRootNode.LexicalFrameLayout layout) {
            out.writeByte(TAG_LAYOUT);
            writeLayout(out, layout);
        } else if (constant instanceof ProtosBytecodeRootNode.ComposeReservedNames reserved) {
            out.writeByte(TAG_RESERVED_NAMES);
            writeTexts(out, reserved.names());
        } else if (constant instanceof ProtosBytecodeRootNode.InlineScopeFrameInfo scope) {
            out.writeByte(TAG_INLINE_SCOPE);
            out.writeInt(scope.region());
            writeTexts(out, scope.names());
        } else {
            throw new IllegalArgumentException(
                    "prepared code cannot represent a constant of " + constant.getClass().getName());
        }
    }

    private static int sharedIndex(Object constant) {
        for (int index = 0; index < SHARED_CONSTANTS.size(); index++) {
            if (SHARED_CONSTANTS.get(index) == constant) {
                return index;
            }
        }
        return -1;
    }

    private static void writeLayout(
            DataOutput out, ProtosBytecodeRootNode.LexicalFrameLayout layout) throws IOException {
        out.writeInt(layout.size());
        for (int index = 0; index < layout.size(); index++) {
            writeText(out, layout.name(index));
            out.writeInt(layout.scopeSlot(index));
            out.writeBoolean(layout.isParameter(index));
            out.writeInt(layout.ordinal(index));
        }
        out.writeInt(layout.region());
    }

    /* An entry of {@code texts} may be null: an unlabeled argument. */
    private static void writeTexts(DataOutput out, List<String> texts) throws IOException {
        out.writeInt(texts.size());
        for (String text : texts) {
            out.writeBoolean(text != null);
            if (text != null) {
                writeText(out, text);
            }
        }
    }

    private static void writeText(DataOutput out, String text) throws IOException {
        out.writeInt(text.length());
        out.writeChars(text);
    }

    /** Identifies the characters of {@code source}. */
    static byte[] contentDigest(Source source) {
        return sha256()
                .digest(source.getCharacters().toString().getBytes(StandardCharsets.UTF_16BE));
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    // Reading

    /**
     * Admits prepared {@code bytes} for {@code source}.
     *
     * @throws IllegalArgumentException when the bytes are not prepared code of this format or
     *     were prepared from another source content
     */
    static ProtosPreparedCode read(byte[] bytes, Source source) {
        return read(bytes, source, contentDigest(source));
    }

    /** As above, with the already computed {@code sourceDigest} of {@code source}. */
    @TruffleBoundary
    static ProtosPreparedCode read(byte[] bytes, Source source, byte[] sourceDigest) {
        Objects.requireNonNull(bytes, "bytes");
        Objects.requireNonNull(source, "source");
        try {
            return new ProtosPreparedCode(bytes, source, sourceDigest);
        } catch (IOException incomplete) {
            throw new IllegalArgumentException(
                    "incomplete prepared code of " + source.getName(), incomplete);
        }
    }

    private ProtosClosureExecutionPlan.Template readTemplate(DataInput in, int limit, int index)
            throws IOException {
        SourceSpan span = new SourceSpan(in.readInt(), in.readInt());
        List<ProtosClosureDefinition.Parameter> parameters = new ArrayList<>();
        for (int remaining = count(in, limit); remaining > 0; remaining--) {
            parameters.add(new ProtosClosureDefinition.Parameter(
                    readText(in, limit), in.readBoolean(), in.readBoolean()));
        }
        List<ProtosClosureExecutionPlan.CapturedBindingForTooling> captured = new ArrayList<>();
        for (int remaining = count(in, limit); remaining > 0; remaining--) {
            captured.add(new ProtosClosureExecutionPlan.CapturedBindingForTooling(
                    readText(in, limit), in.readInt(), in.readInt()));
        }
        return new ProtosClosureExecutionPlan.Template(
                ProtosClosureDefinition.prepared(span, parameters),
                source,
                captured,
                in.readBoolean(),
                in.readBoolean(),
                new Member(this, index));
    }

    private static ProtosBytecodeRootNode.LexicalFrameLayout readLayout(DataInput in, int limit)
            throws IOException {
        int size = count(in, limit);
        String[] names = new String[size];
        int[] scopeSlots = new int[size];
        boolean[] parameters = new boolean[size];
        int[] ordinals = new int[size];
        for (int index = 0; index < size; index++) {
            names[index] = readText(in, limit);
            scopeSlots[index] = in.readInt();
            parameters[index] = in.readBoolean();
            ordinals[index] = in.readInt();
        }
        return new ProtosBytecodeRootNode.LexicalFrameLayout(
                names, scopeSlots, in.readInt(), parameters, ordinals);
    }

    private static String[] readTexts(DataInput in, int limit) throws IOException {
        String[] texts = new String[count(in, limit)];
        for (int index = 0; index < texts.length; index++) {
            texts[index] = in.readBoolean() ? readText(in, limit) : null;
        }
        return texts;
    }

    /* Interned: names reach property caches that compare keys by identity. */
    private static String readText(DataInput in, int limit) throws IOException {
        char[] characters = new char[count(in, limit)];
        for (int index = 0; index < characters.length; index++) {
            characters[index] = in.readChar();
        }
        return new String(characters).intern();
    }

    /* A length that cannot exceed the {@code limit} bytes it is read from. */
    private static int count(DataInput in, int limit) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > limit) {
            throw new IOException("invalid length " + count);
        }
        return count;
    }

    // Execution

    /**
     * The executable roots and plans of prepared code in one language. They are complete once
     * constructed; the language shares them between its Contexts.
     */
    static final class Group {
        private final ProtosPreparedCode code;
        private final ProtosLanguage language;
        private final ProtosClosureExecutionPlanCell[] closures;
        private final ProtosClosureExecutionPlanCell[] callbacks;
        private final BytecodeRootNodes<ProtosBytecodeRootNode> nodes;
        /* The callback cells of the source lowered again; null until a slow path needs one. */
        private List<ProtosClosureExecutionPlanCell> loweredCallbacks;

        Group(ProtosPreparedCode code, ProtosLanguage language) {
            this.code = code;
            this.language = Objects.requireNonNull(language, "language");
            this.closures = new ProtosClosureExecutionPlanCell[code.roots.length];
            for (int index = 0; index < closures.length; index++) {
                if (code.templates[index] != null) {
                    closures[index] = ProtosClosureExecutionPlanCell.pendingGroup();
                }
            }
            this.callbacks = new ProtosClosureExecutionPlanCell[code.callbackCount];
            for (int index = 0; index < callbacks.length; index++) {
                int callback = index;
                callbacks[index] = ProtosClosureExecutionPlanCell.declaredCallback(
                        declaringRoot -> callbackPlan(callback, declaringRoot));
            }
            try {
                // The input is opened again for every reparse of the group.
                this.nodes = ProtosBytecodeRootNodeGen.deserialize(
                        language,
                        CanonicalToBytecodeLowerer.parseConfig(),
                        () -> SerializationUtils.createByteBufferDataInput(
                                ByteBuffer.wrap(code.payload)),
                        new ConstantReader(code, closures, callbacks));
            } catch (IOException | IOError invalid) {
                throw new IllegalStateException(
                        "invalid prepared code of " + code.source.getName(), invalid);
            }
            if (nodes.count() != code.roots.length) {
                throw new IllegalStateException(
                        "prepared code of " + code.source.getName() + " has an unexpected root count");
            }
            for (int index = 0; index < code.roots.length; index++) {
                restoreFacts(nodes.getNode(index), code.roots[index], closures[index] != null);
            }
            for (int index = 0; index < closures.length; index++) {
                if (closures[index] != null) {
                    closures[index].freeze(ProtosClosureExecutionPlan.prepared(
                            code.templates[index], language, nodes.getNode(index)));
                }
            }
        }

        /* The facts the lowering records on a root, before any plan wraps it. */
        private void restoreFacts(ProtosBytecodeRootNode root, RootFacts facts, boolean closure) {
            root.markSemanticActivationRoot();
            root.recordLoweredAfterStandardPublication(code.loweredAfterStandardPublication);
            root.recordReturnHomeProvenUnobservable(facts.returnHomeProvenUnobservable());
            root.recordProvablyNonSuspendingBody(facts.provablyNonSuspendingBody());
            root.recordTaskObservationProvenAbsent(facts.taskObservationProvenAbsent());
            if (facts.layout() != null) {
                root.recordLexicalFrameLayout(facts.layout());
            }
            if (ProtosDiagnosticRootIdentity.ENABLED) {
                SourceSection section = root.getSourceSection();
                ProtosDiagnosticRootIdentity.record(
                        root,
                        new ProtosDiagnosticRootIdentity.Span(
                                code.source,
                                section.getCharIndex(),
                                section.getCharLength(),
                                closure
                                        ? ProtosDiagnosticRootIdentity.CLOSURE
                                        : ProtosDiagnosticRootIdentity.TOP_LEVEL));
            }
            root.getBytecodeNode().setUncachedThreshold(0);
        }

        /** The root that runs the source. */
        ProtosBytecodeRootNode entryRoot() {
            return nodes.getNode(0);
        }

        ProtosClosureExecutionPlan plan(Member member) {
            if (member.code() != code) {
                throw new IllegalArgumentException("a Closure of other prepared code");
            }
            return closures[member.index()].plan();
        }

        /**
         * The plan that runs a Closure created by the code of the same source for the other
         * publication phase. The literal is the same one, so its {@code template} is kept.
         */
        ProtosClosureExecutionPlan projectedPlan(ProtosClosureExecutionPlan.Template template) {
            for (int index = 0; index < closures.length; index++) {
                ProtosClosureExecutionPlan.Template candidate = code.templates[index];
                if (candidate != null
                        && candidate.sourceDefinition().span()
                                .equals(template.sourceDefinition().span())) {
                    // The Closure already captured its bindings under the other code's layout.
                    if (!candidate.capturedBindingsForTooling()
                                    .equals(template.capturedBindingsForTooling())
                            || candidate.declaredInCreatorScopeForTooling()
                                    != template.declaredInCreatorScopeForTooling()) {
                        break;
                    }
                    return ProtosClosureExecutionPlan.prepared(
                            template, language, nodes.getNode(index));
                }
            }
            throw new IllegalStateException(
                    "prepared code of " + code.source.getName()
                            + " has no equivalent Closure for this publication phase");
        }

        /**
         * The plan of a callback literal that has no root in the group, created over {@code
         * declaringRoot} from the source lowered again.
         */
        private ProtosClosureExecutionPlan callbackPlan(
                int callback, ProtosBytecodeRootNode declaringRoot) {
            return loweredCallbacks().get(callback).planDeclaredOver(declaringRoot);
        }

        /*
         * A callback root reads the locals of its declaring root by position, so the new lowering
         * must be exactly the one this code was prepared from. Its group never executes.
         */
        @TruffleBoundary
        private synchronized List<ProtosClosureExecutionPlanCell> loweredCallbacks() {
            if (loweredCallbacks == null) {
                Writer lowered = new Writer(
                        language.lowerModule(code.source, code.loweredAfterStandardPublication),
                        code.source);
                if (!Arrays.equals(lowered.payload(), code.payload)) {
                    throw new IllegalStateException(
                            "prepared code of " + code.source.getName()
                                    + " differs from its source lowered again");
                }
                loweredCallbacks = lowered.callbacks;
            }
            return loweredCallbacks;
        }
    }

    /** Resolves a constant to the same cell or source in every reparse of the group. */
    private record ConstantReader(
            ProtosPreparedCode code,
            ProtosClosureExecutionPlanCell[] closures,
            ProtosClosureExecutionPlanCell[] callbacks)
            implements BytecodeDeserializer {

        @Override
        public Object deserialize(DeserializerContext context, DataInput in) throws IOException {
            int limit = code.payload.length;
            byte tag = in.readByte();
            return switch (tag) {
                case TAG_SHARED -> SHARED_CONSTANTS.get(in.readInt());
                case TAG_STRING -> readText(in, limit);
                case TAG_STRING_VALUE -> new ProtosStringValue(readText(in, limit));
                case TAG_BOOLEAN -> in.readBoolean();
                case TAG_INTEGER -> in.readInt();
                case TAG_LONG -> in.readLong();
                case TAG_DOUBLE -> Double.longBitsToDouble(in.readLong());
                case TAG_BIG_INTEGER -> {
                    byte[] magnitude = new byte[count(in, limit)];
                    in.readFully(magnitude);
                    yield new BigInteger(magnitude);
                }
                case TAG_LONG_ARRAY -> {
                    long[] values = new long[count(in, limit)];
                    for (int index = 0; index < values.length; index++) {
                        values[index] = in.readLong();
                    }
                    yield values;
                }
                case TAG_DOUBLE_ARRAY -> {
                    double[] values = new double[count(in, limit)];
                    for (int index = 0; index < values.length; index++) {
                        values[index] = Double.longBitsToDouble(in.readLong());
                    }
                    yield values;
                }
                case TAG_BOOLEAN_ARRAY -> {
                    boolean[] values = new boolean[count(in, limit)];
                    for (int index = 0; index < values.length; index++) {
                        values[index] = in.readBoolean();
                    }
                    yield values;
                }
                case TAG_STRING_ARRAY -> readTexts(in, limit);
                case TAG_SOURCE -> code.source;
                case TAG_SCOPE_DESCRIPTOR -> {
                    FrameDescriptor.Builder descriptor = FrameDescriptor.newBuilder();
                    descriptor.addSlots(count(in, limit), FrameSlotKind.Object);
                    yield descriptor.build();
                }
                case TAG_LAYOUT -> readLayout(in, limit);
                case TAG_RESERVED_NAMES ->
                        new ProtosBytecodeRootNode.ComposeReservedNames(List.of(readTexts(in, limit)));
                case TAG_INLINE_SCOPE ->
                        new ProtosBytecodeRootNode.InlineScopeFrameInfo(
                                in.readInt(), List.of(readTexts(in, limit)));
                case TAG_CLOSURE_CELL -> closures[in.readInt()];
                case TAG_CALLBACK_CELL -> callbacks[in.readInt()];
                case TAG_TRUFFLE_STRING ->
                        TruffleString.fromJavaStringUncached(
                                readText(in, limit), TruffleString.Encoding.UTF_16);
                case TAG_INTRINSIC_KIND -> CanonicalIntrinsic.Kind.valueOf(readText(in, limit));
                default -> throw new IOException("unknown constant tag " + tag);
            };
        }
    }
}
