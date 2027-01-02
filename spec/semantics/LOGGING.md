# Standard Library Structured Logging

Language version: 0.1
Status: Draft
Last updated: 2027-01-02

This document is the normative owner of the ordinary `std:logging/*` Standard
Library contracts. `MODULES.md` owns Actor-local module identity,
`OBJECT_MODEL.md` owns delegation and freezing, `VALUES_AND_COLLECTIONS.md`
owns standard values and collections, and `ERRORS.md` owns ordinary Error
signaling. Logging adds no Core type, Prelude binding, ambient authority or
implicit clock access.

## 1. Modules and levels

The public modules are `std:logging/level`, `std:logging/log_event`,
`std:logging/logger`, `std:logging/memory_sink`, `std:logging/text_sink`,
`std:logging/text_formatter`, `std:logging/json_formatter` and
`std:logging/colored_formatter`.

`Level.TRACE`, `DEBUG`, `INFO`, `WARN` and `ERROR` are the canonical String
values `"TRACE"`, `"DEBUG"`, `"INFO"`, `"WARN"` and `"ERROR"`, in ascending
severity order. `Level.compare(left, right)` answers `-1`, `0` or `1` as
`left` is less severe than, equal to or more severe than `right`. It recognizes
the Strings by identity without invoking argument behavior; another value
signals Error. No numeric rank, `FATAL` level or Process termination policy
is exposed.

The factories below use ordinary module invocation through `call` and
`construct`, as owned by `CALLABLES.md`.

## 2. Events and recognition

`LogEvent(level, message, fields, error, timestamp)` answers a fresh frozen
ordinary object whose immediate delegation parent is the Actor-local
`std:logging/log_event` module. Its local slots are exactly:

| Slot | Required state |
|---|---|
| `level` | A canonical level from §1 |
| `message` | A String |
| `fields` | A frozen normal standard Map with String keys and structured data |
| `error` | `null` or an object delegating to `Error`, excluding the `Error` prototype itself |
| `timestamp` | `null` or an instant recognized by `std:datetime/instant` |

All five slots are present. Omitted `fields`, `error` and `timestamp` are
`null` on input; `null` fields become an empty frozen Map. Any invalid
argument signals Error.

Structured data consists only of `null`, Booleans, Strings, Integers, Floats,
standard Arrays and normal standard Maps with String keys, nested to any
depth. An event snapshots every Array and Map and freezes each copy. Later
mutation of the original data cannot change the event. Direct or indirect
collection cycles signal Error; shared acyclic substructure is admitted.
No other value is converted to a String or otherwise made into field data.
Field order is not part of event meaning.

The attached Error and timestamp are kept by reference, not copied, mutated,
signaled or converted. An event reads no clock and carries no formatter,
sink, writer or ambient authority.

`LogEvent.recognizes(value)` answers canonical `true` exactly when `value`
is frozen, has the immediate parent and exact local slot set above, and
contains valid stored state. Every Array and Map in its fields must be
frozen standard collection data with the canonical collection parent and no
additional local slots, with String Map keys and no cycles. Merely delegating
to a collection prototype does not suffice.
Recognition reads actual stored state without invoking any behavior of the
candidate, its fields, attached Error or timestamp. In particular it does
not dispatch candidate `parent`, `slotNames`, collection traversal, equality
or conversion methods.

Recognition is a state-and-family rule, not a record of factory invocation:
a separately constructed object satisfying all these conditions is admitted.
The module itself, unfrozen candidates, objects with extra or missing local
slots, structural lookalikes under another parent, and objects whose parent
is an event rather than the module answer `false`. Recognition neither repairs
nor copies a candidate; every unrecognized value answers `false`.

## 3. Loggers, fields and time

`Logger(minimumLevel, sink, timeSource = null)` answers a fresh frozen
ordinary logger with public `minimumLevel`, `sink` and frozen context
`fields`, initially empty. `minimumLevel` must be a canonical level and
`sink` must not be `null`; otherwise construction signals Error. A sink
is an object implementing `emit(event)`.

The logger provides:

| Operation | Result |
|---|---|
| `isEnabled(level)` | Whether the valid level is at least `minimumLevel` |
| `log(level, message[, fields[, error]])` | Emits an enabled event and answers `null` |
| `trace`, `debug`, `info`, `warn`, `error` | `log` at that level with the remaining arguments |
| `with(fields)` | A fresh derived frozen logger with merged context |

Within an otherwise valid invocation, level filtering happens first. A call
below the minimum validates only its level and answers `null`; it does not
inspect other argument values, copy fields, invoke the time source, create an
event or invoke the sink. Ordinary argument evaluation and invocation/arity
rules still apply. `isEnabled` lets the caller avoid computing arguments.

For enabled calls, context and call-site fields merge by String key. A
derived logger's fields override its base fields; call-site fields override
both. Call-site `fields` may be a normal standard Map or `null` for none.
`with(fields)` requires a normal standard Map and snapshots its structured
data without changing the receiver. Event state obeys §2.

`timeSource` is `null` or a caller-supplied zero-argument callable answering
an instant recognized by `std:datetime/instant`. It is kept privately and
is not invoked during construction or derivation. For each enabled call it
is invoked exactly once, after merging fields and before constructing the
event. Without a time source the timestamp is `null`. A source Error or
non-instant result signals Error before emission. No clock is acquired by
the library; supplied wall times may repeat or go backward.

The sink receives each enabled event synchronously. An Error from
`sink.emit(event)` is contained by the logging call, with no retry, secondary
report or propagation to its caller. Errors from field processing, the time
source or event construction are not sink failures and reach the caller.
No order is promised between concurrent emissions through a shared sink.

There is no global/default logger, registry, configuration file, dynamically
scoped context, background Task or implicit output destination.

## 4. Sinks

`MemorySink()` answers a fresh frozen sink with privately retained events.
`emit(event)` requires an event recognized under §2, retains that exact
event after preceding emissions and answers `null`. Another value signals
Error and retains nothing. `events()` answers a fresh frozen Array of the
retained events in emission order; later emissions do not change a previous
Array. There is no capacity limit, eviction or clearing operation.

`TextSink(formatter, writer)` answers a fresh frozen sink. Neither argument
may be `null`. `emit(event)` obtains `formatter.format(event)`, passes the
String to `writer.writeLine(text)` and waits for that write Future using
`value()` before answering `null`. The writer determines the line terminator.
Formatting and write failures signal Error to a direct caller of `emit`;
§3 governs containment when called through a logger. A slow write suspends
the calling Task; the sink creates no Task, queue or buffer.

The sink borrows the explicitly supplied writer. It never opens, discovers,
flushes or closes it, and never obtains standard streams, files, network
endpoints, Process or environment authority. Writer lifecycle remains the
caller's responsibility, under `../io/TEXT_IO.md`.

## 5. Plain-text formatting

`TextFormatter.format(event)` requires an event recognized under §2 and
answers one deterministic String with no line terminator:

```text
LINE  = [TIMESTAMP " "] LEVEL " " STRING [" " MAP] [" error=true"]
VALUE = "null" | "true" | "false" | INTEGER | FLOAT | STRING | ARRAY | MAP
ARRAY = "[" [VALUE (", " VALUE)*] "]"
MAP   = "{" [STRING "=" VALUE (", " STRING "=" VALUE)*] "}"
```

`TIMESTAMP` is present exactly when the event has a timestamp and uses
`std:datetime/iso8601.formatInstant` in UTC with `Z`. An instant outside
that formatter's civil range signals Error. Empty fields omit the Map;
` error=true` is present exactly when an Error is attached. The attached
Error is not inspected, and the marker is distinct from a field named
`"error"`. No source metadata, color or terminal sequence is added.

Strings, including messages and Map keys, are double-quoted. `"`, `\`, LF,
CR and TAB render as `\"`, `\\`, `\n`, `\r` and `\t`. Other C0 controls,
DEL, C1 controls U+0080..U+009F, U+2028 and U+2029 render as `\u{HEX}`
using uppercase hexadecimal without leading zeros. Every other scalar is
kept without normalization. Arrays retain order. At every depth Map entries
are sorted by their keys' Unicode scalar sequences: first differing scalar
decides, with a proper prefix first.

Integers render in canonical base 10. Floats render as `NaN`, `Infinity`,
`-Infinity`, `0.0` or `-0.0` for those values. Other Floats use the decimal
with the fewest significant digits that round-trips to the same binary64
value, choosing the closest decimal and an even last digit on an exact tie.
For positive digits `d` (length `k`) representing `d * 10^(n-k)`, the layout is:

- `d`, then `n-k` zeros, then `.0` when `k <= n <= 21`;
- `d` with a decimal point after digit `n` when `0 < n < k` and `n <= 21`;
- `0.`, then `-n` zeros, then `d` when `-6 < n <= 0`;
- otherwise the first digit, a point and remaining digits if `k > 1`, then
  `e`, an explicit exponent sign and `|n-1|`.

A negative finite value is prefixed by `-`. Each finite Float therefore has
a point or exponent and is distinct in spelling from an Integer. Rendering
invokes no behavior stored in the event.

## 6. JSON and colored formatting

`JsonFormatter.format(event)` requires an event recognized under §2 and
answers compact `std:json` output with no line terminator. Object members
have this fixed order: optional `timestamp`, `level`, `message`, `fields`,
optional `error`. Timestamp is the instant's exact signed Integer nanoseconds
since `1970-01-01T00:00:00Z`, without civil-range limits; absent timestamps
omit the member. Fields always appear as an object, empty when necessary,
with keys sorted as in §5 at every depth. Arrays retain order.

The `error` member is exactly `true` when an Error is attached and is
otherwise absent. Field names are unrestricted within the nested fields
object and cannot collide with outer members. Strings, null and Booleans map
to the corresponding JSON values; Integers are exact JSON numbers. Finite
nonzero Floats use the same shortest decimal value as §5; both Float zeros
map to JSON number `0`. NaN and infinities signal Error before producing
text. The `std:json` contract owns JSON escaping and number serialization.
Rendering does not invoke behavior stored in the event or inspect the Error.

`ColoredFormatter(mode, autoEnabled)` answers a fresh frozen formatter,
resolving `std:text/color_mode.resolve(mode, autoEnabled)` once at
construction and preserving its validation Errors. Disabled styling is
exactly `TextFormatter.format(event)`. Enabled styling adds only
`std:text/ansi` foreground sequences around the level: TRACE blue, DEBUG
cyan, INFO default (no sequence), WARN yellow, ERROR red. Removing generated
sequences yields exactly the plain line. All other text remains escaped as
in §5. Plain formatter Errors propagate unchanged. No terminal, environment,
Process or output capability is inspected to select styling.
