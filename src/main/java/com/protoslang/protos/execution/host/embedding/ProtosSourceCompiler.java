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

import com.protoslang.protos.parser.ast.SurfaceSequence;
import com.protoslang.protos.runtime.ProtosObjectValue;
import com.protoslang.protos.semantic.Canonicalizer;
import com.protoslang.protos.semantic.ast.CanonicalSequence;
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
     * build already lowered uses that prepared code instead of being lowered again, and so does
     * an application source that an earlier launch left in the cache of its Context.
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
        ProtosPreparedCodeCache cache =
                ProtosLanguageContext.current().preparedCodeCacheOrNull(source);
        if (cache != null) {
            return compileCached(source, language, cache);
        }
        SurfaceSequence surface = recognize(source);
        return compileSurface(source, language, surface);
    }

    /** Runs the cached code of {@code source}, or lowers it and leaves its code in {@code cache}. */
    private RootCallTarget compileCached(
            Source source, ProtosLanguage language, ProtosPreparedCodeCache cache) {
        ProtosPreparedCode.Group cached = cache.read(source, language);
        if (cached != null) {
            return cached.entryRoot().getCallTarget();
        }
        ProtosBytecodeRootNode entry = lower(source, language, recognize(source), true);
        cache.write(entry, source);
        return entry.getCallTarget();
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

    /**
     * Lowers the recognized tree {@code surface} of {@code source} for the given publication
     * phase, without creating its target.
     */
    @TruffleBoundary
    ProtosBytecodeRootNode lower(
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

    /**
     * The written tree of {@code source}, by the Protos frontend of the entered Context or by the
     * recognizer installed on it.
     */
    @TruffleBoundary
    static SurfaceSequence recognize(Source source) {
        ProtosLanguageContext context = ProtosLanguageContext.current();
        Function<Source, SurfaceSequence> recognizer = context.sourceRecognizerOrNullForRuntime();
        return recognizer == null
                ? context.compilerFrontendForRuntime().recognize(source.getCharacters())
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
