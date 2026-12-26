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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.execution.ProtosGuestToolingProjection.LexicalProjection;
import com.guillermomolina.protos.execution.ProtosGuestToolingProjection.ToolingProjection;
import com.guillermomolina.protos.lexer.ProtosLexer;
import com.guillermomolina.protos.lexer.ProtosLexer.LexicalError;
import com.guillermomolina.protos.lexer.ProtosLexer.TriviaOccurrence;
import com.guillermomolina.protos.lexer.TokenOccurrence;
import com.guillermomolina.protos.parser.ParseError;
import com.guillermomolina.protos.parser.ProtosParser;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts;
import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import java.nio.charset.CharacterCodingException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * The Context-owned Protos frontend gives host code the trees, tokens, facts and diagnostics of
 * the Java lexer and parser. Its private Context rejects every recognition of its own, so each
 * passing case also shows that the frontend ran from prepared code alone.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
final class ProtosCompilerFrontendTest {
    private static final Path LIBRARY = Path.of("protos", "lib");

    /** A supplementary scalar, so scalar and UTF-16 positions differ after it. */
    private static final String WIDE_PREFIX = "w: '\uD83D\uDE00'\n";

    private static final List<String> LEXICAL_FAILURES = List.of(
            "12__34", "12_", "1.2__3", "1e2__3", "0x1_G", "0xG", "0x1G", "0b102", "0x1.2",
            "2e+", "2e_3", "12name", "'a\\qb'", "\"\"\"\n    a\\q\n    \"\"\"", "'abc\\",
            "'\\u{12G}'", "'\\u{110000}'", "'\\u{D800}'", "'\\u0041'", "'\\u{0000041}'",
            "'a\nb'", "'abc", "\"\"\"abc", "a ~~> b", "/* open", "a\u00A0b", "a\u2028b",
            "cafe\u0301", "\uD83D\uDE00", "\"\"\"\n x\n  \"\"\"");

    private Context context;
    private ProtosCompilerFrontend frontend;

    @BeforeAll
    void open() {
        context = Context.newBuilder(ProtosLanguage.ID).build();
        context.initialize(ProtosLanguage.ID);
        context.enter();
        frontend = ProtosLanguageContext.current().compilerFrontendForRuntime();
    }

    @AfterAll
    void close() {
        context.leave();
        context.close();
    }

    @Test
    void validProgramsMatchTheJavaFrontend() {
        for (String source : ProtosI189ParserDifferentialTest.VALID) {
            assertMatches(source, source);
            assertMatches(WIDE_PREFIX + source, source);
        }
    }

    @Test
    void frontendSourcesMatchTheJavaFrontend() throws Exception {
        for (String name : List.of("core/Object.protos", "source/internal/ParserEngine.protos",
                "source/internal/Scanner.protos", "source/internal/Frontend.protos")) {
            assertMatches(Files.readString(LIBRARY.resolve(name)), name);
        }
    }

    @Test
    void anInterpreterLineIsTrivia() {
        assertMatches("#!/usr/bin/env protos\nx: 1\n", "interpreter line");
        assertMatches("#!", "interpreter line at the end");
    }

    @Test
    void lexicalFailuresMatchTheJavaFrontend() {
        for (String body : LEXICAL_FAILURES) {
            for (String source : List.of(body, WIDE_PREFIX + body)) {
                LexicalError expected = assertThrows(
                        LexicalError.class, () -> new ProtosParser(source).parseProgram(), source);
                for (LexicalError actual : List.of(
                        assertThrows(LexicalError.class, () -> frontend.recognize(source), source),
                        assertThrows(LexicalError.class,
                                () -> frontend.recognizeLexical(source), source))) {
                    assertEquals(expected.getMessage(), actual.getMessage(), source);
                    assertEquals(expected.offset(), actual.offset(), source);
                }
            }
        }
    }

    /** Programs whose failure the Protos parser describes differently, with its description. */
    private static final Map<String, String> OWN_DESCRIPTIONS = Map.of(
            "(a, a) => a", "4 5 false Expected a unique parameter name but found IDENTIFIER",
            "[a,]", "3 4 false Expected a primary expression but found RBRACKET",
            "%a", "1 2 false Expected '{' but found IDENTIFIER",
            "match(s) { b }", "13 14 false Expected ':' but found RBRACE");

    @Test
    void syntaxFailuresMatchTheJavaFrontend() {
        for (String source : ProtosI189ParserDifferentialTest.INVALID) {
            String java = described(assertThrows(
                    ParseError.class, () -> new ProtosParser(source).parseProgram(), source));
            String protos = described(
                    assertThrows(ParseError.class, () -> frontend.recognize(source), source));
            assertEquals(OWN_DESCRIPTIONS.getOrDefault(source, java), protos, source);
        }
    }

    private static String described(ParseError failure) {
        return failure.span().startOffset() + " " + failure.span().endOffset() + " "
                + failure.isUnexpectedEndOfSource() + " " + failure.getMessage();
    }

    @Test
    void failuresLeaveTheFrontendUsable() {
        assertThrows(ParseError.class, () -> frontend.recognize("a b"));
        ParseError incomplete = assertThrows(ParseError.class, () -> frontend.recognize("f(1, "));
        assertTrue(incomplete.isUnexpectedEndOfSource());
        LexicalError unpaired =
                assertThrows(LexicalError.class, () -> frontend.recognize("a // \uD800"));
        assertEquals(5, unpaired.offset().orElse(-1));
        assertMatches("a", "after failures");
    }

    @Test
    void eachContextOwnsItsFrontendAndNoProcess() {
        ProtosLanguageContext owner = ProtosLanguageContext.current();
        assertSame(frontend, owner.compilerFrontendForRuntime());
        frontend.recognize("a");
        assertSame(owner, ProtosLanguageContext.current());
        assertNull(owner.embeddedProcessOrNull());
        try (Context other = Context.newBuilder(ProtosLanguage.ID).build()) {
            other.initialize(ProtosLanguage.ID);
            other.enter();
            try {
                ProtosCompilerFrontend second =
                        ProtosLanguageContext.current().compilerFrontendForRuntime();
                assertTrue(second != frontend);
                assertEquals(new ProtosParser("a + 1").parseProgram(), second.recognize("a + 1"));
            } finally {
                other.leave();
            }
        }
        assertMatches("b", "after another Context closed");
    }

    /** Every library, tool, test and example source of the repository; run on request only. */
    @Test
    @EnabledIfSystemProperty(
            named = ProtosI189ParserDifferentialTest.EXHAUSTIVE, matches = "true")
    void repositorySourcesMatchTheJavaFrontend() throws Exception {
        int accepted = 0;
        int rejected = 0;
        List<String> failures = new ArrayList<>();
        for (Path root : ProtosI189ParserDifferentialTest.CORPUS_ROOTS) {
            for (Path file : ProtosI185LexerDifferentialTest.files(root, ".protos")) {
                String source;
                try {
                    source = Files.readString(file);
                } catch (CharacterCodingException notText) {
                    continue;
                }
                Class<?> failure = javaFailure(source);
                try {
                    if (failure == null) {
                        assertMatches(source, file.toString());
                        accepted++;
                    } else {
                        assertInstanceOf(failure,
                                assertThrows(RuntimeException.class,
                                        () -> frontend.recognize(source)));
                        rejected++;
                    }
                } catch (AssertionError | RuntimeException different) {
                    String message = String.valueOf(different);
                    failures.add(file + ": "
                            + message.substring(0, Math.min(300, message.length())));
                }
            }
        }
        System.out.println("FRONTEND_CORPUS accepted=" + accepted + " rejected=" + rejected
                + " failures=" + failures.size());
        assertTrue(accepted > 0 && failures.isEmpty(), String.join("\n", failures));
    }

    private static Class<?> javaFailure(String source) {
        try {
            new ProtosParser(source).parseProgram();
            return null;
        } catch (LexicalError | ParseError failure) {
            return failure.getClass();
        }
    }

    /** The same tree, tokens, trivia and written-source facts, in the same order. */
    private void assertMatches(String source, String label) {
        List<TriviaOccurrence> trivia = new ArrayList<>();
        List<TokenOccurrence> tokens =
                new ProtosLexer(source).tokenizeOccurrencesWithTrivia(trivia::add);
        ProtosParserSourceFacts.Builder builder = new ProtosParserSourceFacts.Builder();
        SurfaceSequence program = ProtosParser.forTooling(tokens, builder).parseProgram();
        ProtosParserSourceFacts facts = builder.build();

        // Not assertEquals: a rendered tree of a large source is no useful message.
        assertTrue(program.equals(frontend.recognize(source)), () -> "tree of " + label);
        LexicalProjection lexical = frontend.recognizeLexical(source);
        assertEquals(tokens, lexical.tokens(), label);
        assertEquals(trivia, lexical.trivia(), label);
        ToolingProjection tooling = frontend.recognizeTooling(source);
        assertTrue(program.equals(tooling.program()), () -> "tooling tree of " + label);
        assertEquals(tokens, tooling.tokens(), label);
        assertEquals(trivia, tooling.trivia(), label);
        ProtosParserSourceFacts actual = tooling.sourceFacts();
        assertTrue(facts.sequenceSeparators().equals(actual.sequenceSeparators()),
                () -> "separators of " + label);
        assertTrue(facts.singleParameterClosureForms().equals(actual.singleParameterClosureForms()),
                () -> "parameter forms of " + label);
        assertTrue(facts.trailingClosureOrigins().equals(actual.trailingClosureOrigins()),
                () -> "trailing bodies of " + label);
        assertTrue(facts.contextualElseOrigins().equals(actual.contextualElseOrigins()),
                () -> "else suffixes of " + label);
        assertTrue(facts.contextualUntilOrigins().equals(actual.contextualUntilOrigins()),
                () -> "until suffixes of " + label);
    }
}
