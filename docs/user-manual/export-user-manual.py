#!/usr/bin/env python3
"""Export the bilingual user manuals as standalone HTML documents.

The exporter intentionally uses only the Python standard library. Images are
embedded as data URLs so each HTML file can be moved or printed on its own.
"""

from __future__ import annotations

import base64
import html
import re
from pathlib import Path


MANUAL_DIR = Path(__file__).resolve().parent
ROOT = MANUAL_DIR.parent.parent
PAGE_PAIRS = (
    (MANUAL_DIR / "index.md", MANUAL_DIR / "index.html", "de"),
    (MANUAL_DIR / "index-en.md", MANUAL_DIR / "index-en.html", "en"),
    (MANUAL_DIR / "getting-started.md", MANUAL_DIR / "getting-started.html", "de"),
    (MANUAL_DIR / "getting-started-en.md", MANUAL_DIR / "getting-started-en.html", "en"),
    (MANUAL_DIR / "user-interface.md", MANUAL_DIR / "user-interface.html", "de"),
    (MANUAL_DIR / "user-interface-en.md", MANUAL_DIR / "user-interface-en.html", "en"),
    (MANUAL_DIR / "sysc-reference.md", MANUAL_DIR / "sysc-reference.html", "de"),
    (MANUAL_DIR / "sysc-reference-en.md", MANUAL_DIR / "sysc-reference-en.html", "en"),
    # Keep the complete legacy manuals available during the phased migration.
    (MANUAL_DIR / "user-manual.md", MANUAL_DIR / "user-manual.html", "de"),
    (MANUAL_DIR / "user-manual-en.md", MANUAL_DIR / "user-manual-en.html", "en"),
)
MANUALS = PAGE_PAIRS
LINK_TARGETS = {source.name: destination.name for source, destination, _ in PAGE_PAIRS}


def split_table_row(line: str) -> list[str]:
    """Split a Markdown table row without splitting pipes in code spans."""
    line = line.strip()
    if line.startswith("|"):
        line = line[1:]
    if line.endswith("|"):
        line = line[:-1]
    cells: list[str] = []
    current: list[str] = []
    in_code = False
    for char in line:
        if char == "`":
            in_code = not in_code
            current.append(char)
        elif char == "|" and not in_code:
            cells.append("".join(current).strip())
            current = []
        else:
            current.append(char)
    cells.append("".join(current).strip())
    return cells


def _safe_href(url: str) -> str:
    """Validate a link target and escape quotes for attribute context.

    The URL has already been through html.escape(quote=False), so <, >, &
    are safe. Only quotes need additional escaping for the href attribute.
    """
    # Block URLs containing quotes or event-handler patterns outright;
    # they have no legitimate place in a link target.
    if '"' in url or "'" in url or re.search(r"on\w+\s*=", url, re.IGNORECASE):
        return "#"
    # Allow anchors, absolute paths, and relative paths (including bare filenames).
    if url.startswith(("#", "/", "./", "../")):
        return url
    # Allow https URLs.
    if re.match(r"^https://[A-Za-z0-9.-]+", url):
        return url
    # Allow simple relative paths without a scheme (e.g. "page.html", "dir/file.html").
    # Block anything containing a scheme like "javascript:", "data:", etc.
    if not re.match(r"^[a-zA-Z][a-zA-Z0-9+.-]*:", url):
        return url
    # Block javascript:, data:, vbscript: and any other scheme.
    return "#"


def inline(text: str) -> str:
    """Render the small inline Markdown subset used by the manuals."""
    escaped = html.escape(text, quote=False)
    escaped = re.sub(
        r"`([^`]+)`", lambda match: "<code>" + match.group(1) + "</code>",
        escaped,
    )
    escaped = re.sub(
        r"\[([^\]]+)\]\(([^)]+)\)",
        lambda match: '<a href="' + _safe_href(match.group(2)) + '">' + match.group(1) + "</a>",
        escaped,
    )
    escaped = re.sub(r"\*\*([^*]+)\*\*", r"<strong>\1</strong>", escaped)
    return escaped


def image_html(target: str, alt: str, source: Path) -> str:
    image = (source.parent / target).resolve()
    if not image.is_file():
        raise FileNotFoundError(f"Manual image does not exist: {image}")
    encoded = base64.b64encode(image.read_bytes()).decode("ascii")
    return (
        '<figure><img src="data:image/png;base64,' + encoded + '" alt="'
        + html.escape(alt, quote=True) + '"><figcaption>'
        + html.escape(alt) + "</figcaption></figure>"
    )


def rewrite_cross_links(content: str) -> str:
    """Map local Markdown page links to their exported HTML counterparts."""
    def replace(match: re.Match[str]) -> str:
        target = match.group(1)
        path, separator, anchor = target.partition("#")
        if path in LINK_TARGETS:
            return 'href="' + LINK_TARGETS[path] + separator + anchor + '"'
        return match.group(0)

    return re.sub(r'href="([^"]+)"', replace, content)


def render(source: Path, language: str) -> str:
    lines = source.read_text(encoding="utf-8").splitlines()
    body: list[str] = []
    index = 0
    title = "Sys-O-Mat"
    while index < len(lines):
        line = lines[index]
        if not line.strip():
            index += 1
            continue
        if line.startswith("```"):
            language_name = line[3:].strip()
            index += 1
            code: list[str] = []
            while index < len(lines) and not lines[index].startswith("```"):
                code.append(lines[index])
                index += 1
            if index >= len(lines):
                raise ValueError(f"Unclosed code fence in {source}")
            index += 1
            class_attr = (
                ' class="language-' + html.escape(language_name, quote=True) + '"'
                if language_name else ""
            )
            body.append(
                "<pre><code" + class_attr + ">"
                + html.escape("\n".join(code)) + "\n</code></pre>"
            )
            continue
        if re.fullmatch(r'<a id="[A-Za-z0-9_-]+"></a>', line.strip()):
            body.append(line.strip())
            index += 1
            continue
        heading = re.match(r"^(#{1,6})\s+(.*)$", line)
        if heading:
            level = len(heading.group(1))
            text = heading.group(2)
            if level == 1:
                title = re.sub(r"[*_`]", "", text)
            body.append(f"<h{level}>{inline(text)}</h{level}>")
            index += 1
            continue
        image = re.match(r"^!\[([^]]*)\]\(([^)]+)\)\s*$", line)
        if image:
            body.append(image_html(image.group(2), image.group(1), source))
            index += 1
            continue
        if line.lstrip().startswith("|"):
            rows: list[list[str]] = []
            while index < len(lines) and lines[index].lstrip().startswith("|"):
                rows.append(split_table_row(lines[index]))
                index += 1
            if len(rows) >= 2 and all(
                re.fullmatch(r":?-{3,}:?", cell.replace(" ", ""))
                for cell in rows[1]
            ):
                header = rows[0]
                rows = rows[2:]
            else:
                header = rows[0]
                rows = rows[1:]
            table = ["<table><thead><tr>"]
            table.extend("<th>" + inline(cell) + "</th>" for cell in header)
            table.append("</tr></thead><tbody>")
            for row in rows:
                table.append("<tr>")
                table.extend("<td>" + inline(cell) + "</td>" for cell in row)
                table.append("</tr>")
            table.append("</tbody></table>")
            body.append("".join(table))
            continue
        if line.startswith("- "):
            items: list[str] = []
            while index < len(lines) and lines[index].startswith("- "):
                item_lines = [lines[index][2:]]
                index += 1
                while (
                    index < len(lines)
                    and lines[index].startswith("  ")
                    and lines[index].strip()
                ):
                    item_lines.append(lines[index].strip())
                    index += 1
                items.append("<li>" + inline(" ".join(item_lines)) + "</li>")
            body.append("<ul>" + "".join(items) + "</ul>")
            continue
        paragraph: list[str] = [line]
        index += 1
        while index < len(lines) and lines[index].strip():
            next_line = lines[index]
            if (
                next_line.startswith("```")
                or next_line.startswith("- ")
                or next_line.lstrip().startswith("|")
                or re.match(r"^#{1,6}\s+", next_line)
                or re.match(r"^!\[", next_line)
                or re.fullmatch(r'<a id="[A-Za-z0-9_-]+"></a>', next_line.strip())
            ):
                break
            paragraph.append(next_line)
            index += 1
        body.append("<p>" + inline(" ".join(paragraph)) + "</p>")
    # Keep links between exported pages usable in HTML and Swing help.
    content = rewrite_cross_links("\n".join(body))
    return f"""<!doctype html>
<html lang="{language}">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>{html.escape(title)}</title>
<style>
:root {{ color-scheme: light; }}
body {{ max-width: 1100px; margin: 2rem auto; padding: 0 1.5rem;
  font: 16px/1.5 system-ui, sans-serif; color: #17202a; }}
h1, h2, h3 {{ color: #123c69; line-height: 1.2; }}
h1 {{ border-bottom: 3px solid #123c69; padding-bottom: .4rem; }}
h2 {{ margin-top: 2.2rem; border-bottom: 1px solid #b8c4ce; padding-bottom: .25rem; }}
code {{ font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  background: #f1f4f6; padding: .1em .25em; }}
pre {{ overflow-x: auto; padding: 1rem; background: #f1f4f6;
  border: 1px solid #d5dde3; border-radius: .3rem; }}
pre code {{ padding: 0; background: transparent; }}
table {{ border-collapse: collapse; width: 100%; margin: 1rem 0; }}
th, td {{ border: 1px solid #b8c4ce; padding: .45rem .6rem;
  text-align: left; vertical-align: top; }}
th {{ background: #e8eef3; }}
figure {{ margin: 1.5rem 0; }}
img {{ display: block; max-width: 100%; height: auto;
  border: 1px solid #b8c4ce; }}
figcaption {{ margin-top: .4rem; color: #52606d; font-size: .9rem; }}
a {{ color: #075aa8; }}
@media print {{ body {{ max-width: none; margin: 0; }} a {{ color: inherit; }}
  figure, table, pre {{ break-inside: avoid; }} }}
</style>
</head>
<body>
{content}
</body>
</html>
"""


def main() -> None:
    for source, destination, language in MANUALS:
        destination.write_text(render(source, language), encoding="utf-8")
        print(f"exported {destination.relative_to(ROOT)}")


if __name__ == "__main__":
    main()
