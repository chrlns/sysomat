# User Interface

<a id="sec-window"></a>

## Window and menus

The main window contains a menu bar, execution controls, tabs, and a status
bar. The manual opens in a separate, non-modal window.

<a id="sec-file-menu"></a>

### File

- **New**: starts a fresh project and a new machine.
- **Load session…**: opens a saved `.sysomat` file.
- **Save session…**: saves the machine, project, modules, and settings.
- **Exit**: closes the window and stops the execution executor.

<a id="sec-view-menu"></a>

### View

**Language** switches German/English at runtime. **Theme** switches between
Workbench and Phosphor. Technical register, assembler, and fault names remain
unchanged.

<a id="sec-help-menu"></a>

### Help

**User manual (F1)** opens this modular documentation with page selection.
**About** shows the project description.

<a id="sec-execution"></a>

## Controlling execution

| Control | Effect |
|---|---|
| Step | Executes one instruction or one idle cycle. |
| Microstep | Only moves the event selection through the last manual step. |
| Run | Starts execution at the selected tempo. |
| Pause | Pauses execution. |
| Reset | Restores the last session baseline. |
| Tempo | Sets wall-clock pacing, not logical time. |

Click a disassembly row, or select it with the keyboard, to toggle a breakpoint
with **Enter** or **Space**.

<a id="sec-views"></a>

## Views

The tabs show, among other things, system overview, editor, registers, memory,
synchronization, and events. Detail views open the corresponding machine and
process information; the central execution controls remain visible at the top.

<a id="sec-keyboard"></a>

## Console, keyboard, and touch

Besides its output, the **Console** tab contains a focusable **Keyboard
input** field and 40 **touch keys** (A–Z, 0–9 plus Space, Enter, Backspace,
and Tab). The field is deliberately not editable: keys create events for the
simulated keyboard device instead of changing a local document. Touch keys
use the same input path and return focus to the field. Ctrl, Alt, and Meta
combinations remain available as menu accelerators; Enter and Space still
toggle breakpoints while the input field does not own the focus.

Every event receives the current **logical CPU time** when the serialized
intervention occurs, never a wall-clock timestamp. The status line shows the
number of pending events and the next event's timestamp. Execution tempo does
not change this time.

To try it, load this assembler program, switch to the **Console** tab before
starting, click the input field, and press **A** or the touch **A** key. Only
then start the program:

```asm
section .text
start:
    mov eax, [0xF0003000]
    mov [0xF0001000], eax
    mov eax, 1
    mov [0xF0003018], eax
    mov eax, 1
    xor ebx, ebx
    int 0x80
```

The program reads the pending character, writes it to the console, and
acknowledges it through register `0xF0003018`. The output must be **A**;
touch and physical keyboard produce the same result.

<a id="sec-synchronization"></a>

## Synchronization observation

The **Synchronization** tab is read-only. It shows the process states and EIP
values, the 32-bit words of the user-shared page with their retained symbol
names, and the current logical time. Observation does not execute instructions,
advance logical time, or fill the TLB.

For programs that declare `syncProcessCount` and `syncWaitFor`, the tab also
shows wait-for edges and reports a deadlock cycle. For the Banker example it
shows Available/Work, Maximum/Allocation/Need, Finish, and the safe sequence.
The canonical multi-process loading protocols, observation metadata, and
expected end states are documented in the
[example overview](../../examples/README.md) and the
[SysC synchronization reference](sysc-reference-en.md#sec-sysc-synchronization).

<a id="sec-status"></a>

## Status and errors

The status bar shows execution and the last action. Errors appear in the editor
and in localized dialogs; technical details are retained.

<a id="sec-sessions"></a>

## Saving and loading a session

Save with **Ctrl+S** and load with **Ctrl+O**. The `.sysomat` extension is
added when needed. Loading restores the machine state, project documents,
installed modules, event history, language, and theme.

Return to the [overview](index-en.md) or [getting started](getting-started-en.md).
The German version starts at [user-interface.md](user-interface.md).
