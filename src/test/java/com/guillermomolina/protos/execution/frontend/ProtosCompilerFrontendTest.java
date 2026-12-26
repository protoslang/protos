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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.execution.ProtosGuestToolingProjection.LexicalProjection;
import com.guillermomolina.protos.execution.ProtosGuestToolingProjection.ToolingProjection;
import com.guillermomolina.protos.lexer.LexicalError;
import com.guillermomolina.protos.parser.ParseError;
import java.util.ArrayList;
import java.util.List;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * The Context-owned Protos frontend gives host code the trees, tokens, facts and diagnostics
 * recorded from the Java lexer and parser. Its private Context rejects every recognition of its
 * own, so each passing case also shows that the frontend ran from prepared code alone.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
final class ProtosCompilerFrontendTest {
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

    /** Sources whose complete answer is recorded. */
    static List<String> programs() {
        List<String> programs = new ArrayList<>(List.of(
                "a", "b", "#!", "#!/usr/bin/env protos\nx: 1\n"));
        for (String source : ProtosI189ParserDifferentialTest.VALID) {
            programs.add(WIDE_PREFIX + source);
        }
        return programs;
    }

    /** Sources with a recorded diagnostic. */
    static List<String> failures() {
        List<String> failures = new ArrayList<>(ProtosI189ParserDifferentialTest.INVALID);
        for (String source : LEXICAL_FAILURES) {
            failures.add(source);
            failures.add(WIDE_PREFIX + source);
        }
        return failures;
    }

    @Test
    void programsHaveTheRecordedTreeTokensAndFacts() {
        for (String source : programs()) {
            assertRecorded(source);
        }
    }

    @Test
    void lexicalSourcesHaveTheRecordedPieces() {
        for (String source : ProtosI185LexerDifferentialTest.VALID) {
            LexicalProjection lexical = frontend.recognizeLexical(source);
            ProtosFrontendExpectations.check(
                    ProtosFrontendExpectations.LEXICAL,
                    source,
                    ProtosFrontendExpectations.lexical(lexical.tokens(), lexical.trivia()));
        }
    }

    @Test
    void failuresHaveTheRecordedDiagnostic() {
        for (String source : failures()) {
            RuntimeException failure =
                    assertThrows(RuntimeException.class, () -> frontend.recognize(source), source);
            String diagnostic = ProtosFrontendExpectations.failure(failure);
            ProtosFrontendExpectations.check(
                    ProtosFrontendExpectations.FAILURE, source, diagnostic);
            if (failure instanceof LexicalError) {
                assertEquals(diagnostic, ProtosFrontendExpectations.failure(assertThrows(
                        LexicalError.class, () -> frontend.recognizeLexical(source), source)));
            }
        }
    }

    @Test
    void failuresLeaveTheFrontendUsable() {
        assertThrows(ParseError.class, () -> frontend.recognize("a b"));
        ParseError incomplete = assertThrows(ParseError.class, () -> frontend.recognize("f(1, "));
        assertTrue(incomplete.isUnexpectedEndOfSource());
        LexicalError unpaired =
                assertThrows(LexicalError.class, () -> frontend.recognize("a // \uD800"));
        assertEquals(5, unpaired.offset().orElse(-1));
        assertRecorded("a");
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
                assertEquals(frontend.recognize("a + 1"), second.recognize("a + 1"));
            } finally {
                other.leave();
            }
        }
        assertRecorded("b");
    }

    private void assertRecorded(String source) {
        ToolingProjection tooling = frontend.recognizeTooling(source);
        ProtosFrontendExpectations.check(
                ProtosFrontendExpectations.TOOLING,
                source,
                ProtosFrontendExpectations.tooling(
                        tooling.program(), tooling.tokens(), tooling.trivia(),
                        tooling.sourceFacts()));
        assertEquals(tooling.program(), frontend.recognize(source));
        LexicalProjection lexical = frontend.recognizeLexical(source);
        assertEquals(tooling.tokens(), lexical.tokens());
        assertEquals(tooling.trivia(), lexical.trivia());
    }
}
