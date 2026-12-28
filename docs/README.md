# Documentation overview

This directory contains all project documentation. The layout separates
the user-facing manual, the CPU reference manual, the original reference
literature, and the developer notes:

| Path | Content |
|---|---|
| `user-manual/` | Bilingual modular user manual (German/English) as Markdown sources, exported standalone HTML, screenshots, and the HTML exporter `export-user-manual.py`. The modular pages currently contain `index`, `getting-started`, `user-interface`, and `sysc-reference`; the complete previous manuals remain as legacy references. All HTML files are packaged into the fat JAR under the classpath prefix `docs/`. |
| `t386-sx-prm/` | LaTeX sources of the **Teneon T386-SX Programmer's Reference Manual** (build with `lualatex`, see `t386-sx-prm/README.md`), plus `t386-sx-prm/FINDINGS.md` with the open findings from the 80386 cross-check. |
| `references/` | Original Intel 80386 source manuals (PDF plus automatically extracted plain text) used as primary sources for ISA decisions. |
| `ISA.md` | Binding instruction set architecture specification of the Teneon T386-SX profile, including every deviation from the 80386. |
| `upcalls.md` | Contract of the guest upcalls (scheduler, page victim) and guest trap handlers. |
| `replacement.md` | Page replacement (FIFO-only Java default, guest `page_victim`) and live statistics. |
| `sysc-codegen.md` | SysC code generation and calling convention. |
| `sysc-grammar.ebnf` | EBNF grammar of the SysC stage 1 language. |
| `gui-smoke-tests.md` | Reproducible headless/Xvfb checks of the main window. |
| `teavm.md` | TeaVM translation check for `sysomat-core` and `sysomat-lang`, including the forbidden-API boundaries (issue #25). |

`AGENTS.md` (repository root) remains the binding architecture and working
rules; `ISA.md` is the binding ISA profile. The T386-SX Programmer's
Reference Manual in `t386-sx-prm/` presents the same profile in the
chapter structure of the Intel 80386 Programmer's Reference Manual.
