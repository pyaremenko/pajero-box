#!/usr/bin/env python3
"""Render Markdown docs into one printable PDF (needs python-markdown and chromium/google-chrome).

Usage: python3 scripts/docs_pdf.py out.pdf docs/INSTALL.md docs/APP.md ...
"""
import html
import os
import re
import shutil
import subprocess
import sys
import tempfile

import markdown

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

CSS = """
@page { size: A4; margin: 16mm 15mm 18mm 15mm; }
body { font-family: Inter, -apple-system, 'Segoe UI', Roboto, 'Noto Sans', sans-serif; font-size: 10.5pt;
       line-height: 1.45; color: #1c1c1e; }
h1 { font-size: 21pt; margin: 0 0 8pt; page-break-before: always; }
h1.first, .cover + h1 { page-break-before: avoid; }
h2 { font-size: 14pt; margin: 18pt 0 6pt; border-bottom: 1px solid #e5e5ea; padding-bottom: 3pt; }
h3 { font-size: 12pt; margin: 14pt 0 4pt; }
code { font-family: ui-monospace, Menlo, Consolas, monospace; font-size: 9pt; background: #f2f2f7;
       padding: 1px 4px; border-radius: 4px; }
pre { background: #f2f2f7; padding: 8pt 10pt; border-radius: 8px; overflow-x: hidden; white-space: pre-wrap; }
pre code { background: none; padding: 0; }
table { border-collapse: collapse; width: 100%; margin: 8pt 0; font-size: 9.5pt; page-break-inside: avoid; }
th, td { border: 1px solid #d1d1d6; padding: 4pt 6pt; text-align: left; vertical-align: top; }
th { background: #f2f2f7; }
blockquote { margin: 8pt 0; padding: 6pt 10pt; background: #fff4e5; border-left: 4px solid #ff9f0a;
             border-radius: 6px; }
img { max-width: 100%; page-break-inside: avoid; }
td img { max-width: 260px; }
a { color: #0a66d6; text-decoration: none; }
.cover { height: 240mm; page-break-after: always; display: flex; flex-direction: column; justify-content: center; }
.cover .t { font-size: 34pt; font-weight: 800; }
.cover .s { font-size: 14pt; color: #636366; margin-top: 8pt; }
.cover .n { font-size: 10pt; color: #8e8e93; margin-top: 40pt; max-width: 140mm; }
"""


def main():
    out, docs = sys.argv[1], sys.argv[2:]
    browser = shutil.which('chromium') or shutil.which('google-chrome') or shutil.which('chromium-browser')
    if not browser:
        sys.exit('chromium / google-chrome not found')
    parts = []
    for d in docs:
        path = os.path.join(ROOT, d)
        src = open(path, encoding='utf-8').read()
        base = os.path.dirname(path)
        # images and links relative to the doc -> absolute file:// (images) / plain text (links to other docs)
        src = re.sub(r'!\[([^\]]*)\]\((?!https?:)([^)]+)\)',
                     lambda m: '![%s](file://%s)' % (m.group(1), os.path.abspath(os.path.join(base, m.group(2)))), src)
        parts.append(markdown.markdown(src, extensions=['tables', 'fenced_code', 'sane_lists']))
    ver = ''
    g = open(os.path.join(ROOT, 'android/pajero-sound/build.gradle'), encoding='utf-8').read()
    m = re.search(r"versionName '([^']+)'", g)
    if m:
        ver = m.group(1)
    cover = ('<div class="cover"><div class="t">Pajero Box</div>'
             '<div class="s">Керування штатним підсилювачем Rockford Fosgate з магнітоли Teyes CC3. Pajero Sound %s</div>'
             '<div class="n">Неофіційний некомерційний проєкт, ліцензія MIT. Rockford Fosgate є торговельною маркою Rockford '
             'Corporation. Файли .iap містять стокову прошивку Hiworld, яка не поширюється за ліцензією MIT (див. NOTICE.md). '
             'Систему перевірено на автомобілі Pajero IV 2007 року з магнітолою Teyes CC3 і канбоксом Hiworld MT08.</div></div>') % html.escape(ver)
    doc = '<!DOCTYPE html><html lang="uk"><head><meta charset="utf-8"><title>Pajero Box. Інструкція</title><style>%s</style></head><body>%s%s</body></html>' % (
        CSS, cover, '\n'.join(parts))
    with tempfile.TemporaryDirectory() as tmp:
        page = os.path.join(tmp, 'doc.html')
        open(page, 'w', encoding='utf-8').write(doc)
        subprocess.run([browser, '--headless', '--disable-gpu', '--no-pdf-header-footer',
                        '--allow-file-access-from-files', '--print-to-pdf=' + os.path.abspath(out), 'file://' + page],
                       check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    print(out)


if __name__ == '__main__':
    main()
