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

import com.guillermomolina.protos.execution.ProtosGuestToolingProjection.LexicalProjection;
import com.guillermomolina.protos.execution.ProtosGuestToolingProjection.ToolingProjection;
import com.guillermomolina.protos.lexer.LexicalError;
import com.guillermomolina.protos.parser.ParseError;
import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import com.guillermomolina.protos.runtime.ProtosActivation;
import com.guillermomolina.protos.runtime.ProtosClosureValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.runtime.ProtosSignalException;
import com.guillermomolina.protos.runtime.ProtosStringValue;
import com.guillermomolina.protos.runtime.modules.ProtosModuleKey;
import com.guillermomolina.protos.source.SourceSpan;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.TruffleContext;
import com.oracle.truffle.api.TruffleSafepoint;
import com.oracle.truffle.api.source.Source;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The Protos lexer and parser owned by one requesting language Context.
 *
 * <p>The first recognition creates one private inner Context of the same language, without I/O,
 * thread, process or native permission and with null streams. It hosts no Process: the ordinary
 * Core is bootstrapped in it and the private {@code Frontend} source of the Standard Library is
 * loaded through the ordinary module runtime. Sources are recognized while it is entered and
 * projected to inert host data; no guest value leaves it.
 *
 * <p>The private Context recognizes nothing itself. In the application everything it runs has
 * prepared code, and a source or slow path that would need recognition fails instead of recursing
 * into this parser.
 *
 * <p>One interruptible lock serializes the use of one owner; independent owners share nothing. A
 * failed initialization publishes nothing. Truffle closes the private Context with its parent.
 */
final class ProtosCompilerFrontend {
    /** A structural or lexical resource bound of the Protos frontend was exceeded. */
    static final class ResourceLimitException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        ResourceLimitException(String limit, long maximum) {
            super("Protos frontend resource limit exceeded: " + limit + " " + maximum);
        }
    }

    private static final ProtosModuleKey FRONTEND =
            ProtosModuleKey.source("std:source/internal/Frontend.protos");
    private static final ProtosModuleKey PARSER_ERRORS =
            ProtosModuleKey.source("std:source/internal/ParserErrors.protos");
    private static final ProtosModuleKey LEXER_ERRORS =
            ProtosModuleKey.source("std:source/internal/Errors.protos");

    /** The ready private Context, published and released as one value. */
    private record Compiler(
            TruffleContext context,
            ProtosActivation activation,
            ProtosClosureValue parseSource,
            ProtosClosureValue parseTooling,
            ProtosClosureValue lexSource,
            ProtosClosureValue sameObjectSource,
            Object parseError,
            Object parserLimitError,
            Object lexicalError,
            Object lexerLimitError) {}

    private final ProtosLanguageContext owner;
    private final ProtosSourceFileLoader.Reader library;
    private final Function<Source, SurfaceSequence> recognizer;
    private final ReentrantLock lock = new ReentrantLock();
    private volatile Compiler compiler;

    /** The frontend distributed in the application. */
    ProtosCompilerFrontend(ProtosLanguageContext owner) {
        this(owner,
                path -> ProtosCoreResource.readPackagedSource(path.toString().replace('\\', '/')),
                ProtosCompilerFrontend::rejectUnprepared);
    }

    /**
     * The frontend of another library. {@code library} reads its sources by their packaged name,
     * and {@code recognizer} supplies the tree of those without prepared code.
     */
    ProtosCompilerFrontend(
            ProtosLanguageContext owner,
            ProtosSourceFileLoader.Reader library,
            Function<Source, SurfaceSequence> recognizer) {
        this.owner = Objects.requireNonNull(owner, "owner");
        this.library = Objects.requireNonNull(library, "library");
        this.recognizer = Objects.requireNonNull(recognizer, "recognizer");
    }

    /** The strictly recognized written tree of {@code characters}. */
    @TruffleBoundary
    SurfaceSequence recognize(CharSequence characters) {
        String source = admit(characters);
        long scalars = scalars(source);
        return entered(() -> ProtosGuestSurfaceProjection.project(
                record(invoke(compiler.parseSource(), source,
                                text(source), Boolean.FALSE, scalars, scalars + 1,
                                treeBound(scalars), treeBound(scalars), Boolean.TRUE))
                        .readLocalSlot("root").orElse(null),
                source));
    }

    /** The strictly recognized tree of {@code characters} with its pieces and source facts. */
    @TruffleBoundary
    ToolingProjection recognizeTooling(CharSequence characters) {
        String source = admit(characters);
        long scalars = scalars(source);
        return entered(() -> ProtosGuestToolingProjection.projectTooling(
                invoke(compiler.parseTooling(), source,
                        text(source), scalars, scalars + 1, treeBound(scalars), treeBound(scalars)),
                source));
    }

    /** The strict lexical partition of {@code characters}: grammar tokens and trivia. */
    @TruffleBoundary
    LexicalProjection recognizeLexical(CharSequence characters) {
        String source = admit(characters);
        long scalars = scalars(source);
        return entered(() -> ProtosGuestToolingProjection.projectLexical(
                record(invoke(compiler.lexSource(), source,
                                text(source), Boolean.FALSE, scalars, scalars + 1, Boolean.TRUE))
                        .readLocalSlot("pieces").orElse(null),
                source));
    }

    /**
     * Whether {@code characters}, the {@code Object.protos} of an application Core, has the
     * written tree of the standard one. Comments and layout may differ. Asking also publishes the
     * standard Object, because the private Context has bootstrapped the distributed Core.
     */
    @TruffleBoundary
    boolean isStandardObjectSource(CharSequence characters) throws IOException {
        String selected = admit(characters);
        String standard = library.read(
                Path.of(ProtosCoreResource.packagedSourceName("core/Object.protos")));
        return entered(() -> Boolean.TRUE.equals(
                invoke(compiler.sameObjectSource(), selected, text(standard), text(selected))));
    }

    /** Releases the private Context, which Truffle closes with the requesting one. */
    void dispose() {
        compiler = null;
    }

    private static ProtosStringValue text(String source) {
        return new ProtosStringValue(source);
    }

    private static long scalars(String source) {
        return source.codePointCount(0, source.length());
    }

    /*
     * The source itself bounds its tree, not the public tooling defaults: every record needs a
     * token or a single wrapped child.
     */
    private static long treeBound(long scalars) {
        return 4 * scalars + 8;
    }

    /** Runs {@code action} in the ready private Context, one use of this owner at a time. */
    private <T> T entered(Supplier<T> action) {
        TruffleSafepoint.setBlockedThreadInterruptible(
                null, ReentrantLock::lockInterruptibly, lock);
        try {
            if (compiler == null) {
                compiler = initialize();
            }
            return callEntered(compiler.context(), action);
        } finally {
            lock.unlock();
        }
    }

    private static <T> T callEntered(TruffleContext context, Supplier<T> action) {
        Object previous = context.enter(null);
        try {
            return action.get();
        } finally {
            context.leave(null, previous);
        }
    }

    private Compiler initialize() {
        TruffleContext context = owner.env()
                .newInnerContextBuilder(ProtosLanguage.ID)
                .initializeCreatorContext(true)
                .inheritAllAccess(false)
                .allowIO(false)
                .allowCreateThread(false)
                .allowCreateProcess(false)
                .allowNativeAccess(false)
                .in(InputStream.nullInputStream())
                .out(OutputStream.nullOutputStream())
                .err(OutputStream.nullOutputStream())
                .build();
        try {
            return callEntered(context, () -> load(context));
        } catch (RuntimeException | Error failed) {
            // A cancelled Context completes its own closure.
            if (!context.isCancelling() && !context.isClosed()) {
                context.close();
            }
            throw failed;
        }
    }

    private Compiler load(TruffleContext context) {
        ProtosLanguageContext.current().installSourceRecognizer(recognizer, true);
        ProtosActivation activation;
        try {
            // Never the selected Core.
            activation = new ProtosCoreBootstrap(new ProtosSourceFileLoader(library))
                    .bootstrap(Path.of(ProtosCoreResource.packagedSourceName("core")),
                            ProtosStandardLibraryModuleResolver.packaged(library))
                    .newModuleActivation();
        } catch (IOException unavailable) {
            throw new UncheckedIOException("Protos frontend resources unavailable", unavailable);
        }
        ProtosObjectValue frontend = module(FRONTEND, activation);
        ProtosObjectValue parserErrors = module(PARSER_ERRORS, activation);
        ProtosObjectValue lexerErrors = module(LEXER_ERRORS, activation);
        return new Compiler(
                context,
                activation,
                operation(frontend, "parseSource"),
                operation(frontend, "parseTooling"),
                operation(frontend, "lexSource"),
                operation(frontend, "sameObjectSource"),
                slot(parserErrors, "ParseError"),
                slot(parserErrors, "ParserLimitError"),
                slot(lexerErrors, "LexicalError"),
                slot(lexerErrors, "LexerLimitError"));
    }

    private static SurfaceSequence rejectUnprepared(Source source) {
        throw new IllegalStateException(
                "the Protos frontend has no prepared code for " + source.getName());
    }

    private static ProtosObjectValue module(ProtosModuleKey key, ProtosActivation activation) {
        return ProtosModuleRuntime.loadCanonicalModuleThroughPreludeForRuntime(key, activation);
    }

    private static Object slot(ProtosObjectValue object, String name) {
        return object.readLocalSlot(name)
                .orElseThrow(() -> new IllegalStateException("Protos frontend has no " + name));
    }

    private static ProtosClosureValue operation(ProtosObjectValue module, String name) {
        if (slot(module, name) instanceof ProtosClosureValue closure) {
            return closure;
        }
        throw new IllegalStateException("Protos frontend operation is not a Closure: " + name);
    }

    private static ProtosObjectValue record(Object answer) {
        if (answer instanceof ProtosObjectValue result) {
            return result;
        }
        throw new IllegalStateException("Protos frontend answered no result record");
    }

    private Object invoke(ProtosClosureValue operation, String source, Object... arguments) {
        try {
            return ProtosClosureInvoker.invoke(
                    operation, List.of(arguments), compiler.activation());
        } catch (ProtosSignalException signal) {
            throw diagnostic(signal, source);
        }
    }

    /**
     * The inert host diagnostic of a lexical, syntax or resource-limit failure, built while the
     * private Context is entered. Any other guest failure is internal, not a source diagnostic.
     */
    private RuntimeException diagnostic(ProtosSignalException signal, String source) {
        ProtosObjectValue error = signal.error();
        Object family = error.parent().orElse(null);
        if (family == compiler.lexicalError()) {
            int offset = ProtosGuestSurfaceProjection.utf16Offsets(source)[
                    Math.toIntExact(integer(error, "hostOffset"))];
            return new LexicalError(
                    string(error, "hostMessage") + " at UTF-16 source offset " + offset, offset);
        }
        if (family == compiler.parseError()) {
            int[] offsets = ProtosGuestSurfaceProjection.utf16Offsets(source);
            SourceSpan span = new SourceSpan(
                    offsets[Math.toIntExact(integer(error, "start"))],
                    offsets[Math.toIntExact(integer(error, "end"))]);
            String message = string(error, "hostMessage");
            return "UNEXPECTED_EOF".equals(string(error, "code"))
                    ? ParseError.unexpectedEndOfSource(message, span)
                    : new ParseError(message, span);
        }
        if (family == compiler.parserLimitError() || family == compiler.lexerLimitError()) {
            return new ResourceLimitException(string(error, "limit"), integer(error, "maximum"));
        }
        return new IllegalStateException("Protos frontend failed: " + signal.getMessage());
    }

    private static String string(ProtosObjectValue error, String name) {
        if (slot(error, name) instanceof ProtosStringValue value) {
            return value.value();
        }
        throw new IllegalStateException("Protos frontend diagnostic has no String " + name);
    }

    private static long integer(ProtosObjectValue error, String name) {
        if (slot(error, name) instanceof Long value) {
            return value;
        }
        throw new IllegalStateException("Protos frontend diagnostic has no Integer " + name);
    }

    /**
     * The characters as a String a guest String can hold. Malformed UTF-16 is rejected here at
     * its first unpaired surrogate; it is never replaced.
     */
    private static String admit(CharSequence characters) {
        String source = characters.toString();
        int index = 0;
        while (index < source.length()) {
            int scalar = source.codePointAt(index);
            if (scalar >= Character.MIN_SURROGATE && scalar <= Character.MAX_SURROGATE) {
                throw new LexicalError(
                        "Source contains an unpaired UTF-16 surrogate at UTF-16 source offset "
                                + index,
                        index);
            }
            index += Character.charCount(scalar);
        }
        return source;
    }
}
