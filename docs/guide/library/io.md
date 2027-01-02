# I/O helpers: paths, files, Process streams, buffering and commands

The Standard Library adds seven modules on top of the Core I/O
capabilities. They never create authority: every operation works on a
Path value, Filesystem, `hostPaths`, Process, execution grant or byte endpoint that your
program already holds. The
semantic contracts (ordering, commitment, lifecycle, borrowing versus owning)
are explained in the [Process I/O and authority chapter](../11-process-io-filesystems-and-authority.md)
and owned by [`IO_CORE.md`](../../../spec/io/IO_CORE.md),
[`TEXT_IO.md`](../../../spec/io/TEXT_IO.md),
[`FILESYSTEM.md`](../../../spec/io/FILESYSTEM.md),
[`PROCESS_IO.md`](../../../spec/io/PROCESS_IO.md),
[`EXTERNAL_PROCESS.md`](../../../spec/io/EXTERNAL_PROCESS.md) and
[`COMMANDS.md`](../../../spec/io/COMMANDS.md). This guide is a practical
summary and is non-normative.

There is no universal Stream object: bytes flow through byte endpoints, text
flows through explicit TextReader/TextWriter layers, and each layer is created
explicitly.

## Learning path for paths and files

Work through these in order; each one adds one kind of authority:

1. [Portable paths](../../../protos/tutorials/12-system-resources/10-portable-paths.protos)
   — pure lexical Path operations; no grant.
2. [File and directory operations](../../../protos/tutorials/12-system-resources/11-file-and-directory-operations.protos)
   — an application Filesystem granted with `--allow-filesystem=<dir>`.
3. [Temporary files](../../../protos/tutorials/12-system-resources/12-temporary-files.protos)
   — the same Filesystem plus explicit Entropy (`--allow-entropy`).
4. The comprehensive cookbook example
   [`library-files.protos`](../../../protos/examples/filesystem/library-files.protos)
   — tree copying, glob, walk and descriptor timestamps.

Keep three situations apart:

- **Path operations** (`std:io/paths`, Core `Path`) are lexical: they never
  acquire, read or check a Filesystem.
- **Application Filesystem authority** exists only when the host grants it,
  by default the invocation directory of a local command-line program, or the one
  selected with `--allow-filesystem=<dir>`, which binds a
  writable `filesystem` confined to that directory. The same API is served by
  the default portable provider or, with `--filesystem-mode=reinforced`, by
  the kernel-confined Linux provider; see the
  [CLI guide](../tools/cli.md#filesystem-authority-d248-b--d280-p2--i155--i156--i194).
- **Test Tool fixtures** (`protos test --project . --fixtures DIR`) give each
  external-project test Case its own **read-only** Filesystem as
  `environment.filesystem`, released when the Case ends. Reads, metadata and
  predicates work; every mutation fails. A fixture grant is not a writable
  application Filesystem; see the Test Tool's
  [Fixture directories](../tools/test-tool.md#fixture-directories) and the
  [pricing project tests](../../../protos/examples/modules/public-module-pricing/README.md#testing-the-package).

## Portable path utilities: `std:io/paths`

`std:io/paths` is a separate, pure module of Path utilities. It needs no
grant at all: it never touches a Filesystem, Process, clock or entropy, and
works only on the ordered component Strings of a Core `Path`. Core still owns
Path construction (`Path.relative()`, `child(name)`), equality and hash; this
module adds no selector to `Path`.

```protos
Paths: import("std:io/paths")

path: Paths.parse("project/src/Main.protos")
Paths.components(path)   // ["project", "src", "Main.protos"] (fresh Array)
Paths.name(path)         // "Main.protos"
Paths.stem(path)         // "Main"
Paths.extension(path)    // "protos"
Paths.format(Paths.parent(path))  // "project/src"
```

| Function | Answers |
|---|---|
| `components(path)` | A fresh open Array of the exact components; mutating it never changes the Path |
| `parent(path)` | The Path without its final component; `null` for `Path.relative()` |
| `name(path)` | The exact final component; `null` for `Path.relative()` |
| `extension(path)` | The final component after its last dot that is neither first nor last; `""` if none; `null` for `Path.relative()` |
| `stem(path)` | The final component before that dot; the unchanged name if none; `null` for `Path.relative()` |
| `join(base, child)` | The components of `base` followed by those of `child` |
| `parse(text)` | The Path denoted by portable relative text |
| `format(path)` | The portable relative text of a representable Path |

Every Path argument must be a genuine Path value; `null`, Strings, the `Path`
prototype itself and objects that merely delegate to `Path` or imitate its
slots signal an `Error`.

**Portable text.** `parse` accepts `""` (the empty Path) or components
separated by single `/`. Each component must be nonempty, must not be `.` or
`..`, and must not contain `\`, `:` or NUL. So `/etc/passwd`, `../x`,
`a/./b`, `a//b`, `a/`, `C:/Windows` and `\\server\share` are all rejected.
Everything else, including spaces, Unicode, combining marks and U+FEFF, is kept
exactly; no trimming, case folding, Unicode normalization or host
interpretation happens, and there is no implicit current directory.
`format` joins components with `/` and signals an `Error` for a component it
cannot represent. For representable values, `Paths.parse(Paths.format(path))
== path` and `Paths.format(Paths.parse(text)) == text`.

**Opaque components.** A component built with `child` may contain `/`, `\`,
`:` or NUL; it is still one component. `components`, `name`, `parent` and
`join` never split it; only `format` refuses it, because portable text could
not represent it unambiguously. Host-native path conversion (drive letters,
UNC prefixes, platform separators) is not provided.

**Two different "parents".** `Paths.parent(path)` computes the containing
Path. `path.parent()` is ordinary object reflection and answers the `Path`
prototype that the value delegates to.

Rejecting an untrusted archive entry name before using it:

```protos
Paths: import("std:io/paths")

safeEntry: (text) => {
    Error.handle(() => { Paths.parse(text) }, (error) => { null })
}

safeEntry("docs/readme.txt")   // a two-component Path
safeEntry("docs/../../etc")    // null: `..` is rejected
```

Example: [`library-paths.protos`](../../../protos/examples/paths/library-paths.protos).

## File and tree operations: `std:io/files`

```protos
Files: import("std:io/files")
```

| Operation | Future of |
|---|---|
| `Files.readAllBytes(filesystem, path)` | fresh Bytes with the complete contents |
| `Files.writeAllBytes(filesystem, path, bytes)` | `filesystem`; creates or truncates, writing a snapshot of `bytes` |
| `Files.readAllText(filesystem, path, encoding)` | the contents decoded after the whole file was read |
| `Files.writeAllText(filesystem, path, text, encoding)` | `filesystem` |

- **Authority is explicit.** `filesystem` is a granted Filesystem capability
  (for example from `--allow-filesystem=<dir>`); `path` is resolved inside it.
- **Encodings are explicit.** Pass `Encoding.UTF8` or another Encoding; nothing
  is guessed.
- **Encoding happens first.** `writeAllText` encodes synchronously and signals
  an encoding failure before any filesystem effect.
- **Cleanup is owned by the helper.** Each operation opens and always closes its
  file; a failed write is not retried.
- **Observe the Future.** Call `.value()` before depending on the result.

```protos
path: Path.relative().child("notes.txt")
Files.writeAllText(filesystem, path, "hello", Encoding.UTF8).value()
Files.readAllText(filesystem, path, Encoding.UTF8).value()   // "hello"
```

See [`12-system-resources/02-filesystem-text-roundtrip.protos`](../../../protos/tutorials/12-system-resources/02-filesystem-text-roundtrip.protos)
and [`examples/filesystem/cli-confined-data.protos`](../../../protos/examples/filesystem/cli-confined-data.protos).

### Bounded loading

Use `Files.readBoundedBytes(fs, path, maxBytes)` when loading must have an
explicit maximum number of encoded octets. The bound is a required
nonnegative exact Integer. Unlike reading the entire file and checking its
size afterwards, this operation reads sequential bounded chunks and at most
one extra octet to detect excess content. Empty content fits a zero bound;
exactly the bound fits too, after EOF is observed. Excess content fails with
`IOError` without returning partial Bytes. The helper always closes its File.

```protos
notes: Path.relative().child("notes.txt")
bytes: Files.readBoundedBytes(filesystem, notes, 4096).value()
text: Encoding.UTF8.decode(bytes)
```

This needs the capability provider's strict existing-regular-file read
guarantees: final and intermediate links are refused, and unsupported
providers fail closed without an ordinary-open fallback. It needs no mutation
authority. Not every Filesystem provider supports bounded reads.

Use `Files.metadata(filesystem, notes).value()` separately when you need to
recognize a potentially new file: only proven absence returns `null`. A
failed bounded read must never be treated as absence. Metadata and reading
are separate observations, and bounded reading promises no stable content
snapshot under concurrent external modification. Decoding remains explicit;
the limit measures octets, not String scalar count.

### Confined file and tree operations

These operations need more than the Core Filesystem surface: no-follow
metadata, strict reads, exclusive creation and confined removal. The
`--allow-filesystem` grant provides all of them in both its portable and its
reinforced mode (the portable provider under its host-controlled namespace
preconditions); a host-provisioned captured
Filesystem provides observations and strict reads, as may a host-authorized
live read-only provider. Providers without the required guarantee refuse with
`IOError` before any effect instead of falling back to something weaker.

| Operation | Future of |
|---|---|
| `Files.readBoundedBytes(fs, path, maxBytes)` | fresh Bytes containing the complete existing regular file within the explicit inclusive octet limit |
| `Files.metadata(fs, path)` | frozen `{ kind, size, modifiedEpochNanoseconds, accessedEpochNanoseconds, permissions }`, or `null` when proven absent |
| `Files.exists` / `isFile` / `isDirectory` / `isLink(fs, path)` | canonical Boolean from one metadata observation |
| `Files.createDirectory(fs, path, existOk: false)` | `fs`; creates exactly one directory |
| `Files.createDirectories(fs, path)` | `fs`; creates every missing prefix |
| `Files.writeNewBytes(fs, path, bytes)` / `writeNewText(fs, path, text, encoding)` | `fs`; the file must not exist |
| `Files.setPermissions(fs, path, permissions)` | `fs`; sets the nine permission bits, from `0` to `0o777` |
| `Files.moveNew(fs, source, target)` | `fs`; the target must not exist |
| `Files.copy(sourceFs, source, targetFs, target, maxBytes: null, keepPermissions: false)` | exact Integer bytes copied into a new file |
| `Files.copyTree(sourceFs, source, targetFs, target, maxDepth: 256, maxEntries: 1000000, maxBytes: null, keepPermissions: false)` | `targetFs`; plans first, never merges |
| `Files.removeTree(fs, path, maxDepth: 256, maxEntries: 1000000)` | `fs`; children before directories |
| `Files.walk(fs, root, visit, maxDepth: 256, maxEntries: 1000000)` | `fs`; `visit(path, kind)` answers `true` or `false` |
| `Files.glob(fs, root, pattern, maxDepth: 256, maxEntries: 1000000)` | fresh Array of matching descendant Paths |
| `Files.createTemporaryFile(fs, parent, entropy, prefix: "tmp-", suffix: "")` | frozen `{ path, file }`; caller owns the live File |
| `Files.createTemporaryDirectory(fs, parent, entropy, prefix: "tmp-", suffix: "")` | generated Path |
| `Files.setTimes(file, accessedEpochNanoseconds, modifiedEpochNanoseconds)` | exact supplied writable File |

The complete `std:io/files` surface has 25 operations; `std:io/paths` has eight.

- **Links are entries, not detours.** `metadata` describes a link itself;
  traversal never follows one; a link to a directory is not a directory.
- **Absence is proven, never guessed.** `metadata` answers `null` only for a
  missing final name; a file used as a directory, a link in the Path or a
  permission refusal fail with `IOError`.
- **Exclusive means exclusive.** `createDirectory`, `writeNew*`, `copy`,
  `copyTree` and `moveNew` never replace, merge or overwrite an existing entry.
- **Budgets fail, they do not truncate.** Exceeding `maxDepth`, `maxEntries`
  or `maxBytes` fails the Future with `IOError`.
- **Glob is small and literal.** `*` and `?` match Unicode scalars inside one
  component, a whole `**` component matches any number of components; `[`,
  `]` and leading dots are ordinary characters.
- **Not atomic.** Completed steps stay after a failure or cancellation; there
  is no rollback, retry, snapshot or alias detection.

```protos
site: Paths.parse("site/pages")
Files.createDirectories(filesystem, site).value()
Files.writeNewText(filesystem, Paths.join(site, Paths.parse("index.html")), "<h1>Home</h1>", Encoding.UTF8).value()
Files.copyTree(filesystem, Paths.parse("site"), filesystem, Paths.parse("backup")).value()
Files.glob(filesystem, Paths.parse("backup"), "**/*.html").value()   // [backup/pages/index.html]
```

Example: [`examples/filesystem/library-files.protos`](../../../protos/examples/filesystem/library-files.protos).

### Permissions and moving to a new name

`Files.metadata(fs, path)` reports `permissions` as an Integer, so octal
literals read naturally. It is `null` for links and other special entries, in
captured Filesystems, and on systems without POSIX permissions, such as Windows.

```protos
script: Paths.parse("build/run.sh")
Files.setPermissions(filesystem, script, 0o755).value()
Files.metadata(filesystem, script).value().permissions == 0o755   // true
```

`setPermissions` sets exactly the bits you pass: the umask does not apply, and
set-user-ID, set-group-ID and sticky bits are cleared. It never follows a link.
Where there are no permissions to change, it fails with `IOError`.

`copy` and `copyTree` create files with the default permissions. With
`keepPermissions: true`, the new entries get the permissions of their source.
Until its content is complete, each new entry is accessible to its owner only.
Times, owner and access-control lists are not copied.

`moveNew` publishes a finished file or directory under a name that must not
exist:

```protos
Files.moveNew(filesystem, Paths.parse("build"), Paths.parse("release")).value()
```

Use `filesystem.replace(source, target)` when replacing the target is what you
want. `moveNew` never replaces an entry that already existed, but it is not one
single step. It first claims the name with an empty entry and then replaces that
claim atomically. Therefore:

- another program can see an empty `release` for a moment, so do not treat the
  existence of the target as "finished";
- a forced termination can leave the empty claim;
- text that another program writes into a claimed file is lost.

A move to another device fails with `IOError`; nothing is copied instead. Moving
a directory is expected to fail on Windows.

### Temporary resources and explicit timestamps

Temporary creation also requires an explicit Entropy capability, supplied to
the initial RootActor with `--allow-entropy`. Each name contains exactly 128
random bits: 16 bytes encoded as 32 lowercase hexadecimal characters, between
the prefix and suffix. Both fragments must form one portable component with
those characters; slash, backslash, colon and NUL are refused before entropy
is consumed. Empty fragments are valid. One exclusive creation is attempted:
a collision fails without overwriting or retrying. Parents must already exist.

```protos
staged: Files.createTemporaryFile(filesystem, Path.relative(), entropy, suffix: ".part").value()
(() => {
    staged.file.write(Encoding.UTF8.encode("staged data")).value()
    Files.setTimes(staged.file, 1000000000000000000, 1000000001000000000).value()
}).ensure(() => { staged.file.close().value() })
filesystem.remove(staged.path).value()
```

The caller owns the returned File and explicit removal; nothing is deleted
automatically. On systems with POSIX permissions the entry is private from its
creation: at most `0o600` for a file and `0o700` for a directory. A temporary
file **keeps `0o600` when you move it into place**. If other users must read the
result, call `Files.setPermissions` first:

```protos
staged: Files.createTemporaryFile(filesystem, Path.relative(), entropy).value()
(() => {
    staged.file.write(Encoding.UTF8.encode("report")).value()
}).ensure(() => { staged.file.close().value() })
Files.setPermissions(filesystem, staged.path, 0o644).value()
filesystem.replace(staged.path, Paths.parse("report.txt")).value()
```

Before publication the helper
retains and observes its exact acquisition Future, closing even a late File
after cancellation; it never deletes the generated pathname as compensation.

`setTimes` accepts two exact Integer epoch nanosecond values, including
negative values and values larger than signed 64-bit nanoseconds. It decomposes
them using exact Integer arithmetic and checks native seconds representability;
it never converts through Float or uses an implicit Clock or current time.
The operation shares the File queue and commitment rules, preserves its cursor
and follows the selected descriptor even after rename or pathname replacement.
Optional provider support and writable File authority are both required.
Linux verifies exact readback of both timestamps on that descriptor; clamping
or coarser precision fails with `IOError`. A failure after commitment may leave
changed timestamps: there is no restoration or retry. No public Core selector
is added.

### Safe byte publication

`Files.publishBytes(fs, path, entropy, expectedBytes, newBytes, maxBytes)`
requires a genuine writable Filesystem and explicit Entropy. It synchronously
validates arguments and independently snapshots both Bytes values. It returns a
fresh frozen receipt with `completion` and `outcome()`, rather than a Future.
Invalid arguments signal `InvalidIOArgument` before returning a receipt.

Ordinary Filesystem authority alone does not enable publication. The initial
provider is the reinforced Linux backend with explicit host assurance for this
exact grant. Embedders use
`FilesystemGrant.directoryWithOrdinaryAccessProfile(root)` only after establishing
ordinary POSIX access conditions: no relevant ACL/default ACL/security metadata,
stable access profile and protected stage and parent bindings throughout
publication and cleanup. This is a host assertion, not runtime detection.
Standalone applications obtain the same assured grant from the launcher with
`--assure-filesystem-ordinary-access-profile`, the launch equivalent of that
factory. It is accepted only together with `--allow-filesystem=<dir>` and an
explicit `--filesystem-mode=reinforced`, carries exactly the same host
obligations, and grants no Entropy, which still comes only from the independent
`--allow-entropy`:

```sh
protos \
    --allow-filesystem=./publication-demo \
    --filesystem-mode=reinforced \
    --assure-filesystem-ordinary-access-profile \
    --allow-entropy \
    protos/examples/filesystem/safe-publication.protos
```

The ordinary directory factory, the portable factory, the portable CLI mode
(default or explicit) and the reinforced CLI mode without that option do not
assert it, so publication over them is refused before any Entropy is requested
or any Filesystem effect happens. See the
[CLI guide](../tools/cli.md#safe-publication-assurance---assure-filesystem-ordinary-access-profile)
for placement and diagnostics.

With an assured host-provisioned `fs` and genuine `entropy`:

```protos
receipt: Files.publishBytes(fs, path, entropy, expectedBytes, newBytes, 1048576)
receipt.completion.value()
observed: receipt.outcome()
```

Null expected Bytes means exclusive creation; non-null means exact byte conflict
checking before atomic replacement. Existing targets must be writable regular
single-link files with ordinary modes and matching owner/group. Unsupported
profiles fail closed. Private staging is synced and closed before publication;
replacement preserves the verified mode. There are no retries, rollback, CAS or
crash-durable namespace promises.

Always inspect the outcome after completion, including after an Error or
cancellation: `published` may be true even when completion was cancelled.
`stagingPath` reports possible retained staging and `cleanupError` the first
cleanup failure. Cleanup never removes the destination; forced termination can
prevent cleanup and outcome observation.

## Files outside the launch directory: `hostPaths`

A program started from the command line receives a `hostPaths` slot in its
initial module (or select it with `--allow-host-paths`). It turns an ordinary
path of your system into the two values that `std:io/files` needs:

```text
source: hostPaths.locate("../reports/june.csv").value()
Files.readAllText(source.filesystem, source.path, Encoding.UTF8).value()
```

- `source.filesystem` can read and write the **whole directory** that contains the
  file, not only the file. Pass it only to code that may use that directory.
- Relative text starts at the directory where you started `protos`. `~`, variables
  and wildcards are not expanded.
- The parent directory must exist. The file may be absent, so you can locate it
  and then create it. `locate` itself creates nothing.
- A final link is not followed, and `std:io/files` does not open links. Pass
  `followLink: true` to locate its target.
- `/`, `..` and any text that ends with `/` denote a directory: the Filesystem is
  that directory and `path` is empty. To name a new directory, as in the target of
  `copyTree`, write it without the final `/`.
- Invalid text fails with `InvalidIOArgument`; a missing parent, with `IOError`.

Do not select pseudo filesystems such as `/proc`. Paths on Windows and macOS have
not been verified yet.

`hostPaths.resolve(text)` answers the absolute path as text, with every link
resolved. Use it for messages and for the arguments of other programs:

```text
hostPaths.resolve("../reports/june.csv").value()   // "/home/ana/reports/june.csv"
```

It creates nothing, and the entry may be missing: the missing names are added at the
end. A `..` after a missing name fails with `InvalidIOArgument`, and a loop of links,
with `IOError`. The answer describes that moment only, so do not use it as a check
before opening a file.

### Whole files by path: `std:io/host_files`

When you only need to read or write a whole file, `std:io/host_files` does both steps
in one call. Each function answers a Future:

```text
HostFiles: import("std:io/host_files")

HostFiles.createDirectories(hostPaths, "reports/2026").value()
HostFiles.writeText(hostPaths, "reports/2026/june.txt", "done", Encoding.UTF8).value()
text: HostFiles.readText(hostPaths, "reports/2026/june.txt", Encoding.UTF8).value()
```

| Operation | Answers |
|---|---|
| `readText(hostPaths, text, encoding, followLink: false)` | The decoded contents |
| `readBytes(hostPaths, text, followLink: false)` | The contents as Bytes |
| `writeText(hostPaths, text, content, encoding)` | `null` |
| `writeBytes(hostPaths, text, bytes)` | `null` |
| `createDirectories(hostPaths, text)` | `null` |

- Writing creates the file or replaces its contents in place. It is not atomic: use
  [safe publication](#safe-byte-publication) when a reader must never see half a file.
- Writing does not create directories. `createDirectories` creates every missing one
  and accepts the existing ones.
- A final link is read only with `followLink: true`, and is never written through.
- For listing, copying, removing or other operations, use `hostPaths.locate` with
  `std:io/files`.

Lesson: [files by path](../../../protos/tutorials/12-system-resources/14-host-files.protos).

Example: [`examples/filesystem/host-paths.protos`](../../../protos/examples/filesystem/host-paths.protos).

## Process text streams: `std:io/process_streams`

```protos
ProcessStreams: import("std:io/process_streams")
```

| Operation | Result |
|---|---|
| `ProcessStreams.stdinReader(process)` | fresh **borrowing** TextReader over `process.stdin()` with `process.stdinEncoding()` |
| `ProcessStreams.stdoutWriter(process)` | fresh borrowing TextWriter over `process.stdout()` with `process.stdoutEncoding()` |
| `ProcessStreams.stderrWriter(process)` | fresh borrowing TextWriter over `process.stderr()` with `process.stderrEncoding()` |

The wrappers use the Process's associated encodings and borrow its streams:
closing a wrapper closes only the wrapper, so later Process output remains
available. Writes answer Futures; observe them to keep ordering and to see
failures.

```protos
out: ProcessStreams.stdoutWriter(process)
out.writeLine("ready").value()
out.close().value()
```

This is how authority-dependent learning material in this repository reports
results without the CLI-only `print` convenience; see
[`12-system-resources/01-process-stream-output.protos`](../../../protos/tutorials/12-system-resources/01-process-stream-output.protos).

## Buffered bytes: `std:io/buffered_reader` and `std:io/buffered_writer`

```protos
BufferedReader: import("std:io/buffered_reader").BufferedReader
BufferedWriter: import("std:io/buffered_writer").BufferedWriter
```

Each module publishes one canonical frozen factory provided by the runtime:

- `BufferedReader(source)` borrows a ByteReadable source and may read ahead.
  `BufferedReader.owning(source)` also closes the source when the wrapper is
  closed.
- `BufferedWriter(target)` borrows a ByteWritable target. A successful
  `write()` may only mean the bytes were copied into the wrapper's buffer;
  `flush()` propagates them to the target. `BufferedWriter.owning(target)` owns
  the target.

Ownership is fixed at construction and never enlarges authority. Invalid
underlying arguments fail synchronously before any wrapper or I/O exists.
Close the outermost layer you own, and flush a writer before relying on the
data having reached its target. Successful writes or flushes do not imply
durability; file durability is `sync()` on the File.

Example: [`examples/io/buffered-bytes.protos`](../../../protos/examples/io/buffered-bytes.protos).

## External commands and byte pipelines: `std:io/commands`

`std:io/commands` runs external programs, alone or as a pipeline, over the
[execution grant](../11-process-io-filesystems-and-authority.md#external-os-execution-is-a-separate-authority).
It is ordinary library code over `execution.start`: it adds no authority, no
shell and no new runtime facility.

```protos
Commands.command(executable, arguments, environment, workingDirectory)
Commands.run(execution, commands, stdin, stdout, stderr)
run.wait()
run.stop()
Commands.capture(execution, command, input: null)
Commands.environment(environment)
```

Every argument is required except `input`; there are no overloads.

`command` checks types and copies the data; native admission happens when the
command is launched. An empty executable or working-directory String, or an
environment name that is empty or contains `=`, fails that launch with
`InvalidIOArgument`. See [external execution](../11-process-io-filesystems-and-authority.md#external-os-execution-is-a-separate-authority).

### The short form: one program and its output

```protos
command: Commands.command(
    "git", ["rev-parse", "HEAD"], Commands.environment(process.environment()), null
)
result: Commands.capture(execution, command).value()
if(result.status.exitCode() == 0) {
    print(Encoding.UTF8.decode(result.output))
}
```

`capture` runs one command and answers a Future of a frozen record: `status`, and the
complete Bytes of `output` (stdout) and `errors` (stderr). `input` gives the program
some Bytes on its stdin.

- A nonzero exit code or an end by signal is a result, so check `status`. After an end
  by signal, `exitCode()` is `null`.
- The Future fails when the program cannot start or when a transfer fails, for example
  because the program ended without reading all of its `input`.
- Cancelling the Future stops the program.
- Bytes are never decoded for you, and all the output stays in memory. For large output,
  use `run`.

`environment` copies `process.environment()` into an open Map that you can change. The
child receives nothing that you do not pass.

### Reusable, immutable descriptions

```protos
Commands: import("std:io/commands")

environment: Map()
environment["LC_ALL"] = "C"
sort: Commands.command("/usr/bin/sort", ["-r"], environment, null)
```

`command` validates and copies its arguments and answers a fresh frozen record
with exactly `executable`, `arguments`, `environment` and `workingDirectory`.
The Array and Map you passed are copied, not frozen, so you can keep changing
them without affecting the description. The executable is used as written:
there is no shell, no command-string splitting, no quoting, globbing or
`$VARIABLE` expansion. The environment Map is the **complete** environment of
the child; an empty Map means an empty environment, and nothing is inherited.
To pass entries through, start from `Commands.environment(process.environment())`.
`workingDirectory` is `null` for the grant's default directory.

A description is only data. It carries no authority and can be reused by any
number of runs, including concurrent ones. Problems that only the operating
system can judge (a NUL inside an argument, an unknown program, a missing
directory) are reported when a run starts that command, as a `"launch"` failure.

### Running one command

```protos
echo: Commands.command("/bin/echo", ["hello"], Map(), null)
run: Commands.run(execution, [echo], null, process.stdout(), [process.stderr()])
result: run.wait().value()
```

The authority is the `execution` argument. Importing the module gives you no
grant, and the module never finds one on its own; only the initial RootActor
module of a program started with `--allow-execution` (or an Actor it delegated
the grant to) has one to pass.

### Pipelines and routes

```protos
cat: Commands.command("/bin/cat", [], Map(), null)
gzip: Commands.command("/usr/bin/gzip", ["-c"], Map(), null)

run: Commands.run(execution, [cat, gzip], input, output, [null, errors])
```

Stage `i`'s stdout feeds stage `i + 1`'s stdin. Stages start one at a time from
the last to the first, and each connection begins as soon as both of its
children exist. The routes carry raw Bytes:

| Argument | Type | `null` means |
|---|---|---|
| `stdin` | `ByteReadable` | the first child gets EOF immediately |
| `stdout` | `ByteWritable` | the last stage's output is drained and discarded |
| `stderr` | `Array`, one entry per command | that stage's stderr is drained and discarded |

Every route keeps exactly one read or write in flight and forwards the exact
Bytes it read, so memory per route is bounded by one chunk and a slow consumer
slows the producer instead of growing a buffer. Nothing is decoded. A
`TextReader` or `TextWriter` is not a byte endpoint and cannot be passed as a
route: keep text encoding and decoding at an explicit boundary of your
application, for example by decoding the Bytes a conforming byte sink
collected, or by writing a small `ByteWritable` that forwards decoded text to a
`TextWriter` you own.
stderr is never merged into stdout; you can still pass the same writer for
several routes, and each route then writes its own bytes in order.

### Borrowed endpoints

The `stdin`, `stdout` and `stderr` endpoints you pass are **borrowed**. The run
reads and writes them but never closes, flushes or shuts them down, and it does
not touch them at all until it starts. The children's own endpoints belong to
the run, which closes them at EOF or when it stops. A `null` from your `stdin`
ends the input for that run even if your reader could produce more later.

### Waiting and the result

`run.wait()` answers a **fresh** Future every time. Cancelling one of them stops
only that observation: the run, the children and other observers continue.
Every successful observation answers the same frozen result:

| Slot | Content |
|---|---|
| `started` | Array of Booleans: whether each stage's child was started |
| `statuses` | Array of `ExitStatus` values, or `null` for a stage without a verified status |
| `failures` | Array of `{stage, phase, stream, error}` records |
| `cancelledOperations` | Array of `{stage, phase, stream, operation}` records |
| `error` | the first failure's Error, or `null` |
| `stopped` | whether the run was stopped |
| `success` | every stage started and exited normally with code 0, nothing failed or was cancelled, and the run was not stopped |

`phase` is `"launch"`, `"transfer"`, `"wait"`, `"terminate"` or `"close"`;
`stream` is `null`, `"stdin"`, `"stdout"` or `"stderr"`. Records are always in
the same order (phase, then stage, then stream, then the order the run issued
them), regardless of which problem happened first, and each Error is the exact
object the operation failed with.

A **nonzero exit** or a **signal** is data in `statuses`, not a failure:
`success` is `false`, but nothing stops. A failure, by contrast, stops the run.
When a downstream program exits early (for example `head`), the next write to
its stdin fails with an ordinary `IOError`, recorded as a `"transfer"` failure;
there is no shell-style `pipefail` and no guessing about `SIGPIPE`.

Each required operation is watched on its own: a failed exit observation, a
failed close or a failed transfer stops the run at once, even while another
route is still waiting. A failed Future carrying a `Cancelled` Error is a
failure with that exact Error, not a cancellation. A value that breaks the
byte protocol (an endpoint operation that does not return a Future, or a read
answering something other than nonempty Bytes within the requested size) is
not an operation failure: like any other unexpected Error, it stops the run
and the Future from `wait()` fails with that exact Error.

A child's **exit is not EOF**: output written before the exit is still read, and
a descendant that inherited a pipe can keep a run waiting. A run publishes its
result only after every route ended, every child endpoint was closed and every
exit was observed.

### Stopping

`run.stop()` returns the same run immediately. It never waits; it cancels pending
starts and transfers, asks every started child to terminate, and closes the
run's child endpoints, all before awaiting any of them. Calling it again, or
after the result was published, does nothing. A stop may terminate a child
before it would have exited by itself, and a failed or stopped pipeline does not
promise to deliver every byte a child wrote before the cleanup. An early-closing
consumer races with the upstream writes, so repeated runs can report different
outcomes; the record order is deterministic only for the outcomes actually
observed. A child whose start had already
committed is still cleaned up. Stopping is a request: it does not promise that
a child or its descendants exit, or that the run completes by any deadline.

If the Task that started a run is cancelled, the run is cleaned up the same way
during the cancellation and its Futures end `cancelled`; there is no result.
That cleanup watches pending operations through fresh continuations; if the
Actor terminates meanwhile, their cancellation does not mean the operation
itself was cancelled, and nothing is invented about it.
Children that cannot be reclaimed in time stay under the Process custody
described in the
[execution chapter](../11-process-io-filesystems-and-authority.md#external-os-execution-is-a-separate-authority).

### Platform limits

Verified exit statuses come from the execution backend. The CLI host on Linux
reports them; an embedder-supplied process provider cannot be verified, so every
wait fails with `IOError` there and appears as a `"wait"` failure. Filesystem
confinement never sandboxes an external program.

Examples: [`external-command.protos`](../../../protos/examples/io/external-command.protos),
[`byte-pipeline.protos`](../../../protos/examples/io/byte-pipeline.protos) and the
[external commands lesson](../../../protos/tutorials/12-system-resources/09-external-commands.protos)
(all need `--allow-execution`). The
[`save-output` script](../../../protos/examples/scripts/save-output.protos) captures the
output of any program and saves it in a file.

## Composing layers

A typical text pipeline chains explicit layers, each with a clear owner:

```text
granted File (byte endpoint)
  -> BufferedReader / BufferedWriter (optional byte buffering)
     -> TextReader(source, encoding) / TextWriter(target, encoding)
        -> std:json/json, std:csv/csv or std:xml/xml adapters (borrowing)
```

The structured-data adapters ([JSON](json.md), [CSV](csv.md),
[XML](xml.md)) borrow the text layer and never close it; your program closes
what it opened, typically in `ensure`.

## Learn more

- [Process I/O, filesystems and authority](../11-process-io-filesystems-and-authority.md)
- [Command line authority flags](../tools/cli.md)
- [`COMMANDS.md`](../../../spec/io/COMMANDS.md) for the normative command and pipeline contract
- [`FILESYSTEM.md` §20.2.1](../../../spec/io/FILESYSTEM.md#2021-standard-library-path-utilities-stdiopaths-d276-l2-r1) for the normative `std:io/paths` contract
