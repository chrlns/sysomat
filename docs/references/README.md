# Reference literature: original Intel 80386 manuals

These files are the primary sources consulted when deciding ISA details
for the simulated Teneon T386-SX profile (see `AGENTS.md` section 4 and
`docs/ISA.md`):

| File | Content |
|---|---|
| `80386_Programmers_Reference_Manual_1986.pdf` | Intel 80386 Programmer's Reference Manual (1986), the authoritative original |
| `80386_Programmers_Reference_Manual_1986.txt` | Automatically extracted plain text (pypdf); page markers `=== Page k of n ===` refer to PDF page numbers |
| `80386_Hardware_Reference_Manual_1986.pdf` | Intel 80386 Hardware Reference Manual (1986), the authoritative original |
| `80386_Hardware_Reference_Manual_1986.txt` | Automatically extracted plain text (pypdf); diagram/scanned pages yield little or garbled text — the PDFs remain authoritative |

The Teneon T386-SX is a simplified educational 80386-class teaching
machine, not an original Intel product. Where the T386-SX deviates from
these manuals, the deviation is binding and documented in `docs/ISA.md`
and summarized in the Teneon T386-SX Programmer's Reference Manual
(`docs/t386-sx-prm/`).

Copyright of the Intel manuals remains with Intel Corporation; they are
kept here for private study and reference within the project.
