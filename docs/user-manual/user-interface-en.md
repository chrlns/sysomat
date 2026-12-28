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
and events. Detail views open the corresponding machine and process
information; the central execution controls remain visible at the top.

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
