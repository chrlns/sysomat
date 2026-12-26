# Build the Teneon T386-SX Programmer's Reference Manual.
# Requires LuaLaTeX (texlive-luatex); pdflatex also works.
LATEX ?= lualatex
MAIN  := main

.PHONY: all clean
all: $(MAIN).pdf

$(MAIN).pdf: $(MAIN).tex $(wildcard chapters/*.tex) $(wildcard appendices/*.tex)
	$(LATEX) -interaction=nonstopmode $(MAIN).tex
	$(LATEX) -interaction=nonstopmode $(MAIN).tex

clean:
	rm -f $(MAIN).aux $(MAIN).log $(MAIN).toc $(MAIN).out $(MAIN).pdf
