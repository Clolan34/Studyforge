#!/usr/bin/env python3
"""Build deterministic, original, tiny ReadForge Android import fixtures."""
from pathlib import Path
from zipfile import ZIP_STORED, ZipFile, ZipInfo

ROOT = Path(__file__).resolve().parent


def pdf_escape(text):
    return text.replace('\\', '\\\\').replace('(', '\\(').replace(')', '\\)')


def pdf(filename, page_streams):
    records = [
        b'<< /Type /Catalog /Pages 2 0 R >>',
        (f'<< /Type /Pages /Count {len(page_streams)} /Kids [' +
         ' '.join(f'{4 + i * 2} 0 R' for i in range(len(page_streams))) + '] >>').encode('ascii'),
        b'<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>',
    ]
    for i, stream in enumerate(page_streams):
        records.append(f'<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 3 0 R >> >> /Contents {5 + i * 2} 0 R >>'.encode('ascii'))
        records.append(f'<< /Length {len(stream)} >>\nstream\n'.encode('ascii') + stream + b'\nendstream')
    out = bytearray(b'%PDF-1.4\n%\x80\x81\x82\x83\n')
    offsets = [0]
    for number, payload in enumerate(records, 1):
        offsets.append(len(out))
        out += f'{number} 0 obj\n'.encode('ascii') + payload + b'\nendobj\n'
    cross = len(out)
    out += f'xref\n0 {len(offsets)}\n0000000000 65535 f \n'.encode('ascii')
    for offset in offsets[1:]:
        out += f'{offset:010d} 00000 n \n'.encode('ascii')
    out += f'trailer\n<< /Size {len(offsets)} /Root 1 0 R >>\nstartxref\n{cross}\n%%EOF\n'.encode('ascii')
    (ROOT / filename).write_bytes(out)


def text_stream(lines):
    head, *body = lines
    output = [f'BT /F1 19 Tf 72 720 Td ({pdf_escape(head)}) Tj ET', 'BT /F1 11 Tf 72 682 Td 18 TL']
    output += [f'({pdf_escape(line)}) Tj T*' for line in body]
    return ('\n'.join(output) + ' ET').encode('ascii')


def epub():
    records = [
        ('mimetype', 'application/epub+zip'),
        ('META-INF/container.xml', '''<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
 <rootfiles><rootfile full-path="OEBPS/outline.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>'''),
        ('OEBPS/outline.opf', '''<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
 <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
  <dc:identifier id="id">urn:readforge:study-fixture:v1</dc:identifier>
  <dc:title>ReadForge Sample Field Notes</dc:title><dc:language>en</dc:language>
  <meta property="dcterms:modified">2026-12-09T00:00:00Z</meta>
 </metadata>
 <manifest>
  <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
  <item id="one" href="chapters/z-first.xhtml" media-type="application/xhtml+xml"/>
  <item id="two" href="chapters/a-second.xhtml" media-type="application/xhtml+xml"/>
 </manifest>
 <spine><itemref idref="one"/><itemref idref="two"/></spine>
</package>'''),
        ('OEBPS/nav.xhtml', '''<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
<head><title>Contents</title></head><body><nav epub:type="toc"><ol>
<li><a href="chapters/z-first.xhtml">Chapter 1: Observation</a></li>
<li><a href="chapters/a-second.xhtml">Chapter 2: Review</a></li>
</ol></nav></body></html>'''),
        ('OEBPS/chapters/a-second.xhtml', '''<html xmlns="http://www.w3.org/1999/xhtml"><head><title>Review</title></head>
<body><h1>Chapter 2: Review</h1><p>Try a retrieval question without looking at the notebook.</p>
<p>The rare search phrase is copper sundial.</p></body></html>'''),
        ('OEBPS/chapters/z-first.xhtml', '''<html xmlns="http://www.w3.org/1999/xhtml"><head><title>Observation</title></head>
<body><h1>Chapter 1: Observation</h1><p>Begin with an observable description.</p>
<p>A café table is not the same as a measurement station.</p></body></html>'''),
    ]
    with ZipFile(ROOT / 'field-notes.epub', 'w') as archive:
        for name, contents in records:
            information = ZipInfo(name, (2020, 1, 1, 0, 0, 0))
            information.compress_type = ZIP_STORED
            information.external_attr = 0o644 << 16
            archive.writestr(information, contents.encode('utf-8'))


if __name__ == '__main__':
    txt = ('CHAPTER 1: ACTIVE RECALL\r\n\r\n'
           'Close the lecture notes and explain the idea in your own words.\r\n'
           'Ask one question before you reread the answer.\r\n\r\n'
           'CHAPTER 2: SPACED PRACTICE\r\n\r\n'
           'Study at the café today and practise again tomorrow.\r\n'
           'The rare search phrase is indigo notebook.\r\n')
    (ROOT / 'revision-guide.txt').write_bytes(txt.encode('utf-8-sig'))
    pdf('plant-science.pdf', [
        text_stream(['Chapter 1: Light and leaves', 'Photosynthesis converts light energy into chemical energy.',
                     'Chlorophyll absorbs some wavelengths of light.']),
        text_stream(['Chapter 2: Recall questions', 'Which leaf structures exchange gases?',
                     'The rare search phrase is silver fern.']),
    ])
    pdf('scanned-style.pdf', [b'q 0.8 g 72 270 468 430 re f 0.17 g 114 570 390 15 re f 114 540 340 8 re f Q'])
    epub()
