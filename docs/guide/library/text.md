# Text operations, styling and encodings: `std:text`

`std:text` is a module of [text operations](#text-operations). The names under
it are independent modules:

- **graphemes** — Unicode 17 extended grapheme boundaries in scalar offsets;
- **styling** — `Style`, `StyledText`, `ANSI`, and `ColorMode` describe
  colored text and render it, without ever inspecting a terminal;
- **encoding helpers** — `UTF8`, `UTF16BE`, `UTF16LE`, and `Latin1` convert
  between Strings and Bytes and wrap byte streams as text streams.

The doc comments under [`protos/lib/text/`](../../../protos/lib/text/) are the
exact contract.

## Text operations

`std:text` cuts, searches, splits, joins and orders Strings, converts between
Integers and text, writes canonical text for every numeric family, and gives the
number of each scalar. It needs no authority.

| Operation | Answers |
|---|---|
| `slice(text, start, end)` | The text from `start` up to, but not including, `end` |
| `indexOf(text, sought, from: 0)` | The first position of `sought` at or after `from`, or `null` |
| `startsWith(text, prefix)` / `endsWith(text, suffix)` | A Boolean |
| `split(text, separator)` | An Array of every field, including empty ones |
| `splitFirst(text, separator)` | `[before, after]`, or `null` when the separator is absent |
| `lines(text)` | An Array of lines without their LF, CR or CRLF |
| `trim(text)` | The text without whitespace at either end |
| `join(parts, separator)` | One String from an Array of Strings |
| `decimal(value)` | The decimal text of an Integer of any size |
| `numberText(value)` | Canonical text of a genuine Integer, Float, Fraction or Complex |
| `integer(text)` | The Integer of a decimal text, or `null` when it is not one |
| `precedes(left, right)` | Whether `left` comes before `right` in Unicode scalar order |
| `scalars(text)` | An Array with the Integer of each Unicode scalar |

```protos
Text: import("std:text")

Text.slice("package.toml", 0, 7)       // "package"
Text.indexOf("banana", "an", 2)        // 3
Text.endsWith("package.toml", ".toml") // true
Text.split(",a,,", ",")                // ["", "a", "", ""]
Text.splitFirst("key=a=b", "=")        // ["key", "a=b"]
Text.lines("one\r\ntwo\n")             // ["one", "two"]
Text.trim("  hello\n")                 // "hello"
Text.join(["a", "b", "c"], "-")        // "a-b-c"
Text.decimal(-42)                      // "-42"
Text.integer("007")                    // 7
Text.integer("7 apples")               // null
Text.precedes("apple", "pear")         // true
Text.scalars("A😀")                    // [65, 128512]
```

- Positions count Unicode scalars, as `text[index]` does. A cut can therefore
  separate a letter from its combining accent; use
  [grapheme boundaries](#grapheme-boundaries) when that matters.
- `decimal` retains its Integer-only domain, and `integer` its String-only domain. A wrong
  type, a negative or out-of-range position, or an empty separator in `split` or
  `splitFirst` signals an Error.
- `lines` gives the same lines as repeated `readLine()` calls, so a final line
  ending adds no empty line.
- `integer` accepts an optional `-` and ASCII digits, and nothing else: no `+`, no
  spaces and no separators. Check for `null` when the text comes from outside.
- `precedes` compares scalars, so `"B"` comes before `"a"`. It is not an
  alphabetical order for people. Sort an Array of Strings with
  `Arrays.sort(names, (left, right) => Text.precedes(left, right))`.
- `scalars` helps when a program compares many characters with ranges, such as
  "is it a digit?": it reads the whole text once and gives Integers. For a part of
  the text, call `slice` first. No operation makes a String from the Integers.
- `trim` removes every Unicode whitespace character, including the no-break
  space.

Some common needs are combinations of these operations:

```protos
Text.join(Text.split("a.b.c", "."), "/")  // replace: "a/b/c"
Text.indexOf("banana", "nan") !== null    // contains: true
```

The [text operations lesson](../../../protos/tutorials/18-application-libraries/08-text-operations.protos)
runs these operations step by step. To split on a pattern, such as a run of spaces, use
[regular expressions](regex.md). The exact contract is in
[VALUES_AND_COLLECTIONS.md](../../../spec/semantics/VALUES_AND_COLLECTIONS.md#standard-library-text-operations).

### Canonical numeric text

`numberText(value)` requires exactly one genuine Number. Numeric prototypes,
ordinary delegates, Boolean, `null` and Strings signal an ordinary Error; no
argument is implicitly converted and no user callback or authority is used.
It returns an ordinary immutable ASCII String.

```protos
Text: import("std:text")
Text.numberText(42)                    // "42"
Text.numberText(2 / -4)                // "-1/2"
Text.numberText(1.0)                   // "1.0"
Text.numberText(-0.0)                  // "-0.0"
Text.numberText(5e-324)                // "5.0E-324"
Text.numberText(0.001)                 // "0.001"
Text.numberText(1e7)                   // "1.0E7"
Text.numberText(0.0 / 0.0)             // "NaN"
Text.numberText(1.0 / 0.0)             // "Infinity"
Text.numberText(-1.0 / 0.0)            // "-Infinity"
Text.numberText(Complex(1 / 2, -0.0))  // "1/2-0.0i"
```

Integers are unbounded exact decimal; Fractions retain their reduced exact
numerator and positive denominator. Complex text is the real part, the sign, the
imaginary part and `i`, as in `0+4i`, and preserves both real component families.
An imaginary `Infinity` or `NaN` has a `*` before the `i`: `0.0+Infinity*i`. Finite Floats select the fewest significant digits that round back to
the same binary64 value, then the nearest candidate, then an even last digit on
a tie. Decimal orders -3 through 6 use fixed notation; all others use uppercase
`E`, without a positive exponent sign or leading exponent zeros. Every Float
has a decimal point or a special spelling.

Two Numbers have identical text exactly when they are `===`. This preserves
the family and signed zeros: `1 == 1.0` but their texts are `"1"` and `"1.0"`.
The special spellings are descriptive text, not Float literals. There is no
general numeric parser or source-evaluation round-trip guarantee. `integer`
continues to parse Integer text only; numeric constructors still reject Strings.

`toString()` of a Number, and therefore `print`, give the same text, also inside
collections. See [the text of every value](../05-values-identity-equality-and-collections.md#the-text-of-a-value).
The REPL keeps its own presentation, such as `Complex(0, 4)`. TOML, JSON and Logging retain their own
tokens and layouts. See the [executable example](../../../protos/examples/basics/number-text.protos),
[portable golden vectors](../../../protos/tests/conformance/library/text/number-text-vectors.tsv)
and [normative contract](../../../spec/semantics/VALUES_AND_COLLECTIONS.md#canonical-numeric-text).

## Styling

| Module | Operations |
|---|---|
| `std:text/style` | `Style(foreground)`, `recognizes(value)` |
| `std:text/styled_text` | `StyledText(text)`, `StyledText(text, style)`, `concat(...fragments)`, `recognizes(value)` |
| `std:text/ansi` | `render(styledText, stylingEnabled)` |
| `std:text/color_mode` | `AUTO`, `ALWAYS`, `NEVER`, `recognizes(value)`, `resolve(mode, autoEnabled)` |

A foreground is exactly one of `"default"`, `"black"`, `"red"`, `"green"`,
`"yellow"`, `"blue"`, `"magenta"`, `"cyan"`, or `"white"`. Only foreground
colors exist; there is no bold, underline, background, or 256-color/RGB
support.

Styles have semantic equality; styled texts are opaque values compared by
identity, and no public operation reads their runs back.

`Style(...)` and `StyledText(...)` are ordinary invocations that reach each
module's source-defined `construct` method through the inherited `call` (see
[Construction: `init`, `construct`, and `call`](../03-closures-methods-and-receivers.md#construction-init-construct-and-call)).
The factory bodies are unchanged: each is still a Closure bound to its private
module facility, and the public invocation forms are the same.

```protos
Style: import("std:text/style")
StyledText: import("std:text/styled_text")
ANSI: import("std:text/ansi")

status: StyledText.concat("build ", StyledText("ok", Style("green")), "!")

ANSI.render(status, false) // "build ok!"
ANSI.render(status, true)  // "build \u{1B}[32mok\u{1B}[0m!"
```

With styling enabled, each non-default foreground starts with its SGR
sequence and `ESC[0m` is emitted when leaving it. Text is copied unchanged:
the renderer does not sanitize escape characters already present in your
Strings.

### Deciding whether to color

`ColorMode.resolve(mode, autoEnabled)` answers a Boolean: `ALWAYS` is `true`,
`NEVER` is `false`, and `AUTO` answers `autoEnabled`. Nothing in `std:text`
checks whether output is a terminal or reads environment variables such as
`NO_COLOR`; the program decides `autoEnabled` itself and passes the result on.

```protos
ColorMode: import("std:text/color_mode")

enabled: ColorMode.resolve(ColorMode.AUTO, false)
ANSI.render(status, enabled) // "build ok!"
```

Modes are their canonical Strings (`ColorMode.AUTO` is `"AUTO"`); no other
spelling or letter case is accepted. `std:logging/colored_formatter` uses the
same policy (see [Structured logging](logging.md)).

## Encoding helpers

Each of `std:text/utf8`, `std:text/utf16be`, `std:text/utf16le`, and
`std:text/latin1` has the same six operations over the corresponding Core
`Encoding`:

| Operation | Answers |
|---|---|
| `encode(text)` | Fresh Bytes |
| `decode(bytes)` | A String |
| `reader(source)` / `owningReader(source)` | A TextReader over a byte source |
| `writer(target)` / `owningWriter(target)` | A TextWriter over a byte target |

A *borrowing* reader or writer leaves the underlying byte stream open when it
is closed; an *owning* one closes it too. Chapter 11 explains the ownership
model in [Process, I/O, Filesystems, and Authority](../11-process-io-filesystems-and-authority.md).

```protos
UTF8: import("std:text/utf8")

bytes: UTF8.encode("héllo")
bytes.size()        // 6
UTF8.decode(bytes)  // "héllo"
```

Each helper delegates directly to the Core `Encoding`, `TextReader`, and
`TextWriter` operations, so argument validation and malformed or unmappable
input follow [`spec/io/TEXT_IO.md`](../../../spec/io/TEXT_IO.md). These modules are conveniences; `Encoding.UTF8.encode(text)`
and the Core `TextReader`/`TextWriter` remain available directly.

## Binary Base64url codec

`std:text/base64url` exports only `encode(bytes) -> String` and
`decode(text) -> Bytes`. This independent RFC 4648 URL-safe codec uses `-` and
`_`, emits no padding, and accepts only canonical unpadded input: whitespace,
`+`, `/`, `=`, Unicode, impossible lengths, and nonzero trailing unused pad
bits signal an ordinary fresh `Error`. Successful decoded results are fresh,
independent, open standard Bytes, including binary zero and 255. It imposes no
JWT-specific length cap.

```protos
Base64url: import("std:text/base64url")
bytes: Encoding.Latin1.encode("Hello")
wire: Base64url.encode(bytes) // "SGVsbG8"
copy: Base64url.decode(wire)
```

Base64url is **binary-to-ASCII encoding**, not Unicode text encoding. Never
assume that arbitrary decoded Bytes contain UTF-8 text: perform a separate
explicit UTF-8 decode only when the protocol requires valid UTF-8. JWT adds
separate protected-header/payload limits and authentication; see
[the strict JWT guide](jwt.md) and
[the normative codec contract](../../../spec/encoding/BASE64URL.md).

## Standard Base64 codec

`std:text/base64` has the same two operations with the standard alphabet, which
uses `+` and `/`, and with `=` padding. Use it where a protocol asks for plain
Base64, such as HTTP Basic credentials:

```protos
Base64: import("std:text/base64")
Base64.encode(Encoding.UTF8.encode("user:secret")) // "dXNlcjpzZWNyZXQ="
Encoding.UTF8.decode(Base64.decode("SGVsbG8="))    // "Hello"
```

`decode` accepts only what `encode` writes. Line breaks, spaces, `-`, `_`, missing
or extra padding and nonzero unused final bits signal an `Error`; remove line
breaks before decoding text that has them. Base64 does not protect its content:
anyone can decode it. See
[the normative codec contract](../../../spec/encoding/BASE64.md).

## JVM and Native

All `std:text` modules behave identically on both distributions. Neither
distribution decides terminal color support for you.

## Grapheme boundaries

`std:text/graphemes` exports only `boundaries(text)`. It requires no authority
and returns a fresh frozen Array of Unicode 17 extended grapheme boundaries.
Offsets count scalars, with 0 and `text.size()` included; empty text gives `[0]`.
It neither normalizes text nor changes Core String indexing.

```protos
Graphemes: import("std:text/graphemes")
Graphemes.boundaries("e\u{301}界") // [0, 2, 3]
Graphemes.boundaries("a\r\nb")   // [0, 1, 3, 4]; CRLF stays together
Graphemes.boundaries("\u{1F600}") // [0, 1], regardless of UTF-8/UTF-16 extent
```

A non-String signals ordinary Error. The normative owner is
[VALUES_AND_COLLECTIONS.md](../../../spec/semantics/VALUES_AND_COLLECTIONS.md#standard-library-grapheme-boundaries).
[Editor](ui.md#ordinary-editor-model) uses these boundaries for selection;
[Screen](terminal.md#measuring-text) additionally checks terminal representability.
