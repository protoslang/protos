# Standard Library Portable Regular Expressions

Language version: 0.1
Status: Draft
Last updated: 2027-01-02

This document is the normative owner of `std:regex/regex`, an ordinary
Actor-local Standard Library MODULE. `MODULES.md` owns import identity,
`VALUES_AND_COLLECTIONS.md` owns Strings and collections, `ERRORS.md` owns
ordinary Error signaling, and `MATCHING.md` independently owns the Core
matching protocol. Regex adds no Core type, String convenience methods,
Prelude binding, authority or public host-engine object.

## 1. Compilation and public values

`Regex.compile(source)` is equivalent to `compileWithFlags(source, "")`.
`Regex.compileWithFlags(source, flags)` requires two Strings and answers a
fresh frozen Pattern. Repeated compilation produces distinct Pattern
identities. Invalid syntax, arguments, unknown/repeated flags or exhausted
compile-resource budgets signal ordinary Error at compilation. Compilation
must be resource-bounded and fail cleanly for pathological expansion rather
than rely on stack exhaustion or uncontrolled allocation.

Flags are unique letters in any order; a Pattern's `flags` String is
canonicalized to `imsx` order:

| Flag | Meaning |
|---|---|
| `i` | Unicode 17.0.0 simple default case-insensitive matching (§2) |
| `m` | `^` and `$` also recognize line boundaries |
| `s` | `.` also includes line terminators |
| `x` | Ignore Pattern_White_Space and `#` line comments outside character classes |

Under `x`, unescaped whitespace or `#` inside a character class signals
Error. The Pattern exposes its original `source`, canonical `flags`,
`captureCount` and frozen `captureNames` Map from name to group number.
Explicit capturing groups are numbered from 1 in opening-parenthesis order;
group 0 is the complete match. Names use `[A-Za-z_][A-Za-z0-9_]*` and must
be unique.

Patterns and Matches are ordinary immutable values. Execution state is local
to each operation, with no public mutable matcher cursor or required global
mutable cache. Existing Actor and isolated-parallel transfer rules apply;
a live host matcher is never transferred. Private compiled artifacts may
be reconstructed or immutably shared only when existing isolation rules
permit and the distinction is unobservable. Exposed collection snapshots
cannot let callers change a Pattern or Match.

## 2. Unicode, case folding and assertions

Matching units and all offsets are Unicode scalars, using Unicode **17.0.0**
property data. Spans are half-open `[start, end)` String scalar offsets.
There is no implicit normalization or grapheme-cluster matching.

Flag `i` uses the equivalence classes of Unicode 17.0.0 **simple default case
folding**: the common and simple mappings (statuses C and S in
CaseFolding.txt), closed transitively and symmetrically for character-set
matching. Full multi-scalar mappings (F) and Turkic mappings (T) are not used.
Folding is locale-independent and does not normalize either pattern or
subject. Thus `ß` does not match `ss`, and the default folding of `I` to `i`
does not add the Turkic dotted/dotless-I pairs.

`\d` is Unicode `Decimal_Number`, `\s` is `White_Space`, and `\w` is the
UTS #18 word set: Alphabetic, Mark, Decimal_Number, Connector_Punctuation
and Join_Control. Uppercase escapes denote their complements. `\b` and
`\B` test word/non-word boundaries under this set.

Line terminators are LF, CR, NEL U+0085, LS U+2028 and PS U+2029, with CRLF
recognized as one line sequence. Without `s`, dot excludes these terminators.
`\A` and `\z` assert absolute subject start/end. `^` and `$` assert start/end
and, with `m`, line boundaries. Searching from an offset does not truncate
the subject seen by assertions.

`\p{...}` and `\P{...}` use Unicode loose property/value aliases. Bare names
are tried as General_Category values, the binary properties Alphabetic,
Uppercase, Lowercase, White_Space, Noncharacter_Code_Point and
Default_Ignorable_Code_Point, then `Any`, `ASCII`, `Assigned`, and Script
values, in that order. `name=value` accepts General_Category, Script and
Script_Extensions. Unsupported properties signal Error. `Any` is all Unicode
scalars; `Assigned` excludes General_Category Unassigned.

## 3. Dialect

Accepted syntax is:

- literals; `\t`, `\n`, `\r`, `\f`; `\u{HEX}` scalar escapes with 1–6
  hexadecimal digits; a backslash before any printable ASCII character
  that is neither a letter nor a digit;
- dot; classes `[...]` and `[^...]`, ranges, nested classes, intersection
  `&&` and subtraction `--`; the property and character escapes in §2;
- concatenation and ordered alternation `|`;
- numbered `(...)`, non-capturing `(?:...)` and named `(?<name>...)` groups;
- greedy `?`, `*`, `+`, `{n}`, `{n,}`, `{n,m}` and their lazy forms ending
  in `?`;
- assertions `^`, `$`, `\A`, `\z`, `\b` and `\B`.

Literal `]`, `{` and `}`, and literal `[`, `]`, `-` and `&` inside a class,
must be escaped. Out-of-dialect constructs signal Error instead of being
approximated: backreferences, look-around, atomic groups, possessive
quantifiers, recursion, conditionals, inline flags, `\G`, `\K`, `\X`,
POSIX bracket classes, duplicate capture names and embedded code. The
baseline has no locale-dependent, byte/code-unit, canonical-equivalence or
incremental/streaming matching mode.

## 4. Matching and captures

All subject arguments must be Strings. Selection is **leftmost-first**:
the earliest start wins; for that start, alternatives follow source order,
greedy quantifiers prefer another iteration and lazy quantifiers prefer
stopping. A repeated capture reports its last selected participation. An
optional iteration consuming no input follows ordinary greedy/lazy priority,
keeps its captures and ends the repetition.

| Pattern operation | Result |
|---|---|
| `fullMatch(text)` | Selected match starting at 0 and ending at `text.size()`, or `null` |
| `search(text)` | Leftmost selected match anywhere, or `null` |
| `searchFrom(text, offset)` | Search restricted to starts at or after the inclusive scalar offset |
| `eachMatch(text, block)` | Invokes `block(match)` for successive non-overlapping matches, ignores results, answers `null` |
| `findAll(text)` | Fresh Array of matches visited by `eachMatch` |

`searchFrom` requires an Integer offset in `0..text.size()`, inclusive;
otherwise it signals Error. Assertions still see preceding subject scalars.

Successive matching continues at the previous end after a consuming match.
After an empty match at `k`, it emits that match once and resumes at `k+1`;
an empty match at subject end is emitted once and terminates traversal.

A frozen Match exposes `captureCount`, `group(key)`, `start(key)`, `end(key)`,
`groups()` and `namedGroups()`. A key is a valid Integer group number
(including 0) or known capture name; an invalid key signals Error.
Nonparticipating captures answer `null` for text and both bounds. An empty
participating capture answers an empty String with equal bounds. `groups()`
answers a fresh Array including group 0; `namedGroups()` answers a fresh Map
of named capture texts. Mutating these does not change the Match.

Regex Match results do not redefine Core `pattern.match(subject)` outcomes;
direct integration with that protocol is outside this baseline.

## 5. Replacement and split

`replaceFirst(text, replacement)` replaces the `search` match, or answers a
String equal to the original text if absent. `replaceAll` uses the successive
matching rule of §4. Replacement must be a String; callable replacement is
not admitted.

Replacement text is literal except for `$$` (one literal dollar), `${0}`
(whole match), `${N}` (numbered group in decimal without leading zeros) and
`${name}` (named capture). An existing nonparticipating capture expands to
the empty String. Any other dollar syntax or nonexistent capture reference
signals Error before replacement, even when no match exists.

An empty match inserts text and removes nothing: the scalar skipped to make
progress is retained. Replacing the empty pattern in `"ab"` with `"-"`
answers `"-a-b-"`.

`split(text)` answers a fresh Array of the fields between successive matches,
omitting delimiter matches and their captures. Leading, interior and trailing
empty fields are kept. With `n` matches the result has `n+1` fields; an empty
pattern splits `"ab"` into `""`, `"a"`, `"b"`, `""`.

## 6. Escaping

`Regex.escape(text)` quotes literal pattern text so syntax and ignored
whitespace cannot change its interpretation under any flag combination.
Case folding still follows `i` when enabled. Every ASCII syntax character,
`#`, `-` and `&` gains a backslash; tab, LF, CR and FF become `\t`, `\n`,
`\r` and `\f`; space becomes `\ `; remaining Pattern_White_Space scalars
become `\u{HEX}` with uppercase hexadecimal digits. Other scalars are kept.

`Regex.escapeReplacement(text)` doubles every dollar and keeps every other
scalar, including braces and backslash, so replacement inserts exactly the
supplied text. Both operations require Strings; other arguments signal Error.

## 7. Complexity and implementation freedom

For effective compiled pattern size `m` and subject scalar length `n`, one
`fullMatch`, `search` or `searchFrom` has worst-case time `O(m * n)`.
Successive `eachMatch`, `findAll`, `replaceAll` and `split` may take
`O(m * n^2)`; catastrophic exponential backtracking is excluded.

No wall-clock timeout, public engine-step counter, public cache limit or
global serialization lock is required. Private engine representation and
bounded caches are implementation details. Host acceleration is permitted
only with exact Protos equivalence and a portable fallback: accepted/rejected
syntax, Unicode/folding, newlines, match/capture selection, scalar offsets,
empty-match progression and complexity/resource guarantees must all remain
unchanged. A host regex engine is not language authority.
