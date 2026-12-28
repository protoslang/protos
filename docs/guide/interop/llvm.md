# LLVM IR, object files and loaded code (`std:llvm`)

`std:llvm` describes LLVM IR with ordinary objects, asks LLVM to verify it, and
compiles it to an object file that a C linker accepts, or runs it in the process.
Use it to write the code
generator of a compiler in Protos.

The normative contract is
[`spec/semantics/LLVM.md`](../../../spec/semantics/LLVM.md); it wins over this
guide.

## What you need

Importing the module and describing IR need nothing: no LLVM and no grant.

`version()`, `verify()`, `compileObject()` and `load()` call LLVM. They need Linux x86-64,
an LLVM **23.1** shared library and the host's permission to load it:

```sh
protos --allow-library llvm=/path/to/libLLVM.so.23.1 program.protos
```

On the portable JVM, add `--foreign-provider-path <protos-ffm-provider.jar>`; see
[the FFM provider](ffm-provider.md). Protos does not include LLVM.
These operations run only in the RootActor.

## A first function

```js
LLVM: import("std:llvm")

module: LLVM.module("math")
add: module.function("add", LLVM.i32, Array(LLVM.i32, LLVM.i32))
entry: add.block("entry")
sum: entry.add(add.parameter(0), add.parameter(1))
entry.ret(sum)

print(module.text())
```

```llvm
source_filename = "math"

define i32 @"add"(i32 %0, i32 %1) {
"entry":
  %2 = add i32 %0, %1
  ret i32 %2
}
```

A module holds functions, a function holds blocks, and each operation of a block
adds one instruction and answers its value. A function without blocks declares
one that is defined elsewhere, such as a C function.

## Types and constants

The types are `i1`, `i8`, `i16`, `i32`, `i64`, `f32`, `f64`, `pointer`, and
`void` for a function without a result. LLVM integers have no sign: the
instruction decides, as in `sdiv` and `udiv`.

```js
LLVM.constant(LLVM.i8, 255)        // the same constant as -1
LLVM.constant(LLVM.i1, true)
LLVM.constant(LLVM.f64, 2.5)
LLVM.constant(LLVM.pointer, null)
```

Operands always have the exact type: there is no implicit conversion. Use
`convert("sext", value, LLVM.i64)` and the other LLVM conversions.

## Branches, loops and memory

`br(block)` and `condBr(condition, whenTrue, whenFalse)` join blocks. A value is
defined once, so a variable that changes lives in memory: reserve it with
`alloca`, and use `load` and `store`. Reserve it in the entry block, because an
`alloca` inside a loop takes more stack in each turn. The example
[`object-file.protos`](../../../protos/examples/llvm/object-file.protos) builds a
complete loop.

`offset(pointer, bytes)` moves a pointer by a number of bytes given as an `i64`
value. Compute the offsets of fields and elements yourself.

## Object files

```js
Files: import("std:io/files")
Paths: import("std:io/paths")

object: LLVM.compileObject(module)
Files.writeAllBytes(filesystem, Paths.parse("math.o"), object).value()
```

```c
#include <stdio.h>
int add(int a, int b);
int main(void) { printf("%d\n", add(40, 2)); }
```

```sh
cc main.c math.o -o main && ./main
```

`verify` and `compileObject` also take a String of LLVM IR. Use it for anything
that this module cannot describe yet, such as structures, global variables or
`phi`.

## Run the code

`load` compiles a module and keeps its code in the process. `code.function`
answers an ordinary Closure that calls one of its functions:

```js
code: LLVM.load(module)
sum: code.function(add)
print(sum(40, 2))       // 42
code.close()
```

**`load` lets IR run, not only compile.** The code has every right of the
process: it can read its memory, call C and end it. Load only code you trust.

| LLVM type | Argument | Result |
|---|---|---|
| `i1` | Boolean | Boolean |
| `i8`, `i16`, `i32`, `i64` | Integer that fits, signed or unsigned | signed Integer |
| `f32`, `f64` | Float | Float |
| `void` | — | `null` |

Nothing is converted, so `sum(1.5, 2)` is an ordinary Error. Functions with
`pointer` arguments or results cannot be requested, but compiled functions can
use them among themselves.

**IR text.** `load` also takes a String. Describe the function to call with a
declaration, which only states its name and types:

```js
names: LLVM.module("names")
next: code.function(names.function("next", LLVM.i64, Array()))
```

Wrong types there can corrupt memory. The function must use the default C
convention without `signext` or `zeroext` parameters. Clang writes those for
`bool`, `char` and `short`: add to the IR another function that calls it.

**Lifetime.** Global variables keep their values between calls, and each `load`
has its own. The code and its memory live until `close()`, even if nothing uses
them, so close what you no longer need. Every request to `code.function` compiles
a small entry: keep the Closure instead of asking again. After `close()`, its
Closures signal an ordinary Error. Before closing, make sure that no thread runs
the code and that C keeps no pointer to it.

**Limits.**

- The code can call the functions that the C library and `libm` export. A
  missing function makes `load` fail, and LLVM writes its name to standard error.
- `thread_local` variables are rejected. Global constructors and `atexit`
  functions do not run.
- LLVM reserves a few names, such as `atexit` and `__dso_handle`: a source that
  defines them is rejected.
- A call blocks the program and cannot be cancelled. A fault in the code can end
  the process.

## Errors

A wrong description, such as operands of different types or an instruction after
the end of a block, signals an ordinary Error at that operation and changes
nothing. What only LLVM can check is reported by `verify`, `compileObject` and `load`:

```js
LLVM.LLVMError.handle(() => LLVM.verify(module), (failure) => {
    print(failure.operation)       // "verify"
    print(failure.diagnostic)      // LLVM's explanation
})
```

`operation` is `"version"`, `"parse"`, `"verify"`, `"target"`, `"emit"`,
`"load"` (LLVM did not accept the code) or `"link"` (a name is missing).

A missing permission or library is a `ForeignError`, as in
[`std:ffi`](../library/ffi.md).

LLVM runs inside the Protos process. Text that makes LLVM itself fail can end
the process, so do not compile IR from a source you do not trust.

## Learn more

- Tutorials:
  [describing IR](../../../protos/tutorials/22-llvm/01-describing-ir.protos),
  [object files](../../../protos/tutorials/22-llvm/02-object-files.protos),
  [running code](../../../protos/tutorials/22-llvm/03-running-code.protos).
- Examples:
  [a loop compiled to `sum.o`](../../../protos/examples/llvm/object-file.protos),
  [a formula compiled and called](../../../protos/examples/llvm/run-formula.protos).
