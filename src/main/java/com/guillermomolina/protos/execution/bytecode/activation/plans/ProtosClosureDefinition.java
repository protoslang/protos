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

import com.guillermomolina.protos.semantic.ast.CanonicalClosure;
import com.guillermomolina.protos.semantic.ast.CanonicalParameter;
import com.guillermomolina.protos.source.SourceSpan;
import java.util.List;
import java.util.Objects;

/**
 * Fixed facts of one source Closure definition that execution needs: its source span and its
 * declared parameters. Execution reads only these facts; the canonical syntax is kept for lowering
 * the definition again for another language instance, and a definition of prepared code has none.
 *
 * <p>Identity is the instance identity. Two definitions with equal parameters and spans stay
 * distinct, and every Closure created from one plan shares the instance of that plan's template.
 */
public final class ProtosClosureDefinition {
    /**
     * One declared parameter. {@code hasDefault} only tells whether a default exists; the Closure's
     * own code evaluates it.
     */
    public record Parameter(String name, boolean rest, boolean hasDefault) {
        public Parameter {
            Objects.requireNonNull(name, "name");
        }

        static List<Parameter> listOf(List<CanonicalParameter> declared) {
            return declared.stream()
                    .map(parameter -> new Parameter(
                            parameter.name(),
                            parameter.rest(),
                            parameter.defaultValue().isPresent()))
                    .toList();
        }
    }

    private final CanonicalClosure syntax;
    private final SourceSpan span;
    private final List<Parameter> parameters;

    private ProtosClosureDefinition(
            CanonicalClosure syntax, SourceSpan span, List<Parameter> parameters) {
        this.syntax = syntax;
        this.span = Objects.requireNonNull(span, "span");
        this.parameters = List.copyOf(parameters);
    }

    public static ProtosClosureDefinition of(CanonicalClosure syntax) {
        Objects.requireNonNull(syntax, "syntax");
        return new ProtosClosureDefinition(
                syntax, syntax.span(), Parameter.listOf(syntax.parameters()));
    }

    /** The definition of a Closure read from prepared code. */
    static ProtosClosureDefinition prepared(SourceSpan span, List<Parameter> parameters) {
        return new ProtosClosureDefinition(null, span, parameters);
    }

    /** The canonical definition these facts describe, or null for prepared code. */
    public CanonicalClosure syntax() {
        return syntax;
    }

    public SourceSpan span() {
        return span;
    }

    /** The declared parameters in declaration order; immutable. */
    public List<Parameter> parameters() {
        return parameters;
    }
}
