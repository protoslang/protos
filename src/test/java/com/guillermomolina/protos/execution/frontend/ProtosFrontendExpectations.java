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
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.guillermomolina.protos.lexer.LexicalError;
import com.guillermomolina.protos.lexer.TokenOccurrence;
import com.guillermomolina.protos.lexer.TriviaOccurrence;
import com.guillermomolina.protos.parser.ParseError;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts;
import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import com.guillermomolina.protos.source.SourceSpan;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What the handwritten Java lexer and parser answered for a fixed set of sources, recorded
 * before they were removed. One line holds the kind of answer, the source and the answer. After
 * an intended change of the grammar or of the tree, edit the affected lines by hand.
 */
final class ProtosFrontendExpectations {
    static final Path FILE = Path.of("src", "test", "resources", "frontend-expectations.tsv");
    static final String LEXICAL = "lexical";
    static final String TOOLING = "tooling";
    static final String FAILURE = "failure";

    private static final Map<String, String> ANSWERS = read();

    private ProtosFrontendExpectations() {}

    static void check(String kind, String source, String answer) {
        String expected = ANSWERS.get(kind + "\t" + escape(source));
        assertNotNull(expected, () -> "no recorded " + kind + " answer for " + escape(source));
        assertEquals(expected, escape(answer), () -> kind + " answer for " + escape(source));
    }

    static String lexical(List<TokenOccurrence> tokens, List<TriviaOccurrence> trivia) {
        return render(tokens, false) + " " + render(trivia, false);
    }

    static String tooling(
            SurfaceSequence program,
            List<TokenOccurrence> tokens,
            List<TriviaOccurrence> trivia,
            ProtosParserSourceFacts facts) {
        // A fact names its nodes by class and position; the tree already shows them whole.
        return render(program, false)
                + " " + lexical(tokens, trivia)
                + " " + render(facts.sequenceSeparators(), true)
                + " " + render(facts.singleParameterClosureForms(), true)
                + " " + render(facts.trailingClosureOrigins(), true)
                + " " + render(facts.contextualElseOrigins(), true)
                + " " + render(facts.contextualUntilOrigins(), true);
    }

    static String failure(RuntimeException failure) {
        return switch (failure) {
            case LexicalError lexical ->
                    "lexical " + lexical.offset().orElse(-1) + " " + lexical.getMessage();
            case ParseError syntax ->
                    "syntax " + render(syntax.span(), false)
                            + (syntax.isUnexpectedEndOfSource() ? " incomplete " : " ")
                            + syntax.getMessage();
            default -> throw failure;
        };
    }

    private static String render(Object value, boolean nodesByPosition) {
        StringBuilder answer = new StringBuilder();
        render(value, nodesByPosition, answer);
        return answer.toString();
    }

    private static void render(Object value, boolean nodesByPosition, StringBuilder answer) {
        switch (value) {
            case null -> answer.append('-');
            case SourceSpan span ->
                    answer.append(span.startOffset()).append("..").append(span.endOffset());
            case Optional<?> optional ->
                    render(optional.orElse(null), nodesByPosition, answer);
            case String text -> answer.append('"').append(text).append('"');
            case List<?> elements -> {
                answer.append('[');
                for (int index = 0; index < elements.size(); index++) {
                    answer.append(index == 0 ? "" : ", ");
                    render(elements.get(index), nodesByPosition, answer);
                }
                answer.append(']');
            }
            case Record node -> {
                boolean surface = node.getClass().getPackage() == SurfaceSequence.class.getPackage();
                answer.append(node.getClass().getSimpleName()).append('(');
                String separator = "";
                for (RecordComponent component : node.getClass().getRecordComponents()) {
                    if (nodesByPosition && surface && component.getType() != SourceSpan.class) {
                        continue;
                    }
                    answer.append(separator);
                    separator = ", ";
                    render(component(node, component), nodesByPosition, answer);
                }
                answer.append(')');
            }
            default -> answer.append(value);
        }
    }

    private static Object component(Record node, RecordComponent component) {
        try {
            return component.getAccessor().invoke(node);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
    }

    /** One line of printable ASCII, so an editor or a checkout changes nothing. */
    private static String escape(String text) {
        StringBuilder line = new StringBuilder();
        for (int index = 0; index < text.length(); index++) {
            char unit = text.charAt(index);
            switch (unit) {
                case '\\' -> line.append("\\\\");
                case '\n' -> line.append("\\n");
                case '\r' -> line.append("\\r");
                case '\t' -> line.append("\\t");
                default -> {
                    if (unit >= ' ' && unit < 0x7F) {
                        line.append(unit);
                    } else {
                        line.append(String.format("\\u%04x", (int) unit));
                    }
                }
            }
        }
        return line.toString();
    }

    private static Map<String, String> read() {
        Map<String, String> answers = new HashMap<>();
        try {
            for (String line : Files.readAllLines(FILE)) {
                int answer = line.lastIndexOf('\t');
                answers.put(line.substring(0, answer), line.substring(answer + 1));
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return answers;
    }
}
