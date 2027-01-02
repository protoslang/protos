# Protos Implementation Changelog

Current implementation-series changes are kept in this file.

Changes record their entries as independent fragments in
[`changelog/pending/`](changelog/pending/README.md). Since GITHUB034, every
integrated Pull Request is finalized immediately before integration: the
root Maven PATCH version is incremented once and the Pull Request's fragments
are consolidated into exactly one new section of this file named after that
version. Versions opened under the earlier release-cycle policy may have no
section of their own.

Historical implementation changelogs:

- [0.4.x](changelog/CHANGELOG-0.4.md)
- [0.3.x](changelog/CHANGELOG-0.3.md)
- [0.2.x](changelog/CHANGELOG-0.2.md)
- [0.1.x](changelog/CHANGELOG-0.1.md)

## 0.5.65

- Document the `protos-llvm` foreign-library execution profile, compile-time
  authorization table, provider availability and signature admission in the
  specification, public FFI API, CLI guides, tutorials and examples.

## 0.5.64

- Clarify portable password preprocessing limits and permit conforming private
  HMAC backends written in Protos without automatic fallback on failure.
- Publish normative structured logging and portable regex contracts, and align
  guides, public API documentation, tutorials and the password example.

## 0.5.63

- Clarify external execution admission for empty executable and working-directory Strings and empty or `=`-containing environment names; cover both launch operations and document the existing `InvalidIOArgument` behavior.

## 0.5.62

- I282: `Object` has `toString()`, and `print` sends it to every value that is not
  a String, so an object can choose its text (D333-B). Every other value has one
  defined text. The output of `print` changes for some values: a Map is
  `%{"a": 1; "b": 2}`, an IdentityMap is `<identity-map "a": 1>`, a Complex is
  `0+4i`, a Path is its portable text, Bytes are `<bytes 01 02>`, and Errors,
  Closures, Futures and capabilities show their family. Collections have no limit
  of levels. `std:text.numberText` also writes a Complex as `0+4i`. The REPL and
  the report of uncaught Errors do not change.

## 0.5.61

- Make two tests of the stalled Case watchdog of the Test Tool independent of the speed of the machine. They used a real threshold of 50 ms and 20 ms, which could pass before the test had recorded all its Cases, and this made continuous integration fail.

- BUG092: In a program that runs from a single file, a relative specifier that does not end in `.protos`, such as `./Log`, now signals an `Error` in `import`, `import.resolve` and `Actor.spawn`, as the specification says. Before, `import.resolve` answered a reference and `Actor.spawn` answered an Actor, and a file without the suffix could be loaded as a module. Add tests, and state the rule in the guide.

## 0.5.60

- `parallel` now rejects an open `TextReader`, `TextWriter`, `BufferedReader` or `BufferedWriter`, an object that holds one, and their extracted operations. It signals `NonParallelValue`, both for an input and for a result. Before, it copied them and the copy failed later with an ordinary `Error`.

## 0.5.59

- BUG090: Make `^` in a Closure copied by `parallel` complete the computation, as the specification says, instead of returning only from the call of that Closure. In another Task of the computation, and in a Closure that the computation returned, it signals `InvalidReturn`. A Closure called as a method still returns from that call. Add conformance tests, and describe the rule in the guide and the parallel example.

## 0.5.58

- BUG089: The conformance tests of `String.concat` with Bytes and of the missing
  `recognizes` of Bytes now use real Bytes. They used the name `Bytes`, which
  the prelude does not have, so they passed before they reached what they test.
- BUG089: `ProtosForeignCallbackTest` no longer hangs when another test class
  starts Actors at the same time. Its process-wide probe now ignores the Actors
  of other tests, and a failed assertion no longer blocks the close.

## 0.5.57

- A custom `==` that answers a value other than `true` or `false` now signals an Error wherever `a == b` is used, including `Object.match`, `match` and `caseOf`, as `!=`, the ordering operators and Map keys already did. Comparisons written in default parameter values follow the same rule, also for `<`, `<=`, `>` and `>=`.

## 0.5.56

- Add authority-free `std:text.numberText` for canonical, identity-preserving text of genuine Integer, Float, Fraction and Complex values; standalone CLI numeric output and collection leaves use the same spelling, including `5.0E-324` for the minimum positive subnormal.
- Reconcile the ratified numeric text contract with the specification, public API documentation, guide, tutorials and examples. Add strict-domain conformance, an independent exact binary64 rounding-interval oracle and portable JVM/Native Image golden vectors. Preserve TOML, JSON, Logging and diagnostic formats.

## 0.5.55

- Add the Standard Library module `std:collections/collector` whose `Collector()` answers a fresh collector: `add(value)` appends exactly one element of any value by exact reference and answers it, `size()` answers the count, and `toArray()` answers a fresh open Array with the elements in order while the collector stays usable. A frozen collector rejects `add` and keeps answering `size` and `toArray`; a closed collector still accepts `add`, a ratified difference from `Bytes` and `Map`; an object that delegates to a collector without state of its own signals an ordinary Error.
- Migrate `std:text`, `std:logging/memory_sink` and the Test Tool's order-preserving array accumulator, together with its two private inline copies in suite-graph flattening and manifest loading, to the public collector; every public contract stays unchanged.
- Use the public collector for the append-only lists of the lexer, parser, highlighter, grapheme index and terminal text views; the private builder stays where elements are read or replaced by index while they are collected.
- Specify the contract in `spec/semantics/VALUES_AND_COLLECTIONS.md` (D331).
- Add conformance coverage for construction, exact element identity, fresh independent results, growth boundaries, frozen and closed state, and descendants without state.
- Document the collector in the collections guide and the Standard Library guide index, add an executable lesson, and use the collector in the examples and lessons that built Arrays with `append` in a loop.

## 0.5.54

- **BUG086 — `construct` on a Closure signals an Error.** The standard
  `Object.construct` accepted a Closure as its receiver and created an object
  whose parent was the Closure. It now signals an `Error` before it creates an
  object or sends `init`, also through `super.construct(...)` and through an
  extracted or copied standard `construct`. Calling a Closure, and constructing
  from an object that delegates to a Closure, do not change.

## 0.5.53

- **BUG085 — `^` in a module-level callback written in place.** A Closure
  written directly as the callback of a standard construct at module level
  signaled `InvalidReturn` instead of returning from its own invocation. The
  inline-callback admission now keeps the genuine Closure activation for a
  callback whose returns would target a home the enclosing module root can
  never provide, so an in-place callback behaves exactly like the identical
  Closure stored in a binding first, for `ifTrue`, `ifFalse`,
  `ifTrueIfFalse`, `whileTrue`, `whileFalse`, `untilTrue`, `and`, `or`,
  `each`, `eachStep`, `caseOf`, an immediately invoked literal and the
  contextual `if`, `while` and `for` forms. Inside a function, `^` still
  returns from that function.

## 0.5.52

- Implement D330-A's structural `close()` and `freeze()` receiver contract in the specification: Number values, Strings, Booleans and `null` signal an Error, while ordinary descendants retain ordinary transitions. Add Protos conformance for repeated fresh generic failures, extracted methods, numeric families, descendants and overrides; document the public structural API and demonstrate it in the object tutorial and a runnable example.

## 0.5.51

- Defer Native parallel carrier configuration and the Actor scheduler's default parallelism to executable startup so they use the running machine's processors and `protos.parallel.carriers` property instead of image-build values. Extend the Native initialization-policy regression to cover both classes.

## 0.5.50

- Reuse completed isolated-parallel execution workers within their owning Context while preserving suspended stacks, structured cleanup and CPU admission; keep Actor and host execution separate.
- Add focused worker reuse, Context isolation and shutdown regressions plus an opt-in Linux JVM/Native thread census; document cooperative children inside parallel work in the guides, example and tutorial.
- Reconcile the parallel scheduling specification's CPU-carrier bound with physical threads retained for live suspended stacks, and exclude unbounded thread accumulation from completed work.
- Update CLI and real DAP regression expectations for the parallel example's cooperative-work output.

## 0.5.49

- GITHUB041: State in the coordination instructions that formal Issues without a
  Priority chosen by the owner start as `status:ready`, and that `In progress`
  and `Needs decision` require an explicit or inherited Priority.

## 0.5.48

- `protos run` no longer ends with an internal error when an Actor of the program
  is still initializing after the program has finished. The run now waits until
  the Process has terminated, as the direct execution of a file already did.

## 0.5.47

- BUG081: an object that only delegates to a File, a Filesystem, `hostPaths`, a `TextReader`, a `TextWriter`, a buffered reader or writer, a Network, an Entropy grant, or an execution grant, child or child endpoint is not a valid receiver of their operations. The invocation now signals an ordinary `Error` and has no effect. Before, it answered a Future that failed with `InvalidIOArgument`. Invalid arguments with a valid receiver still fail the Future.

## 0.5.46

- Endless `parallel` computations that suspend no longer keep other `parallel`
  work from running. Before, when they occupied every carrier, whoever observed
  another computation waited forever. A computation now gives its carrier back at
  each suspension and waits for its next turn, so a parent that waits for nested
  work no longer has to run that work on its own carrier.

## 0.5.45

- Preserve pending automatic PR coordination jobs with GitHub's bounded native concurrency queue, preventing overlapping merge and CI events from cancelling each other's checks. Keep manual and periodic recovery, strict PR acceptance and existing mutation guards; document queue limits and live verification, with focused duplicate-event regression coverage.

## 0.5.44

- Cancelling a `parallel` computation before it starts now ends its Future.
  Before, whoever observed that Future waited forever.
- `cancel()` now reaches a `parallel` computation that has already started, which
  stops at its next suspension. The Future takes the outcome that the
  computation reaches: `Cancelled`, the Error of an `ensure` cleanup, or its
  value when it ends without suspending.
- The cancellation of a `parallel` computation also reaches the nested `parallel`
  work that it waits for when no other thread is free to run that work.

## 0.5.43

- `cancel()` now cancels a Future that adopts another Future that is still
  pending, both for `future()` and for `then`. Before, the request had no effect
  and the Future took the outcome of the adopted one. The adopted Future is not
  cancelled.

## 0.5.42

- Complete the Standard Library API documentation: 160 slots of 35 modules now
  state their arguments, results and errors. Functions whose signature the API
  page cannot show, such as those of `std:ffi`, `std:xml/xml`, `std:uri`,
  `std:toml/toml` and `std:cli/command_line`, now give it in their text.
- Use the parameter names of the signatures in the documentation of
  `std:io/files`, and correct the introduction of `std:network/ip_addresses`.

## 0.5.41

- **BUG077.** The `hash` of a key can now change the Map that is searching for
  that key, as the specification says, and the search sees the result. Before,
  the change signaled an `Error`. A change made while the Map compares keys with
  `==` still signals an `Error`.

## 0.5.40

- The specification now states two behaviors that Protos already had (D329). An extracted Closure, such as `dog.speak`, has a copy of the slots of the stored Closure and the same open, closed or frozen state. The factories of `Array`, `Map`, `IdentityMap`, `Bytes`, `Vector` and `Matrix` require a receiver that delegates to them.
- Add conformance tests for both rules, a tutorial lesson and an example about Closures with slots, and explanations in the guides.

## 0.5.39

- `std:llvm` can run compiled code in the process: `LLVM.load(source)` compiles a module or IR text, `code.function(function)` answers a Closure that calls a compiled function, and `code.close()` frees the code. It needs the authorized LLVM 23.1 library, on the JVM and on Native.
- New lesson `22-llvm/03-running-code.protos` and example `llvm/run-formula.protos`.

## 0.5.38

- Reduce the time of the first parse with `std:source/parser` in a process: on
  Native, 10 sources with 97,513 characters take about 20% less, and about 35%
  less after several rounds. The lexer makes fewer calls for each piece and the
  parser prepares its tokens in one pass. Pieces, trees, positions, errors and
  limits do not change (PERF107).

## 0.5.37

- Add `FFI.bindPointer` to `std:ffi` (D328): it calls a C function through a pointer that came from C, such as a result of `dlsym`, and answers an ordinary Closure with the results of `FFI.bind`. An owned C handle is the anchor of the function: after its release, a call is an ordinary Error before native code.
- Add a lesson and an example that find C functions with `dlsym` and call them through their pointers.

## 0.5.36

- `print` shows Fractions as `1/2` and Complex numbers as `Complex(3, 4)`,
  alone and inside Arrays, Maps and IdentityMaps, instead of `<object>`. The
  text is the one the REPL already uses.

## 0.5.35

- LIB037: `std:llvm` describes LLVM IR with ordinary Protos objects and needs no
  grant for it. With an authorized LLVM 23.1 library on Linux x86-64, `verify`
  checks a module or IR text and `compileObject` answers an object file as
  Bytes. The Native executable registers the two additional C signatures that
  the module calls. The guide, two tutorial lessons and one example are included.

## 0.5.34

- DOC035: Correct the informative pseudocode of `ABSTRACT_RUNTIME.md` §14 for
  calls of extracted methods. An extracted Closure keeps the return home it
  captured, and its call establishes a new one only when it captured none. The
  normative rules and the behavior do not change.

## 0.5.33

- Added `Text.scalars(text)` to `std:text`: a new open Array with the Integer of
  each Unicode scalar of a String.
- `std:text/graphemes`, the terminal widgets and `std:regex/regex` use it instead
  of their own UTF-8 decoders.

## 0.5.32

- The first SHA-256 digests of a process take less time with `std:crypto/sha256`.
  On Native, the first digest of 64 KB takes about 74 ms instead of 92 ms, and
  the first one of 424 KB about 129 ms instead of 180 ms. The digests do not
  change.

## 0.5.31

- `std:html` takes less time to build and render the first large page of a
  process. Output, validation, errors and limits do not change.

## 0.5.30

- Reading an existing String or Integer key of a `Map` with `map[key]`,
  `containsKey` or `atIfAbsent` takes less time. The behavior does not change,
  and keys with their own `hash` or `==` are still asked for them.

## 0.5.29

- Creating an object by calling its prototype, as in `Object()`, `Map()` or
  `Point(1, 2)`, takes less time. The behavior does not change.

## 0.5.28

- Calling a function of an imported source module, as in `Module.function(value)`,
  takes less time. The behavior does not change.

## 0.5.27

- `Bytes` has the new message `addRange(source, start, end)`. It appends the
  octets of `source` at `[start, end)` and answers the receiver.
- `slice`, `split`, `splitFirst`, `lines` and `trim` of `std:text` copy each
  range of text in one operation. Their results do not change.
- The Standard Library uses `addRange` in place of its own loops that copied
  octets one by one, including the reads of whole files in `std:io/files`.

## 0.5.26

- `I230`: the directory file limit and the generators of the TOML and Markdown
  data run on the published Protos, from `scripts/automation/`. Their Python
  versions are removed, as are the ports of scripts that stay in Python. `make
  check` needs the released `protos` of the development image.

## 0.5.25

- `I230`: CI jobs that run in the shared image use the one that contains the
  published Protos 0.5.22.

## 0.5.24

- Parse large documents with `std:markdown` in less time, above all in the first parse of a process. The results do not change.

## 0.5.23

- `I230`: the shared development and CI image installs the published Protos
  0.5.22, which has the operations that the ported automation scripts use.

## 0.5.22

- `I230`: the Protos port of the documentation publication trusts the
  certificates of the system, because a Native Protos has no Java certificates
  and could not connect to the registry.

## 0.5.21

- `I230`: added Protos ports of the legacy execution guard, the source style
  guard, the directory file limit, the changelog consolidation, the Java and
  Protos test shard records, the validation impact selection, the release
  candidate worktree, version, commit, materialization and lineage steps, the
  release metadata, candidate validation, release preparation and portable
  archive verification, the portable, Native and FFM provider builders, the
  artifact set, the release and documentation publication, the TOML and
  Markdown data projections, the finalization of integration metadata, the
  verification of its evidence and the coordination of the Pull Request queue,
  and the Unicode 17 table carrier in `scripts/automation/`. The Python scripts
  stay in use.

## 0.5.20

- **PERF097.** Launch external programs without copying the page tables of the launching process, so a launch no longer takes longer as a program uses more memory. Programs launched in their own group are created as before.

## 0.5.19

- `JSON.encode` accepts `sortNames: true`, which writes the members of every
  object in Unicode scalar order of their names, and `indent`, the number of
  spaces for each level. Without options the result is the same as before.
- The new module `std:text/base64` encodes and decodes standard Base64 with
  padding. It accepts only canonical text.
- The new module `std:uri/form` encodes an Array of names and values as URL
  parameters.
- `std:cli/command_line` now gives the reason when it rejects a specification,
  in the `message` of the Error.

## 0.5.18

- **PERF097.** Check the names of the environment variables once instead of comparing every pair, both when a program starts and when it launches another one. The cost no longer grows sharply with the number of variables.

## 0.5.17

- **BUG075.** An isolated parallel computation that starts another one and waits
  for it no longer fails with an empty `Error` when more computations are
  running than there are carrier threads.

## 0.5.16

- Large `while` loops no longer lose their compiled code while they run. Truffle
  could reject the compiled loop and compile it again, which added about 3
  seconds to many parses of a 10 MB JSON text. The interpreter now clears
  the unused operand slots at the end of each iteration of a large loop. Small
  loops do not change. This is a workaround until
  [oracle/graal#15456](https://github.com/oracle/graal/issues/15456) is resolved.

## 0.5.15

- **PERF097.** Split the regular expression matcher into smaller functions, so compiled code is used sooner. The first 1,000 matches of a path pattern take about 0.9 s instead of 1.35 s on Native; repeated matches take the same time.

## 0.5.14

- **PERF097.** Compress each SHA-256 block in its own function, so compiled code is used within the first digest of a long message. The first digest of 424 KB takes about 175 ms instead of 800 ms on Native, and repeated ones about 12 ms instead of 33 ms.

## 0.5.13

- **PERF097.** Wait for the end of an external program in a blocking system call instead of checking every 20 ms, so a short program no longer costs up to 20 ms more than it takes.

## 0.5.12

- PERF096: Array literals and `Array(...)` calls answer the new Array directly
  to the expression that uses it instead of passing it through a temporary
  local, and values read from or written to an Array are no longer checked
  again by every use. No observable behavior changes.

- PERF096: The result of a call or message send goes directly to the
  expression that uses it instead of passing through a temporary local. No
  observable behavior changes.

- PERF096: Indexed reads, indexed writes and `size()` answer their result
  directly to the expression that uses it instead of passing it through a
  temporary local. Numbers read from an Array of Integers or Floats reach
  arithmetic and comparisons without being boxed. No observable behavior
  changes.

## 0.5.11

- `std:io/files` reads and changes file permissions. `Files.metadata` has the new slot `permissions`, and `Files.setPermissions(fs, path, 0o644)` sets the nine permission bits of a file or directory without following links.
- `Files.moveNew(fs, source, target)` moves a file or directory to a name that must not exist. It never replaces an existing entry.
- `Files.copy` and `Files.copyTree` accept `keepPermissions: true`.
- **Behavior change:** on systems with POSIX permissions, temporary files and directories are now created accessible to their owner only. A temporary file keeps `0o600` when it is moved into place; call `Files.setPermissions` first if other users must read it.
- `Files.metadata` records now have five slots instead of four, which matters only to code that enumerates them.

## 0.5.10

- Source modules are entered with the same argument header as functions, so
  the first compilation of a loop at the top level of a file is no longer
  discarded.
- Compiled code that reads or assigns module variables no longer includes the
  general lookup for a missing variable until a program needs it.

## 0.5.9

- Implement D322-C. `std:text` adds `decimal`, `integer` and `precedes`: the decimal text of an Integer, the Integer of a decimal text and the Unicode scalar order of two Strings.
- `std:io/commands` adds `capture(execution, command, input: null)`, which answers the exit status and the complete output of one program, and `environment(process.environment())`, an open Map to change and pass on.
- `hostPaths.resolve(text)` answers the absolute path of an entry with its links resolved, also when the entry is missing.
- New module `std:io/host_files` reads and writes whole files and creates directories named by ordinary host paths.
- Logging, the Terminal editor, the Package Tool and the Test Tool use the new `std:text` functions instead of private copies.

## 0.5.8

- `I230`: updated the released Protos in the development image to 0.5.7, so
  repository automation can use its libraries and its cache of prepared code, and
  added `zip`, so that automation can write archives.

## 0.5.7

- Assignments to module variables use a cached property write instead of a
  general lookup outside compiled code. In a loop at the top level of a file,
  this nearly halves the time in the Native interpreter.

## 0.5.6

- `protos language-server` now ends as soon as its input ends. When an editor
  crashed or was killed without sending `exit`, the idle server stayed alive
  for one more minute.

## 0.5.5

- Starting the same program again no longer parses it again. `protos <file>`,
  `protos run` and `protos debug` keep the prepared code of the program and of
  the files it imports in `$XDG_CACHE_HOME/protos/code`, or in
  `~/.cache/protos/code`. The cache is private to the user, holds at most
  128 MB and can be deleted at any time. `PROTOS_CODE_CACHE=off` turns it off.
  Linux only for now; embedded Protos, `-e`, the REPL and `protos test` do not
  use it.

## 0.5.4

- `protos test` on the JVM now compiles the Java code of the runtime with C2.
  Truffle still compiles Protos code with Graal. Before, Graal recompiled the
  bytecode interpreter again and again during a test run, which left it
  interpreted much of the time. On 4 CPUs, the longest shard of the library
  tests went from 158 to 74 seconds, one shard of the Core tests from 32 to 18
  seconds, and a small package project from 3.0 to 2.6 seconds. Timings measured
  inside `protos test` are not comparable with earlier ones. Other commands and
  the Native executable are unchanged.

## 0.5.3

- **Breaking for Java code:** I229: Rename the Java package root from
  `com.guillermomolina.protos` to `com.protoslang.protos`, and the Maven groupId
  from `com.guillermomolina` to `com.protoslang`. There are no aliases for the old
  names. Java applications that import Protos classes must update those imports
  and compile again. Foreign providers must also rename their service file to
  `META-INF/services/com.protoslang.protos.spi.foreign.ProtosForeignProviderPlugin`.
  Protos programs are not affected.

## 0.5.2

- Add lessons on choosing the exit status of a program and on text operations,
  and examples of a command with an interpreter line, SHA-256 digests, buffered
  bytes and console logging. Extend existing lessons and examples with UTF-16BE
  and Latin-1, widget enablement and severity, Ctrl menu keys and failed host name
  lookups.
- Correct the guides where they described the availability of features, the exit
  statuses of `--allow-execution`, or the checks of `protos format` with
  outdated or missing information.

## 0.5.1

- Update the source analysis guide: the lexer and parser that run programs are now part of the same library.

## 0.5.0

- Keep the parameters and source span that execution reads from a Closure definition separate from its canonical syntax.

- Start the Protos frontend faster: prepared code is read directly from its bytes, and the Unicode tables are loaded only for sources with non-ASCII identifiers.

- The Protos frontend reads its own sources directly from the application instead of unpacking them into the user cache, so programs also run where that cache cannot be written.

- Remove the lexer and parser written in Java. Programs, tools and the build itself use only the ones written in Protos.
- Start the build from `scripts/build/frontend-seed.bin`, which holds library sources with their trees. Sources that changed since it was written are recognized by the parser in that file, so ordinary edits do not need to update it; `make frontend-seed` rewrites it when needed.
- Check the Unicode 17 identifier properties and the NFC predicate of the Protos lexer against the Unicode data files.

- Fix a race in the `live-evidence` terminal test of `protos test --tui`: it could press `q` before the final failure view was open, and then wait until its timeout.

- Make the Protos source parser name the expected symbols in its detailed syntax errors, as the Java parser does.

- Write the prepared code of the Core and source frontend modules into the application during the build.

- Run Core and the bundled source frontend modules from the prepared code of the build instead of parsing and lowering them at startup. A library source with any other content is compiled as before.

- Add an internal representation of compiled source modules that a language can write to bytes and rebuild without parsing or lowering the source again.

- Write the prepared code of the whole Standard Library into the application, so importing a standard module no longer compiles its source.

- Prepare `Object.protos`, for the times before and after the standard Object is published, and `filesystem/HostPaths.protos`, so starting Core no longer compiles any source.

- Write the prepared code of the bundled test, format and package tools into the application, so running them no longer compiles their sources.

- Add a private bridge that runs the Protos source lexer and parser from prepared code and gives their result to the Java compiler. Programs still use the Java lexer and parser.

- Add a private entry point for the Protos source lexer and parser, with detailed diagnostics and the written-source facts that tools need. It is not used at run time yet.

- Programs, modules and host evaluations are now recognized by the lexer and parser written in Protos. Some syntax errors are described with different words.
- A Core selected with `protos.CoreRoot` must carry the standard `Object.protos`; only its comments and layout may differ. Any other difference is now an explicit error.

- Add regression coverage showing that the slow-path root of a callback literal can be created from a second compilation of the same source.

- The language server, REPL completion, `protos format`, `protos lint` and the documentation extractor now recognize source with the lexer and parser written in Protos, the same ones that run programs.
- One analysis keeps one frontend for all its documents and requests and closes it when it ends. The formatter reads each text once, instead of parsing it twice.
