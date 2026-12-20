# Sys-O-Mat

[![License: EUPL-1.2](https://img.shields.io/badge/License-EUPL--1.2-blue.svg)](LICENCE)

Sys-O-Mat is an interactive operating-system internals simulator for teaching
at HAW Hamburg (bachelor and master). A simulated computer (processor with
MMU, memory, and devices) is the shared foundation for learning modules on
memory management, scheduling, and synchronisation.

Students write programs in the learning language **SysC**, inspect the
generated assembler code, and observe and manipulate the machine and the
operating system step by step: instruction step, micro-step, and views for
registers, memory, page tables, and devices.

The software is a didactic playground. Guided exercises are created outside
the software on worksheets by the instructors; the software itself provides
no exercise or grading features.

### Modules

| Module | Content |
|---|---|
| `sysomat-core` | Machine and default operating system, headless, pure Java |
| `sysomat-lang` | Assembler, loader, SysC compiler |
| `sysomat-ui` | Swing user interface, thin layer over core and lang |
| `sysomat-dist` | Fat JAR and start scripts |

### Build and run

Requirements: JDK 21 or newer, Maven 3.9 or newer.

```sh
mvn -q verify                                # full build
mvn -q -pl sysomat-core -am test             # test the kernel
java -jar sysomat-dist/target/sysomat.jar    # start the application
```

### Examples

Twelve executable Assembler and SysC examples with expected end states are
available in [`examples/`](examples/README.md). The bilingual overview there
also contains the Maven command that verifies every example end to end.

### User manual

The bilingual manual describes installation, operation, views, the machine
model, assembler, and SysC:

- [German as Markdown](docs/user-manual.md) /
  [HTML](docs/user-manual.html)
- [English as Markdown](docs/user-manual-en.md) /
  [HTML](docs/user-manual-en.html)

### Developer documentation

- [AGENTS.md](AGENTS.md): architecture, constraints, and working rules
- [TASKS.md](TASKS.md): tasks, acceptance criteria, and open questions

### License

European Union Public Licence (EUPL) v1.2, see [LICENCE](LICENCE).
