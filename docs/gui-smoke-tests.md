# GUI smoke tests

The display-backed smoke test covers the main window, localized menu
mnemonics, keyboard breakpoint toggling, Step, Run/Pause, event-list
refreshes, selection of the localized **Synchronization / Synchronisation**
tab, and deterministic console input. The input check compares a touch key
with a physical key, verifies focus handling, and proves that a wall-clock
delay does not change their logical timestamps. It is skipped in a headless
unit-test run.

From the repository root, run:

```sh
./scripts/smoke-gui.sh
```

The script uses `xvfb-run` automatically when it is installed. On a headless
Linux host without Xvfb, install `xvfb` first or provide a working `DISPLAY`.
The script fails instead of reporting a skipped test as a successful smoke
run when neither option is available.

For a manual check, build and start the application with:

```sh
mvn -q verify
java -jar sysomat-dist/target/sysomat.jar
```

Then use **View → Language** to switch between German and English. In the
**Disassembly** tab, select a row with the keyboard and press **Enter** or
**Space** to toggle its breakpoint. New event rows follow the tail unless an
older event is explicitly selected.

For the keyboard check, use the short echo program in the bilingual manual
section **Console, keyboard, and touch** /
**Konsole, Tastatur und Touch** ([English](user-manual/user-interface-en.md#sec-keyboard) /
[German](user-manual/user-interface.md#sec-keyboard)).
Queue **A** through the focused input field or its touch button before
starting the program. The pending-event status shows logical timestamp 0;
running the program prints **A** and acknowledges the event.
