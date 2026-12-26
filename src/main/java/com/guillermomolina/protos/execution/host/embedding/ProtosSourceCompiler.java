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

import com.guillermomolina.protos.parser.ProtosParser;
import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.semantic.Canonicalizer;
import com.guillermomolina.protos.semantic.ast.CanonicalSequence;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.source.Source;
import java.util.Objects;
import java.util.function.Function;

public final class ProtosSourceCompiler {
    private final Canonicalizer canonicalizer;

    public ProtosSourceCompiler() {
        this.canonicalizer = new Canonicalizer();
    }

    /**
     * Compiles {@code source} through the single proof-optimized Bytecode DSL lowering
     * (PLAT067-B). The result does not depend on whether the host enables a debugger: source,
     * tag and instrumentation information is materialized on demand by Truffle. A source the
     * build already lowered uses that prepared code instead of being lowered again.
     */
    @TruffleBoundary
    RootCallTarget compileBytecode(Source source, ProtosLanguage language) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(language, "language");
        ProtosPreparedCode prepared =
                ProtosPreparedCodeLibrary.find(source, ProtosObjectValue.rootObject().isFrozen());
        if (prepared != null) {
            return language.preparedGroup(prepared).entryRoot().getCallTarget();
        }
        SurfaceSequence surface = recognize(source);
        return compileSurface(source, language, surface);
    }

    /**
     * The single compile-from-Surface tail: canonicalization, binding analysis and Bytecode DSL
     * lowering of an already recognized written tree of {@code source}.
     *
     * <p>Every recognizer reaches this same tail; none of them is a second canonicalizer or
     * lowering.
     */
    @TruffleBoundary
    RootCallTarget compileSurface(Source source, ProtosLanguage language, SurfaceSequence surface) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(language, "language");
        Objects.requireNonNull(surface, "surface");
        return lower(source, language, surface, ProtosObjectValue.rootObject().isFrozen())
                .getCallTarget();
    }

    /** Lowers {@code source} for the given publication phase, without creating its target. */
    @TruffleBoundary
    ProtosBytecodeRootNode lowerModule(
            Source source, ProtosLanguage language, boolean standardObjectPublished) {
        return lower(
                source,
                language,
                recognize(source),
                standardObjectPublished);
    }

    private ProtosBytecodeRootNode lower(
            Source source,
            ProtosLanguage language,
            SurfaceSequence surface,
            boolean standardObjectPublished) {
        CanonicalSequence canonical =
                (CanonicalSequence) canonicalizer.canonicalize(surface);
        // I106: the whole-tree lexical analysis is built once, before lowering.
        CanonicalBindingAnalysis bindingAnalysis =
                CanonicalBindingAnalyzer.analyzeModule(canonical);
        return new CanonicalToBytecodeLowerer(
                        language, source, bindingAnalysis, standardObjectPublished)
                .lowerRoot(canonical);
    }

    /** The written tree of {@code source}, by the recognizer of the entered Context. */
    private static SurfaceSequence recognize(Source source) {
        Function<Source, SurfaceSequence> recognizer =
                ProtosLanguageContext.current().sourceRecognizerOrNullForRuntime();
        return recognizer == null
                ? new ProtosParser(source.getCharacters().toString()).parseProgram()
                : Objects.requireNonNull(recognizer.apply(source), "recognized Surface");
    }

    /**
     * Compiles {@code source} for the entered language Context {@code context}. An application
     * Context with its own recognizer always recognizes the source; every other Context,
     * including the private compiler Context, runs prepared code when the build wrote it.
     */
    @TruffleBoundary
    RootCallTarget compileFor(ProtosLanguageContext context, Source source) {
        Objects.requireNonNull(context, "context");
        if (context.sourceRecognizerOrNullForRuntime() == null
                || context.isCompilerContextForRuntime()) {
            return compileBytecode(source, context.languageForRuntime());
        }
        return compileSurface(source, context.languageForRuntime(), recognize(source));
    }
}
