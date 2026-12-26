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

import com.guillermomolina.protos.lexer.ProtosLexer.TriviaKind;
import com.guillermomolina.protos.lexer.ProtosLexer.TriviaOccurrence;
import com.guillermomolina.protos.lexer.Token;
import com.guillermomolina.protos.lexer.TokenOccurrence;
import com.guillermomolina.protos.lexer.TokenType;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.ContextualElseOrigin;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.ContextualUntilOrigin;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.ExpressionElement;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.MapEntryElement;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.ObjectItemElement;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.SequenceContext;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.SequenceElement;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.SequenceSeparatorFact;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.SequenceSeparatorKind;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.SingleParameterClosureForm;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.SingleParameterClosureSourceForm;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts.TrailingClosureOrigin;
import com.guillermomolina.protos.parser.ProtosParserSourceFacts;
import com.guillermomolina.protos.parser.ast.SurfaceArgument;
import com.guillermomolina.protos.parser.ast.SurfaceCall;
import com.guillermomolina.protos.parser.ast.SurfaceClosure;
import com.guillermomolina.protos.parser.ast.SurfaceContextualFor;
import com.guillermomolina.protos.parser.ast.SurfaceContextualIf;
import com.guillermomolina.protos.parser.ast.SurfaceContextualUntil;
import com.guillermomolina.protos.parser.ast.SurfaceContextualWhile;
import com.guillermomolina.protos.parser.ast.SurfaceExpression;
import com.guillermomolina.protos.parser.ast.SurfaceMapConstruction;
import com.guillermomolina.protos.parser.ast.SurfaceObjectItem;
import com.guillermomolina.protos.parser.ast.SurfaceSequence;
import com.guillermomolina.protos.runtime.ProtosArrayValue;
import com.guillermomolina.protos.runtime.ProtosObjectValue;
import com.guillermomolina.protos.source.SourceSpan;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Typed projection of the answers the trusted compiler-owned Protos frontend gives to host
 * tooling: the written tree together with its tokens, trivia and written-source facts.
 *
 * <p>Tree records are converted by {@link ProtosGuestSurfaceProjection}; every fact resolves to
 * the Surface instances of that one tree by record identity. The nested result records are inert
 * and hold no guest value.
 */
public final class ProtosGuestToolingProjection extends ProtosGuestSurfaceProjection {
    /**
     * Inert typed projection of one complete private {@code Frontend.parseTooling} result:
     * the recognized source the frontend retained, the written Program, the retained grammar
     * tokens and trivia, and the five source-fact families, every fact referring to the very
     * Surface instances of {@code program}.
     */
    public record ToolingProjection(
            String source,
            SurfaceSequence program,
            List<TokenOccurrence> tokens,
            List<TriviaOccurrence> trivia,
            List<SequenceSeparatorFact> sequenceSeparators,
            List<SingleParameterClosureSourceForm> singleParameterClosureForms,
            List<TrailingClosureOrigin> trailingClosureOrigins,
            List<ContextualElseOrigin> contextualElseOrigins,
            List<ContextualUntilOrigin> contextualUntilOrigins) {
        public ToolingProjection {
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(program, "program");
            tokens = List.copyOf(tokens);
            trivia = List.copyOf(trivia);
            sequenceSeparators = List.copyOf(sequenceSeparators);
            singleParameterClosureForms = List.copyOf(singleParameterClosureForms);
            trailingClosureOrigins = List.copyOf(trailingClosureOrigins);
            contextualElseOrigins = List.copyOf(contextualElseOrigins);
            contextualUntilOrigins = List.copyOf(contextualUntilOrigins);
        }

        /** The five source-fact families of {@link #program()}. */
        public ProtosParserSourceFacts sourceFacts() {
            return ProtosParserSourceFacts.of(
                    sequenceSeparators,
                    singleParameterClosureForms,
                    trailingClosureOrigins,
                    contextualElseOrigins,
                    contextualUntilOrigins);
        }
    }

    /** Inert typed projection of a strict lexical partition: grammar tokens and trivia. */
    public record LexicalProjection(List<TokenOccurrence> tokens, List<TriviaOccurrence> trivia) {
        public LexicalProjection {
            tokens = List.copyOf(tokens);
            trivia = List.copyOf(trivia);
        }
    }

    private ProtosGuestToolingProjection(String source) {
        super(source);
    }

    /**
     * Projects the complete answer {@code { root, source, pieces, facts }} of the private {@code
     * Frontend.parseTooling} for exactly {@code source}. One projection instance projects the
     * Program once and resolves every fact through its identity map. Must run while the compiler
     * Context that owns {@code result} is entered; the answer holds no guest value, and a
     * malformed answer yields no partial result.
     */
    @TruffleBoundary
    static ToolingProjection projectTooling(Object result, String source) {
        ProtosGuestToolingProjection projection = new ProtosGuestToolingProjection(source);
        ProtosObjectValue answer = record(result, "tooling result");
        if (!source.equals(text(answer, "source"))) {
            throw new MalformedRecordException("retained source differs from the recognized source");
        }
        SurfaceSequence program = projection.projectProgram(field(answer, "root"));
        LexicalProjection lexical = projection.projectPieces(field(answer, "pieces"));
        ProtosObjectValue facts = child(answer, "facts");
        return new ToolingProjection(
                source,
                program,
                lexical.tokens(),
                lexical.trivia(),
                projection.sequenceSeparators(facts),
                projection.singleParameterClosureForms(facts),
                projection.trailingClosureOrigins(facts),
                projection.contextualElseOrigins(facts),
                projection.contextualUntilOrigins(facts));
    }

    /**
     * Projects the strict {@code pieces} Array the guest lexer answered for exactly {@code source}.
     * Must run while the compiler Context that owns {@code pieces} is entered.
     */
    @TruffleBoundary
    static LexicalProjection projectLexical(Object pieces, String source) {
        return new ProtosGuestToolingProjection(source).projectPieces(pieces);
    }

    // Retained lexical pieces ----------------------------------------------------------------------

    /**
     * Converts the already recognized pieces: grammar pieces become tokens with their guest
     * lexeme (NUMBER spelling, decoded STRING value, canonical NEWLINE, empty EOF), trivia keep
     * their kind and exact interval only. Source characters are never examined: the pieces must
     * partition the source contiguously and end with the single EOF piece; ERROR and unknown
     * pieces are rejected.
     */
    private LexicalProjection projectPieces(Object piecesValue) {
        if (!(piecesValue instanceof ProtosArrayValue array)) {
            throw new MalformedRecordException("pieces is not an Array");
        }
        int size = array.indexedSize();
        List<TokenOccurrence> tokens = new ArrayList<>(size);
        List<TriviaOccurrence> trivia = new ArrayList<>();
        long expectedStart = 0;
        boolean ended = false;
        for (int i = 0; i < size; i++) {
            ProtosObjectValue piece = record(array.indexedAt(i), "piece");
            if (ended) {
                throw new MalformedRecordException("piece after EOF");
            }
            long start = integer(piece, "start");
            long end = integer(piece, "end");
            if (start != expectedStart) {
                throw new MalformedRecordException("non-contiguous source partition at " + start);
            }
            SourceSpan span = span(start, end);
            String pieceKind = kind(piece);
            TriviaKind triviaKind = switch (pieceKind) {
                case "HORIZONTAL_WHITESPACE" -> TriviaKind.HORIZONTAL_WHITESPACE;
                case "LINE_COMMENT" -> TriviaKind.LINE_COMMENT;
                case "BLOCK_COMMENT" -> TriviaKind.BLOCK_COMMENT;
                case "ERROR" -> throw new MalformedRecordException(
                        "ERROR piece in a strict projection at " + start);
                default -> null;
            };
            if (triviaKind != null) {
                if (start == end || !isNull(field(piece, "lexeme"))) {
                    throw new MalformedRecordException("malformed trivia piece at " + start);
                }
                trivia.add(new TriviaOccurrence(triviaKind, span));
            } else {
                TokenType type = tokenType(pieceKind);
                String lexeme = text(piece, "lexeme");
                if (type == TokenType.EOF) {
                    if (start != scalars || end != scalars || !lexeme.isEmpty()) {
                        throw new MalformedRecordException("malformed EOF piece at " + start);
                    }
                    ended = true;
                } else if (start == end) {
                    throw new MalformedRecordException("empty token piece at " + start);
                } else if (type == TokenType.NEWLINE && !"\n".equals(lexeme)) {
                    throw new MalformedRecordException("non-canonical NEWLINE lexeme at " + start);
                }
                tokens.add(new TokenOccurrence(new Token(type, lexeme), span));
            }
            expectedStart = end;
        }
        if (!ended) {
            throw new MalformedRecordException("missing EOF piece");
        }
        return new LexicalProjection(tokens, trivia);
    }

    /** The guest lexer spells each grammar piece kind exactly as its TokenType constant. */
    private static TokenType tokenType(String pieceKind) {
        try {
            return TokenType.valueOf(pieceKind);
        } catch (IllegalArgumentException unknown) {
            throw new MalformedRecordException("unknown piece kind " + pieceKind);
        }
    }

    // Source facts -------------------------------------------------------------------------------

    /**
     * The Surface value already projected for {@code reference}, resolved by identity only. A
     * record outside the projected tree, the Program record itself or a value of another type is
     * rejected.
     */
    private <T> T projected(ProtosObjectValue reference, Class<T> type) {
        if (reference == programRecord || !values.containsKey(reference)) {
            throw new MalformedRecordException("fact refers to a record outside the projected tree");
        }
        return value(reference, type);
    }

    /** Requires {@code body} to be the written BracedBody projected as exactly {@code closure}. */
    private void requireAttached(ProtosObjectValue body, SurfaceClosure closure) {
        if (closure == null || attached.get(requireKind(body, "BracedBody")) != closure) {
            throw new MalformedRecordException("fact body is not the owner's attached Closure");
        }
    }

    private List<SequenceSeparatorFact> sequenceSeparators(ProtosObjectValue facts) {
        List<SequenceSeparatorFact> out = new ArrayList<>();
        for (ProtosObjectValue fact : children(facts, "sequenceSeparators")) {
            SequenceContext context = switch (text(fact, "context")) {
                case "PROGRAM" -> SequenceContext.PROGRAM;
                case "CLOSURE_BODY" -> SequenceContext.CLOSURE_BODY;
                case "OBJECT_BODY" -> SequenceContext.OBJECT_BODY;
                case "MAP_CONSTRUCTION" -> SequenceContext.MAP_CONSTRUCTION;
                default -> throw new MalformedRecordException("unsupported sequence context");
            };
            SequenceSeparatorKind kind = switch (text(fact, "kind")) {
                case "SEMICOLON" -> SequenceSeparatorKind.SEMICOLON;
                case "LOGICAL_NEWLINE" -> SequenceSeparatorKind.LOGICAL_NEWLINE;
                default -> throw new MalformedRecordException("unsupported separator kind");
            };
            out.add(new SequenceSeparatorFact(
                    context,
                    element(context, child(fact, "preceding")),
                    kind,
                    spanField(fact, "separatorSpan"),
                    element(context, child(fact, "following"))));
        }
        return out;
    }

    private SequenceElement element(SequenceContext context, ProtosObjectValue reference) {
        return switch (context) {
            case PROGRAM, CLOSURE_BODY -> new ExpressionElement(projected(reference, SurfaceExpression.class));
            case OBJECT_BODY -> new ObjectItemElement(projected(reference, SurfaceObjectItem.class));
            case MAP_CONSTRUCTION -> new MapEntryElement(
                    projected(reference, SurfaceMapConstruction.Entry.class));
        };
    }

    private List<SingleParameterClosureSourceForm> singleParameterClosureForms(ProtosObjectValue facts) {
        List<SingleParameterClosureSourceForm> out = new ArrayList<>();
        for (ProtosObjectValue fact : children(facts, "singleParameterClosureForms")) {
            SurfaceClosure closure = projected(child(fact, "closure"), SurfaceClosure.class);
            if (closure.parameters().size() != 1) {
                throw new MalformedRecordException("single-parameter form of another Closure");
            }
            SingleParameterClosureForm form = switch (text(fact, "form")) {
                case "BARE" -> SingleParameterClosureForm.BARE;
                case "PARENTHESIZED" -> SingleParameterClosureForm.PARENTHESIZED;
                default -> throw new MalformedRecordException("unsupported parameter form");
            };
            out.add(new SingleParameterClosureSourceForm(closure, form));
        }
        return out;
    }

    private List<TrailingClosureOrigin> trailingClosureOrigins(ProtosObjectValue facts) {
        List<TrailingClosureOrigin> out = new ArrayList<>();
        for (ProtosObjectValue fact : children(facts, "trailingClosureOrigins")) {
            SurfaceExpression owner = projected(child(fact, "owner"), SurfaceExpression.class);
            SurfaceClosure closure = switch (owner) {
                case SurfaceCall call -> finalPositionalClosure(call);
                case SurfaceContextualWhile loop -> loop.body();
                case SurfaceContextualIf branch -> branch.trueBranch();
                case SurfaceContextualFor loop -> loop.body();
                default -> throw new MalformedRecordException(
                        "unsupported trailing body owner " + owner.getClass().getSimpleName());
            };
            requireAttached(child(fact, "body"), closure);
            out.add(new TrailingClosureOrigin(owner, closure));
        }
        return out;
    }

    /** The Closure of the final positional argument of {@code call}, or {@code null}. */
    private static SurfaceClosure finalPositionalClosure(SurfaceCall call) {
        List<SurfaceArgument> arguments = call.arguments();
        if (arguments.isEmpty()) {
            return null;
        }
        SurfaceArgument last = arguments.get(arguments.size() - 1);
        return !last.spread() && last.name().isEmpty() && last.expression() instanceof SurfaceClosure closure
                ? closure
                : null;
    }

    private List<ContextualElseOrigin> contextualElseOrigins(ProtosObjectValue facts) {
        List<ContextualElseOrigin> out = new ArrayList<>();
        for (ProtosObjectValue fact : children(facts, "contextualElseOrigins")) {
            SurfaceContextualIf owner = projected(child(fact, "owner"), SurfaceContextualIf.class);
            requireAttached(child(fact, "falseBody"), owner.falseBranch());
            out.add(new ContextualElseOrigin(owner, spanField(fact, "elseSpan"), owner.falseBranch()));
        }
        return out;
    }

    private List<ContextualUntilOrigin> contextualUntilOrigins(ProtosObjectValue facts) {
        List<ContextualUntilOrigin> out = new ArrayList<>();
        for (ProtosObjectValue fact : children(facts, "contextualUntilOrigins")) {
            SurfaceContextualUntil owner = projected(child(fact, "owner"), SurfaceContextualUntil.class);
            requireAttached(child(fact, "body"), owner.body());
            out.add(new ContextualUntilOrigin(
                    owner, owner.body(), spanField(fact, "untilSpan"), spanField(fact, "suffixSpan")));
        }
        return out;
    }
}
