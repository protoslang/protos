# Protos LLVM v0.1

Language version: 0.1
Status: Draft
Last updated: 2026-12-28

This document is the single normative owner of the ordinary Standard Library
MODULE `std:llvm` (D326-A): a description of LLVM IR with ordinary objects, its
verification, and its compilation to object files.

The MODULE adds no Core type, no Prelude binding, no syntax, no Task and no
authority. Existing contracts are not redefined here: library authorization,
RootActor-only native authority and `ForeignError` ([FFI](FFI.md)), imports
([Modules](MODULES.md)), Errors ([Errors](ERRORS.md)), and Integer, Float,
String, Array and Bytes values
([Values and collections](VALUES_AND_COLLECTIONS.md)). The LLVM Language
Reference of the supported release owns the meaning of the IR itself.

---

## 1. Module surface

```js
LLVM: import("std:llvm")
```

The public slots are exactly:

- the types `void`, `i1`, `i8`, `i16`, `i32`, `i64`, `f32`, `f64` and `pointer`;
- the description operations `constant` and `module`;
- the native operations `version`, `verify` and `compileObject`;
- the prototype `LLVMError`.

Importing the MODULE loads no library, needs no grant and is permitted in every
Actor. So are the types and the description operations, which are ordinary
Protos code. Only a native operation (§6) acquires `ffi:llvm`.

Unless a rule states otherwise, an invalid argument or receiver signals an
ordinary Error before the operation has any effect. An operation therefore
never leaves a partial instruction, block or function.

## 2. Types and constants

The types correspond to LLVM's `void`, `i1`, `i8`, `i16`, `i32`, `i64`,
`float`, `double` and `ptr`. They are frozen and are compared by identity.
`void` is only the result type of a function that answers nothing; every other
use of it is invalid.

`constant(type, value)` answers a value that every function can use:

| Type | `value` |
| --- | --- |
| `i1` | a Boolean |
| `i8`, `i16`, `i32`, `i64` | an Integer *v* with −2^(n−1) ≤ *v* < 2^n for the width *n*; two Integers with the same n-bit pattern are the same constant |
| `f32`, `f64` | a Float; NaN is a quiet NaN, and the sign of zero is kept |
| `pointer` | `null` |

There is no numeric coercion. For `f32`, LLVM converts the exact Float value to
the type when it reads the IR.

## 3. Modules and functions

`module(name)` answers a new module without functions. `name` is a String
without NUL.

`module.function(name, result, parameters)` answers a new function with external
linkage, where `result` is a type and `parameters` is an Array of types other
than `void`. A function without blocks is a declaration of a function defined
elsewhere. A name already used in the module is an Error.

`function.parameter(index)` answers the parameter value at `index`, from zero.

`function.block(name)` answers a new block at the end of the function. The
first block is its entry. A name already used in the function is an Error.

Function and block names are nonempty Strings without NUL; every other
character is kept exactly.

`module.text()` answers a String with the complete IR of the module, functions
and blocks in creation order. Equal sequences of description operations answer
equal text. The module can still grow afterwards.

## 4. Instructions

Each operation of a block adds one instruction at its end and answers the new
value, or `null` when the instruction has none. Operands are constants or values
of the same function.

| Operations | Operands and result |
| --- | --- |
| `add sub mul sdiv udiv srem urem and or xor shl lshr ashr` `(left, right)` | two values of one integer type; that type |
| `fadd fsub fmul fdiv` `(left, right)` | two values of one floating-point type; that type |
| `icmp(predicate, left, right)` | two values of one integer type or two pointers; `i1` |
| `fcmp(predicate, left, right)` | two values of one floating-point type; `i1` |
| `convert(operation, value, type)` | see below; `type` |
| `alloca(type)` | a type; `pointer` |
| `load(type, pointer)` | a type and a pointer; that type |
| `store(value, pointer)` | a value and a pointer; `null` |
| `offset(pointer, bytes)` | a pointer and an `i64` value counting bytes; `pointer` |
| `call(function, arguments)` | a function of the same module and an Array of values with exactly its parameter types; its result type, or `null` for `void` |

Predicates are Strings with LLVM's names: `eq ne ugt uge ult ule sgt sge slt
sle` for `icmp`, and `false oeq ogt oge olt ole one ord ueq ugt uge ult ule une
uno true` for `fcmp`.

`convert` takes the String name of an LLVM conversion:

| Operation | From | To |
| --- | --- | --- |
| `trunc` | integer | narrower integer |
| `zext`, `sext` | integer | wider integer |
| `fptrunc` | `f64` | `f32` |
| `fpext` | `f32` | `f64` |
| `fptosi`, `fptoui` | floating point | integer |
| `sitofp`, `uitofp` | integer | floating point |
| `ptrtoint` | pointer | integer |
| `inttoptr` | integer | pointer |

## 5. The end of a block

One of these operations ends a block and answers `null`:

- `ret()` in a function whose result is `void`, or `ret(value)` with a value of
  the function's result type;
- `br(block)`;
- `condBr(condition, whenTrue, whenFalse)`, with an `i1` value;
- `unreachable()`.

Target blocks belong to the same function. Every later operation on an ended
block is an Error.

The description does not check the remaining rules of LLVM, such as an
unfinished block or a value used where its definition has not run. The native
operations report them.

## 6. Native operations

`version`, `verify` and `compileObject` are synchronous and take effect only in
the RootActor, with a library that the host authorized under the alias `llvm`:

```text
protos --allow-library llvm=/path/to/libLLVM.so.23.1 program.protos
```

Without that authorization, or without the library, the failure is the one that
[FFI](FFI.md) defines, not an `LLVMError`. The execution profile is Linux x86-64
on both distributions. The trusted library runs inside the process: these
operations promise no isolation from its native effects or faults.

`source` is a module of §3 or a String of LLVM IR without NUL. It is checked
before the library is acquired.

- `version()` answers the version of the library as a String, such as
  `"23.1.8"`, whichever version it is.
- `verify(source)` answers `null` when LLVM can read `source` and finds it
  valid.
- `compileObject(source)` verifies `source` and answers fresh Bytes with a
  relocatable object file for the host's default target, with a generic CPU,
  position-independent code and LLVM's default code generation level. It writes
  no file.

`verify` and `compileObject` require a 23.1 release. No native handle is public.
Every operation releases the native resources it created, also when it fails.

## 7. LLVMError

`LLVMError` is an ordinary descendant of `Error`. A failure reported by LLVM, or
an unsupported version, signals a descendant of it with two String slots:

- `operation`: `"version"`, `"parse"`, `"verify"`, `"target"` or `"emit"`, the
  step that failed;
- `diagnostic`: LLVM's text, or `""` when it gives none. Its wording is not part
  of this contract.
