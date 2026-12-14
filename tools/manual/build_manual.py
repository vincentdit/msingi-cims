#!/usr/bin/env python3
"""
b350: turns Document 08 (the User Manual, .docx) into what CIMS prints as each reader's manual: chapters and sections as XHTML in
backend/src/main/resources/manual/manual.json, and the screenshots, made smaller, in backend/src/main/resources/manual/img/.
Run again after Document 08 changes:

    python tools/manual/build_manual.py docs/08_User_Manual_College_Institution_Management_System.docx

Needs python-docx and Pillow (pip install python-docx pillow).
"""
import io
import json
import os
import re
import sys
from html import escape

from docx import Document
from docx.oxml.ns import qn
from docx.table import Table
from docx.text.paragraph import Paragraph
from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OUT = os.path.join(ROOT, 'backend', 'src', 'main', 'resources', 'manual')
SKIP = ('Document Control', 'Current System Status')   # the document's own control pages are not for readers
MAX_WIDTH = 1100


def numbering_kinds(doc):
    """numId -> 'ol' or 'ul', from the numbering part."""
    kinds = {}
    try:
        part = doc.part.numbering_part.element
    except Exception:
        return kinds
    abstract = {}
    for a in part.findall(qn('w:abstractNum')):
        fmt = a.find('.//' + qn('w:numFmt'))
        abstract[a.get(qn('w:abstractNumId'))] = 'ol' if fmt is not None and fmt.get(qn('w:val')) == 'decimal' else 'ul'
    for n in part.findall(qn('w:num')):
        ref = n.find(qn('w:abstractNumId'))
        kinds[n.get(qn('w:numId'))] = abstract.get(ref.get(qn('w:val')) if ref is not None else None, 'ul')
    return kinds


def runs_html(p):
    out = []
    for r in p.iter_inner_content() if hasattr(p, 'iter_inner_content') else p.runs:
        runs = r.runs if hasattr(r, 'runs') and not hasattr(r, 'bold') else [r]
        for run in runs:
            t = run.text
            if not t:
                continue
            t = escape(t)
            if run.bold:
                t = '<b>' + t + '</b>'
            if run.italic:
                t = '<i>' + t + '</i>'
            out.append(t)
    return ''.join(out).replace('\n', '<br/>')


def images_of(p):
    ids = []
    for blip in p._p.iter(qn('a:blip')):
        rid = blip.get(qn('r:embed'))
        if rid:
            ids.append(rid)
    return ids


def save_image(doc, rid, done):
    part = doc.part.related_parts.get(rid)
    if part is None:
        return None
    name = os.path.splitext(os.path.basename(part.partname))[0]
    if name in done:
        return done[name]
    try:
        im = Image.open(io.BytesIO(part.blob))
        im.load()
    except Exception:
        return None
    if im.width < 40 or im.height < 40:
        return None
    if im.mode not in ('RGB', 'L'):
        bg = Image.new('RGB', im.size, (255, 255, 255))
        bg.paste(im, mask=im.split()[-1] if im.mode in ('RGBA', 'LA') else None)
        im = bg
    if im.width > MAX_WIDTH:
        im = im.resize((MAX_WIDTH, round(im.height * MAX_WIDTH / im.width)), Image.LANCZOS)
    file = name + '.jpg'
    im.save(os.path.join(OUT, 'img', file), 'JPEG', quality=72, optimize=True, progressive=True)
    done[name] = file
    return file


def table_html(t, doc, done):
    """A table; one that holds screenshots (figures side by side, as on the phone pages) is laid out as those figures."""
    pics = [(c, [save_image(doc, rid, done) for p in c.paragraphs for rid in images_of(p)]) for r in t.rows for c in r.cells]
    if any(f for _, fs in pics for f in fs):
        cells, seen = [], set()
        for c, fs in pics:
            if id(c._tc) in seen:
                continue
            seen.add(id(c._tc))
            imgs = ''.join('<img src="manual-img:%s"/>' % f for f in fs if f)
            text = '<br/>'.join(runs_html(p) for p in c.paragraphs if p.text.strip())
            if imgs or text:
                cells.append('<td>%s%s</td>' % (imgs, '<div class="caption">%s</div>' % text if text else ''))
        return '<table class="figs"><tr>' + ''.join(cells) + '</tr></table>'
    rows = []
    for i, r in enumerate(t.rows):
        cells = []
        seen = set()
        for c in r.cells:
            if id(c._tc) in seen:
                continue
            seen.add(id(c._tc))
            text = '<br/>'.join(runs_html(p) for p in c.paragraphs if p.text.strip())
            tag = 'th' if i == 0 else 'td'
            cells.append('<%s>%s</%s>' % (tag, text, tag))
        rows.append('<tr>' + ''.join(cells) + '</tr>')
    return '<table class="grid">' + ''.join(rows) + '</table>'


def blocks(doc):
    body = doc.element.body
    for child in body.iterchildren():
        if child.tag == qn('w:p'):
            yield Paragraph(child, doc)
        elif child.tag == qn('w:tbl'):
            yield Table(child, doc)


def main(path):
    os.makedirs(os.path.join(OUT, 'img'), exist_ok=True)
    for f in os.listdir(os.path.join(OUT, 'img')):
        os.remove(os.path.join(OUT, 'img', f))
    doc = Document(path)
    kinds = numbering_kinds(doc)
    done = {}
    chapters, chapter, section = [], None, None
    html = []
    list_kind = None

    def target():
        return section if section is not None else chapter

    def flush():
        nonlocal html, list_kind
        if list_kind:
            html.append('</%s>' % list_kind)
            list_kind = None
        t = target()
        if t is not None:
            t['html'] += ''.join(html)
        html = []

    skipping = False
    for b in blocks(doc):
        if isinstance(b, Table):
            if chapter is None or skipping:
                continue
            if list_kind:
                html.append('</%s>' % list_kind)
                list_kind = None
            html.append(table_html(b, doc, done))
            continue
        style = b.style.name if b.style is not None else ''
        text = b.text.strip()
        if style == 'Heading 1':
            flush()
            skipping = text.startswith(SKIP)
            section = None
            if skipping:
                chapter = None
                continue
            m = re.match(r'^(\d+|Appendix [A-Z])\.?\s', text)
            key = m.group(1).replace('Appendix ', 'APP-') if m else text
            chapter = {'key': key, 'title': text, 'html': '', 'sections': []}
            chapters.append(chapter)
            continue
        if style == 'Heading 2':
            flush()
            if chapter is None or skipping:
                section = None
                continue
            m = re.match(r'^(\d+\.\d+)\s', text)
            section = {'key': m.group(1) if m else text, 'title': text, 'html': ''}
            chapter['sections'].append(section)
            continue
        if chapter is None or skipping or style.startswith('toc') or style == 'table of figures':
            continue
        pics = images_of(b)
        num = b._p.find('.//' + qn('w:numId'))
        kind = kinds.get(num.get(qn('w:val'))) if num is not None else ('ul' if style == 'List Paragraph' else None)
        if pics:
            if list_kind:
                html.append('</%s>' % list_kind)
                list_kind = None
            for rid in pics:
                f = save_image(doc, rid, done)
                if f:
                    html.append('<div class="fig"><img src="manual-img:%s"/></div>' % f)
            if text:
                html.append('<p>%s</p>' % runs_html(b))
            continue
        if not text:
            continue
        if style == 'Caption':
            if list_kind:
                html.append('</%s>' % list_kind)
                list_kind = None
            html.append('<p class="caption">%s</p>' % re.sub(r'^(Figure|Table)\s*\d*\s*:\s*', '', runs_html(b)))
            continue
        if kind:
            if list_kind != kind:
                if list_kind:
                    html.append('</%s>' % list_kind)
                html.append('<%s>' % kind)
                list_kind = kind
            html.append('<li>%s</li>' % runs_html(b))
            continue
        if list_kind:
            html.append('</%s>' % list_kind)
            list_kind = None
        html.append('<p>%s</p>' % runs_html(b))
    flush()
    version = None
    for t in doc.tables:
        if len(t.columns) >= 2 and t.rows and t.rows[0].cells[0].text.strip() == 'Version':
            last = [r for r in t.rows[1:] if r.cells[0].text.strip()]
            if last:
                version = last[-1].cells[0].text.strip() + ' (' + last[-1].cells[1].text.strip() + ')'
    with open(os.path.join(OUT, 'manual.json'), 'w', encoding='utf-8') as f:
        json.dump({'source': os.path.basename(path), 'version': version, 'chapters': chapters}, f, ensure_ascii=False)
    size = sum(os.path.getsize(os.path.join(OUT, 'img', x)) for x in os.listdir(os.path.join(OUT, 'img')))
    print('%d chapters, %d sections, %d images (%.1f MB), version %s' % (len(chapters), sum(len(c['sections']) for c in chapters), len(done),
                                                                      size / 1e6, version))


if __name__ == '__main__':
    main(sys.argv[1] if len(sys.argv) > 1 else os.path.join(ROOT, 'docs', '08_User_Manual_College_Institution_Management_System.docx'))
