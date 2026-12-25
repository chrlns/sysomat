# Teneon T386-SX Programmer's Reference Manual

LaTeX sources of the reference manual of the simulated **Teneon T386-SX**
CPU, structured analogously to the Intel 80386 Programmer's Reference
Manual (1986) — see `../references/80386_Programmers_Reference_Manual_1986.pdf`.
The binding project specification remains `docs/ISA.md`; this manual
presents the same profile and additionally collects every deviation from the
80386 in Appendix D.

## Build

Requires a TeX Live installation with LuaLaTeX:

```sh
cd docs/t386-sx-prm
lualatex main.tex   # run twice for the table of contents
# or simply: make
```

The result is `main.pdf`. The sources also compile with `pdflatex`.

## Layout

| Path | Content |
|---|---|
| `main.tex` | Preamble, title page, table of contents, chapter inputs |
| `chapters/ch01` … `ch11` | Introduction, basic programming model, applications instruction set, systems architecture, memory management, protection, processes/syscalls/kernel modules, I/O, exceptions and interrupts, initialization and logical time, instruction set reference |
| `appendices/app-a` … `app-d` | Opcode map, flag cross-reference, condition codes, deviations from the 80386 |
| `Makefile` | `make` builds `main.pdf` with `lualatex` (two passes), `make clean` removes artifacts |

Build artifacts (`*.aux`, `*.log`, `*.toc`, `*.out`, `*.pdf`) are local
only; add them to `.gitignore` if you build inside the repository.
