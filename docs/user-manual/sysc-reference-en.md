# SysC reference

<a id="sec-sysc-overview"></a>

## 1. Purpose and translation model

SysC is the small, freestanding learning language of Sys-O-Mat stage 1. It is
deliberately not a complete C implementation. A source file is parsed and
checked semantically, translated to Teneon T386-SX assembler, assembled, and
loaded into the simulated machine. User programs and kernel modules use the
same language but different translation modes.

Generated instructions have a fixed length of 16 bytes and are 16-byte
aligned. Generated instruction lines carry a `; sysc <line>` comment with the
one-based source line. Lines inside an `asm` block are copied verbatim and do not receive
this generated source mapping.

A minimal user program is:

```c
int main() {
  return 42;
}
```

Its generated entry and function body have this form:

```asm
section .text
_start:
    call main
    mov ebx, eax    ; exit code from main
    mov eax, 1      ; syscall exit
    int 0x80
    hlt
main:
    push ebp    ; sysc 1
    mov ebp, esp    ; sysc 1
    mov eax, 42    ; sysc 2
    mov esp, ebp    ; sysc 2
    pop ebp    ; sysc 2
    ret    ; sysc 2
    mov esp, ebp    ; sysc 1
    pop ebp    ; sysc 1
    ret    ; sysc 1
```

The generator emits an epilogue at every `return` and once more for
fall-through. `_start` calls `main`, moves its result to the exit-code argument,
invokes syscall 1 (`exit`), and stops with `hlt`. Kernel modules do not get a
`_start` entry and do not require `main`.

<a id="sec-sysc-source"></a>

## 2. Source text and literals

Identifiers begin with a letter or `_` and continue with letters, digits, or
`_`. The reserved words are `int`, `char`, `u32`, `void`, `struct`, `if`,
`else`, `while`, `for`, `return`, `asm`, `__kernel`, `__interrupt`, and
`__shared`.
Whitespace separates tokens; declarations, expression statements, and `return`
statements end with `;`. Character and string literals cannot span a source line.

- Integer literals are decimal and range from 0 to 4294967295. A negative value
  is written with unary `-`, not as part of the literal. Hexadecimal literals
  are available only as raw assembler text inside `asm` blocks. Leading zeroes
  do not select octal, and C suffixes such as `U` or `L` are not supported.
  `true`, `false`, and `nullptr` are not built-in literals.
- A character literal contains exactly one character, for example `'A'`. Its
  value is in the range 0 to 255.
- A string literal is a sequence of characters in double quotes. It produces a
  NUL-terminated byte sequence and has type `char*`.
- SysC has no C-style source comments and no C-style escape-sequence
  processing. In particular, `\n` is not interpreted as a newline escape.
  Use a suitable character value or raw assembler when a special byte is
  required.

This example uses all three literal forms:

```c
int main() {
  int decimal = 42;
  char letter = 'A';
  char* text = "Hi";
  return decimal + letter + text[1];
}
```

Representative generated operations and data are:

```asm
mov eax, 42
mov eax, 65
mov eax, .Str1
.Str1:
    db 72, 105, 0
```

Frame setup, loads, and the exact label numbers depend on the complete program.
The important mappings are decimal/character values to `mov eax, value`, string
addresses to a data label, and string contents to `db` bytes followed by zero.

<a id="sec-sysc-types"></a>

## 3. Types and declarations

| Type or declaration form | Meaning and representation |
|---|---|
| `int` | Signed 32-bit value; arithmetic and comparisons are signed unless a pointer rule applies. |
| `char` | Unsigned 8-bit value from 0 to 255; a scalar occupies a 4-byte slot, but loads and stores use the low byte. |
| `u32` | Distinct strict unsigned 32-bit type; arithmetic, division, remainder, and relational comparisons are unsigned. |
| `void` | Function return type only; it is not a variable value and cannot be used as an expression value. |
| `T*` | A 32-bit pointer to `T`; pointer assignment and comparison require compatible element types. |
| `T[n]` | A one-dimensional array with a positive decimal element count; the name decays to a pointer to its first element in expressions. |
| `struct Name` | A named struct declaration with scalar or pointer fields and a deterministic layout. |

`char` and `int` interconvert in arithmetic, assignment, arguments, and
returns. `u32` does not implicitly mix with `int` or `char`. Pointers do not
implicitly convert to or from integers. Conditions accept scalar numeric or
pointer values; a zero value is false and a non-zero value is true.

Arithmetic between `char` and `int` produces `int`. Assigning an `int` variable
to `char` stores its low byte; only constant assignments are range-checked.
At the ISA level, byte loads use `movzx` or `movsx`, byte stores use
`mov [mem], al|bl|cl|dl`, and there is no general 8-bit register-to-register
move. Device registers use aligned 32-bit accesses.

Global and local declarations are supported, including nested lexical scopes.
A local initializer is evaluated before the new name enters scope. Thus, in
`int x = x;`, the initializer refers to an outer `x` if one exists.

```c
int global = 3;
char* message = "Hi";
int main() {
  int local = global;
  char c = 'A';
  u32 mask = 4294967295;
  int values[3];
  return local + c;
}
```

Global scalar data is emitted in `.data`; an uninitialized global is zero-filled.
A string initializer stores the address of its literal, as in `dd .Str1`.
Local scalars receive frame slots, and an initializer emits a store such as
`mov [ebp-4], eax`. Local variables are not zero-initialized. Array declarations
reserve their element slots but do not emit initialization stores.

Global initializers are intentionally limited to a number literal, a character
literal, a string literal for `char*`, or a negated number literal. Expressions
such as `1 + 2` or a variable reference are rejected even though they would be
constant in some C implementations. Array initializers and whole-struct
initializers are rejected. Address-of expressions are not accepted as global
initializers. Constant assignments to `char` must fit 0 to 255; constant
assignments to `u32` must fit 0 to 4294967295.

<a id="sec-sysc-structs"></a>

## 4. Structs and field access

A struct tag must be declared before it is used. The declaration needs at least
one field and a trailing semicolon. Fields may be scalar or pointer values;
`void` fields, array fields, and nested struct values are rejected.

```c
struct Pair {
  char tag;
  int value;
};

struct Pair pair;
struct Pair pairs[2];

int main() {
  struct Pair local;
  struct Pair* p = &pair;
  pair.tag = 7;
  pair.value = 40;
  (*p).value = (*p).value + 2;
  pairs[1].value = 9;
  local.value = 1;
  return (*p).value + pairs[1].value + local.value;
}
```

For this declaration, `tag` has offset 0, `value` has offset 4, the complete
size is 8 bytes, and the alignment is 4 bytes. Fields are aligned to their own
size and the complete struct is aligned to its largest field alignment,
including tail padding. This is a SysC layout rule, not a promise of binary
compatibility with a platform C ABI.

Field access uses `.` for a struct value and `(*p).field` for a struct pointer.
The generator computes the field address as the struct base plus its byte
offset. Representative instructions are:

```asm
add eax, 4
mov eax, [eax]
movzx eax, byte [eax]
mov [eax], ecx
mov [eax], cl
```

The 32-bit load/store forms apply to `int`, `u32`, and pointer fields. `char`
fields use `movzx` for loads and a low-byte store. Global structs and struct
arrays are zero-filled, including padding; local structs are not initialized.

Arrays of structs scale by the complete struct size, including tail padding.
For a five-byte struct, the generator uses a multiply rather than a shift:

```c
struct Bytes {
  char a;
  char b;
  char c;
  char d;
  char e;
};
struct Bytes values[2];
int main() {
  values[1].e = 9;
  return values[1].e;
}
```

```asm
mov edx, 5
imul ecx, edx
```

The following struct operations are outside stage 1: whole-struct assignment,
initialization, expressions, function parameters, and return values; struct
methods; nested struct values; array fields; and the C `->` operator. Pointers
and one-dimensional arrays of structs are supported. Struct array byte sizes
must fit the generator's signed 32-bit storage calculation.

<a id="sec-sysc-expressions"></a>

## 5. Expressions and operators

The precedence levels from lowest to highest are:

| Level | Operators and associativity |
|---|---|
| Assignment | `=`; right associative |
| Logical OR | `||` |
| Logical AND | `&&` |
| Bitwise OR | `|` |
| Bitwise XOR | `^` |
| Bitwise AND | `&` |
| Equality | `==`, `!=` |
| Relational | `<`, `>`, `<=`, `>=` |
| Additive | `+`, `-` |
| Multiplicative | `*`, `/`, `%` |
| Unary | `!`, `-`, `~`, `*`, `&` |
| Postfix and primary | `[expr]`, `.field`, function calls, literals, names, and parentheses |

Assignment targets are variables, indexed elements, dereferenced pointers, and
struct fields. Arrays and whole structs are not assignment targets. An
assignment used as an expression produces the assigned value.

```c
int main() {
  int a = 7;
  int b = 3;
  int x = a + b * 2;
  x = x - 1;
  x = (x & 6) | 1;
  x = x ^ 3;
  x = ~x;
  int quotient = a / b;
  int remainder = a % b;
  if (a > b && b != 0 || !a) {
    x = -x;
  }
  if (a <= b || a >= b || a == b) {
    x = x + quotient + remainder;
  }
  return x;
}
```

The generated mappings are systematic:

| Construct | Generated assembler behaviour |
|---|---|
| `+`, `-`, `*` | `add eax, ecx`, `sub eax, ecx`, or `imul eax, ecx`. |
| Signed `/`, `%` | `cdq` followed by `idiv ecx`; remainder moves `edx` to `eax`. |
| Unsigned `/`, `%` | `xor edx, edx` followed by `div ecx`; remainder moves `edx` to `eax`. |
| `&`, `|`, `^`, `~` | `and`, `or`, `xor`, or `not` on the evaluated operands. |
| `==`, `!=`, `<`, `<=`, `>`, `>=` | `cmp` plus conditional jumps and `mov eax, 0` / `mov eax, 1`; there is no `setcc` instruction. |
| `&&`, `||` | Label branches implement short-circuit evaluation; the right operand is not evaluated when the result is already known. |
| `!` | `test eax, eax` and a conditional branch produce 0 or 1. |
| Unary `-` | `neg eax`; it is rejected for `u32`. |
| Unary `*` | A 32-bit load, or `movzx eax, byte [eax]` for a `char` element. |
| Unary `&` | `lea` for a frame address or a data label for a global; `&*p` is just `p`. |

For binary operations, the left operand is evaluated into `eax` and pushed,
the right operand is evaluated and copied to `ecx`, and the left operand is
popped back before the operation. Division by zero or quotient overflow raises
#DE on the simulated machine.

The strict unsigned type has deliberately different mixing rules from C:

```c
int main() {
  u32 a = 4294967295;
  u32 b = 2;
  u32 q = a / b;
  u32 r = a % b;
  u32 wrapped = a + 1;
  if (q != 2147483647 || r != 1 || wrapped != 0) {
    return 1;
  }
  return 0;
}
```

Here `div` and unsigned conditional jumps are generated, and `a + 1` wraps to
zero in 32 bits. A direct integer literal next to a `u32` operand is treated as
`u32` in arithmetic and comparisons. Direct literals remain valid for assignment,
arguments, and returns when their value fits. A `u32` variable cannot be mixed
with an `int` or `char` variable, unary `-` is rejected for `u32`, and `u32`
indices and pointer offsets are rejected. `u32` arrays, pointers, parameters,
and return values use the ordinary 4-byte representation.

<a id="sec-sysc-control"></a>

## 6. Statements and control flow

Blocks, empty statements, expression statements, local declarations, `if` with
optional `else`, `while`, `for`, and `return` are supported. A `for` initializer
may be an expression statement or a local declaration; its condition and step
are optional.

```c
int main() {
  int sum = 0;
  for (int i = 0; i < 3; i = i + 1) {
    sum = sum + i;
  }
  while (sum > 0) {
    sum = sum - 1;
    if (sum == 1) {
      return sum;
    } else {
      sum = sum - 1;
    }
  }
  ;
  return 0;
}
```

Conditions are evaluated into `eax`, followed by `test eax, eax` and conditional
labels. A `while` jumps back to its condition after the body. A `for` emits its
initializer once, tests the condition before each iteration, and emits the step
after the body. Representative control instructions are:

```asm
test eax, eax
jz .Lend
jmp .Ltop
```

A value-returning function needs at least one `return` with a value; a `void`
function uses bare `return;` and cannot return a value. The analyzer checks the
presence of a value return, not every possible control-flow path. Return emits
the function epilogue. `break`, `continue`, `do`/`while`, `switch`, and `goto`
are not part of stage 1.

<a id="sec-sysc-pointers"></a>

## 7. Pointers, arrays, and strings

Pointers are 32-bit addresses. Array names decay to the address of their first
element. Indexing computes `base + index * element_size`; pointer addition and
subtraction scale the numeric operand by that size, and pointer subtraction
between compatible pointers divides the address difference by the element size.

```c
int main() {
  int data[3];
  int* p = &data[1];
  int* q = data;
  *p = 7;
  int difference = p - q;
  q = q + 1;
  return data[1] + difference;
}
```

For `int` elements, representative generated instructions are:

```asm
lea eax, [ebp-12]
shl ecx, 2
add eax, ecx
mov eax, [eax]
sub eax, ecx
sar eax, 2
```

The exact frame offset and label names depend on the surrounding function.
Struct elements use their complete size; non-power-of-two sizes use `imul` for
scaling and `idiv` for pointer difference.

- Array bounds must be positive decimal values no greater than 2147483647,
  subject to the available storage. A direct non-negative integer literal index
  outside an array is rejected by the analyzer. Computed or non-constant indices
  are not checked at runtime in this stage.
- The declaration grammar permits at most one `*`; pointer-to-pointer types are
  not part of stage 1. `n + p` is supported like `p + n`, but `n - p` is
  rejected. `u32` indices and pointer offsets are rejected. Pointer subtraction
  requires a pointer on the left and compatible pointer types on both sides.
- `&array` is rejected; use the array name or `&array[0]`. `&*p` is accepted.
  Arrays cannot be assigned or initialized, and multi-dimensional arrays are
  not supported.
- Relational pointer comparisons are unsigned and use the unsigned jump
  patterns. Equality and inequality compare the address values directly.

String literals provide a simple `char*` data sequence, not a C standard
library string type:

```c
char* msg = "Hi";
int main() {
  asm {
    mov eax, 2
    mov ebx, [msg]
    mov ecx, 3
    int 0x80
  }
  return 0;
}
```

The generated data contains `msg: dd .Str1` and `.Str1: db 72, 105, 0`.
The `asm` lines are passed through verbatim. `[msg]` loads the pointer stored
in the global variable; `msg` without brackets denotes the storage location of
that variable. Local variable names are not available inside `asm` blocks.

<a id="sec-sysc-functions"></a>

## 8. Functions and calling convention

Functions are defined with a return type, name, parameter list, and body. There
are no separate prototype declarations. Use `f()` for no parameters; `f(void)`
is rejected because `void` is not a parameter type. Functions are collected
before their bodies are checked, so recursion and calls to later definitions work.

```c
int add(int a, int b) {
  return a + b;
}

int main() {
  return add(1, 2);
}
```

The call evaluates and pushes arguments from right to left. The first parameter
is at `[ebp+8]`, the second at `[ebp+12]`, and so on. The caller removes the
arguments with `add esp, 4*n`; the result is in `eax`. The callee preserves
`ebx` and `ebp`; generated code uses `eax`, `ecx`, and `edx` as scratch registers.

```asm
mov eax, 2
push eax
mov eax, 1
push eax
call add
add esp, 8
```

Every function starts with `push ebp; mov ebp, esp` and reserves local slots
with `sub esp, 4*n`. Scalar locals use one slot, scalar arrays use one slot per
element, and structs use enough slots for their complete rounded-up size. The
epilogue is `mov esp, ebp; pop ebp; ret`, emitted at each return and at
fall-through. Parameters and returns may use scalar or pointer types, but not
whole structs. Non-void functions require a value return; void functions use
bare returns and cannot return values.

A user program uses `int main()` without parameters. The generator checks that
`main` exists and has no parameters, then emits the `_start` sequence shown in
section 1. Kernel modules omit this entry and its `main` requirement.

<a id="sec-sysc-kernel"></a>

## 9. Kernel attributes and raw assembler

`__kernel` marks an ordinary ring-0 function. `__interrupt(n)` marks an IDT
handler and requires `void` return type, no parameters, and a unique decimal
vector from 0 to 255. Both attributes are written before function definitions,
not on variables. These attributes are accepted only in kernel-module mode;
user-program generation rejects them.

```c
__kernel int answer() {
  return 42;
}

__interrupt(32) void onTimer() {
  return;
}
```

A kernel module has no `_start`. Its canonical link-time `.text` origin is
`0xE0000000`; the loader relocates the image into an assigned range in
`0xE0000000..0xEFFFFFFF`. `__kernel` functions use the ordinary `ret` epilogue.
An interrupt handler saves `eax`, `ecx`, and `edx` before the normal frame and
restores them before `iret`:

```asm
push eax
push ecx
push edx
push ebp
mov ebp, esp
mov esp, ebp
pop ebp
pop edx
pop ecx
pop eax
iret
```

For vectors 8, 13, and 14, the generated epilogue also discards the machine's
error-code word before `iret`. Vector `0x80` is installed with DPL 3 so ring-3
software interrupts can reach it; other vectors use DPL 0. A present guest IDT
entry takes precedence over the Java handler. Module installation and reset are
performed from the editor; reset restores the Java fallback and unloads the
module.

Raw assembler is available through `asm { ... }` in either translation mode:

```c
int counter;
__kernel void bump() {
  asm {
    mov eax, [counter]
    add eax, 1
    mov [counter], eax
  }
}
```

The lines are not translated or given generated `; sysc` comments. Global names
refer to storage and therefore normally need a memory operand. Local names are
not visible. Syscalls, device ports, and MMIO can be used, but privileged
instructions still obey the machine's ring rules; for example, `in`, `out`, and
`lidt` raise #GP in ring 3. Raw assembler is a simulator-specific escape hatch,
not portable C.

<a id="sec-sysc-codegen"></a>

## 10. Code generation at a glance

The following table summarizes the representation of every stage-1 construct.
Assembler excerpts elsewhere in this reference omit irrelevant frame setup and
use illustrative label names; the generator's actual output contains the source
line comments described in section 1.

| Construct | Representation and generated behaviour |
|---|---|
| Number and character literals | `mov eax, value`; character values are masked to their low 8 bits. |
| String literals | A `.Str` label with NUL-terminated `db` bytes; the expression loads the label address. |
| Global scalars | `.data` labels with `db` for `char` and `dd` for other scalars; missing initializers produce zero. |
| Local scalars | `ebp`-relative slots; initializers store `eax` or `al`, and uninitialized slots are left untouched. |
| Arrays | Contiguous element storage; array expressions use their base address and indexing scales by element size. |
| Structs | Naturally aligned fields, tail padding, zero-filled globals, and field-base-plus-offset addressing. |
| Assignment | A store to a variable, frame slot, indexed address, dereferenced address, or field address; nested assignments retain the value in `eax`. |
| Arithmetic and bitwise operators | `add`, `sub`, `imul`, `idiv`/`div`, `and`, `or`, `xor`, and `not`. |
| Comparisons | `cmp`, conditional jumps, and a 0/1 result in `eax`; pointer and `u32` relational comparisons are unsigned. |
| Logical operators | Short-circuit label sequences for `&&` and `||`; `!` produces a normalized 0/1 value. |
| Address and dereference | `lea` or a data label for `&`; a word or low-byte load for `*`. |
| Index and field access | Base plus scaled index or field offset, followed by the appropriate load or store. |
| Calls and returns | Right-to-left pushes, `call`, caller cleanup, result in `eax`, and frame epilogues. |
| `if`, `while`, `for` | Condition tests and explicit label branches; loop step and return epilogues are emitted as described above. |
| `asm` blocks | Verbatim assembler lines without generated source-line comments. |
| `__kernel`, `__interrupt` | Kernel-module-only functions, with register-saving handler prologues and `iret` epilogues where applicable. |

Global data is aligned before each declaration, and string bytes are emitted
after the globals so their labels cannot change earlier offsets. Struct padding
is included in both data size and array scaling. The machine, not the compiler,
reports invalid memory accesses and division faults during execution.

<a id="sec-sysc-editor"></a>

## 11. Editor and build workflow

In the Swing editor, **Check** parses and semantically checks the selected
source without changing the machine. **Step** and **Start** rebuild a changed
user program before executing it. The generated assembler listing retains the
`; sysc <line>` mapping so an instruction can be traced back to its source line.
Diagnostics include the one-based source line and column.

Module documents use **Install module** and **Reset** instead of the user-program
build path. User programs are generated with `_start`; kernel modules are
generated without it. A failed build or module installation leaves the current
machine state available for inspection rather than silently running a partial
new program.

<a id="sec-sysc-c"></a>

## 12. SysC compared with standard C

The following table is the transfer guide for students. “C” here means the
usual hosted C language and abstract machine, not a particular compiler ABI.

| Area | SysC stage 1 | Standard C and the required transfer |
|---|---|---|
| Basic types | `int` is signed 32-bit, `char` is unsigned 8-bit, and `u32` is a separate strict unsigned 32-bit type. The C specifiers `signed` and `unsigned` are unavailable; write `int` or `u32`. | C has implementation-defined type widths and character signedness. Use fixed-width types such as `int32_t`, `uint8_t`, and `uint32_t` when exact widths matter. |
| Unsigned arithmetic | `u32` does not implicitly mix with `int` or `char`; only a direct integer literal receives special treatment. | C applies usual arithmetic conversions and can convert signed values to unsigned. Make conversions and casts explicit when translating SysC. |
| Overflow and faults | Arithmetic uses 32-bit machine results, with the documented low-byte store for `char`. Division by zero, signed quotient overflow, and invalid accesses raise machine faults. | C defines unsigned wraparound, but signed overflow, division by zero or quotient overflow, and invalid accesses are undefined behavior. Do not treat SysC machine faults as portable C semantics. |
| Floating point and other types | No `float`, `double`, `long`, `short`, `bool`, `enum`, `union`, or `typedef` declarations are provided. | Use an appropriate C type and represent the missing abstraction explicitly; do not assume SysC accepts the C declaration. |
| Declaration specifiers | No `const`, `static`, `extern`, `volatile`, `register`, or `inline` specifiers are available. | Remove these specifiers or model their effect explicitly; in particular, SysC has no C storage-duration, linkage, optimization, or inline semantics for them. |
| Structs | Named structs have scalar/pointer fields only, natural SysC layout, and no whole-value operations, methods, nested values, or array fields. | C permits richer structs and assignment. Copy fields individually and do not assume identical padding or ABI layout. |
| Pointers | One declaration-level `*` form, compatible element types, element-scaled arithmetic, and unsigned relational comparisons. | C has richer pointer conversions and its relational comparison rules are not a portable unsigned-address model. Use `uintptr_t` when an unsigned address comparison is intended. |
| Arrays | One dimension, positive bounds, array decay, no array assignment or initializers, and no runtime check for computed or non-constant indices. | C supports multidimensional arrays and initializers. Its out-of-bounds behavior is also not a safety guarantee; do not infer one from SysC's direct-literal checks. |
| Initialization | Globals are zero-filled and accept only the listed literal forms; locals are uninitialized unless explicitly initialized. | C has broader constant-expression and aggregate-initialization rules. Write explicit assignments for SysC restrictions and initialize locals deliberately. |
| Functions | Definitions only, no prototypes, custom stack convention, no whole-struct parameters or returns, and a required user `main()` entry. | C has prototypes, a platform ABI, and hosted startup rules. Do not mix SysC-generated object code with ordinary C object code. |
| Control flow | `if`, `while`, `for`, blocks, and `return`; no `break`, `continue`, `do`, `switch`, or `goto`. | Rewrite missing control constructs using the supported statements and explicit state variables. |
| Operators | No casts, `sizeof`, ternary `?:`, `++`/`--`, compound assignments, or `->`; use `(*p).field`. | Replace these with explicit SysC expressions, assignments, and field accesses. |
| Preprocessor and library | No headers, macros, `#include`, `#define`, or standard library. | Provide the required declarations and operations directly in the source or in raw assembler; hosted C library calls are not available. |
| Comments and literals | No C-style comments or escape-sequence processing; source integers are decimal, with raw hexadecimal assembler available in `asm`. | Add documentation outside the source and replace C escapes and literal syntax explicitly. |
| Strings | NUL-terminated `char*` data with no library routines and no escape processing. | C strings use the same broad representation but have library functions and richer literal syntax; do not call those routines in SysC. |
| Memory model | Flat 32-bit simulated addresses, no programmer-visible segmentation, deterministic logical time, and machine faults for invalid accesses. | Hosted C uses its implementation's memory model and undefined-behavior rules. Do not transfer assumptions about segmentation, timing, or fault handling. |
| Kernel facilities | `__kernel`, `__interrupt(n)`, and raw `asm` are simulator-specific and subject to ring and module rules. | These have no standard C equivalent. Isolate them behind a platform-specific layer when porting. |

When translating to C, preserve the SysC type and initialization decisions
explicitly, use fixed-width types, make unsigned conversions visible, copy
struct fields rather than relying on layout compatibility, and treat the custom
calling convention and kernel attributes as non-portable. When translating C to
SysC, remove or rewrite every construct listed above instead of assuming that
the SysC compiler will accept it.

<a id="sec-sysc-synchronization"></a>

## 13. Shared memory and synchronization

The `__shared` attribute is valid only on global variables in user programs.
The generator emits these variables into `.shared` instead of `.data`. The
shared page starts at the fixed address `0xD0000000` and occupies at most
4 KiB. The initial program defines its layout and initial bytes. Every process
uses the same physical frame; later programs may repeat a byte-identical
declaration or omit it. Mismatching declarations and introducing shared memory
after boot are rejected. Creating a process does not initialize the page again.
Kernel modules do not support `__shared`. Snapshots preserve current contents
and the initial declaration.

`xchg` with a memory operand is one atomic machine instruction. Its read and
write appear with the same logical timestamp in the event protocol; an
interrupt is handled only before or after the complete instruction. This makes
test-and-set directly visible:

```c
struct AtomicInt { int guard; int value; };
__shared struct AtomicInt sharedAtomic;

int atomicTestAndSet(int* target, int value) {
  int old;
  asm {
    mov ecx, [ebp+8]
    mov eax, [ebp+12]
    xchg eax, [ecx]
    mov [ebp-4], eax
  }
  return old;
}
```

T386-SX has no `cmpxchg`. The complete example therefore emulates
compare-and-swap with a test-and-set guard, a comparison, and a conditional
replacement. This emulation is atomic only between participants that honor the
same guard; it is not a hidden hardware instruction.

The `semWait` and `semSignal` semaphores use the same visible guard protocol.
A waiting process releases the guard and invokes `yield`. The kernel does not
move it into `BLOCKED`, and it never waits against wall-clock time. Contention
and interleavings therefore remain deterministic and visible in the event
protocol and console; a deadlock appears as non-termination.

The executable [`14-synchronisation.sysc`](../../examples/14-synchronisation.sysc)
loads the same source twice. Compare-and-swap assigns the roles, and two
zero-initialized semaphores deterministically produce the console output `ABC`.
Private global data remains process-local.

Further canonical examples use the same deterministic primitives:

- [`15-producer-consumer.sysc`](../../examples/15-producer-consumer.sysc):
  two processes transfer three items through a one-slot buffer and produce
  `ABC`; the final buffer, semaphore, and sum values are checked.
- [`16-readers-writers.sysc`](../../examples/16-readers-writers.sysc): two
  readers observe value 5 concurrently before one writer changes it to 6 and
  outputs `W`; the tests check the maximum reader count and exclusion flag.
- [`17-dining-philosophers.sysc`](../../examples/17-dining-philosophers.sysc):
  three philosophers acquire forks in a global order, eat once, and produce
  `ABC` without a wait cycle.
- [`18-deadlock.sysc`](../../examples/18-deadlock.sysc): two processes use
  opposite lock order intentionally. After 20,000 steps the expected state is
  non-termination with `syncWaitFor=[2,1]` and cycle `1 -> 2 -> 1`.
- [`19-bankers-algorithm.sysc`](../../examples/19-bankers-algorithm.sysc):
  the safety algorithm computes Need and the unique safe sequence
  `P1 -> P0 -> P2` for three processes and two resources, then outputs `S`.

The read-only **Synchronization** tab displays the shared words and process
states. `syncProcessCount` and `syncWaitFor` expose wait-for edges and cycles;
the `bank…` symbols expose the resource matrices and safe sequence. The exact
loading protocols and all expected end states are listed in the
[example overview](../../examples/README.md). See also the
[user-interface view](user-interface-en.md#sec-synchronization).

<a id="sec-sysc-examples"></a>

## 14. Canonical examples and further reading

The executable examples in [`examples/README.md`](../../examples/README.md)
show complete user programs and kernel modules. In particular, the scheduler,
page-replacement, trap-handler, `13-structs-u32.sysc`, and synchronization
examples demonstrate the language in end-to-end machine runs. Run all canonical examples with:

```sh
mvn -q -pl sysomat-ui -am \
  -Dtest=ExamplesTest,SyscExamplesTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

The normative grammar is in [`sysc-grammar.ebnf`](../sysc-grammar.ebnf), and the
detailed generation rules are in [`sysc-codegen.md`](../sysc-codegen.md). The
machine instructions and privilege rules are specified in [`ISA.md`](../ISA.md).
These developer documents supplement this self-contained user reference; the
examples and this page are the starting point for students.

Return to the [manual overview](index-en.md) or read the
[German SysC reference](sysc-reference.md).
