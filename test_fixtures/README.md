# ReadForge import test fixtures

These small, original test documents include no private or copyrighted course material. Run `python3 test_fixtures/make_fixtures.py` from the project (or call the script by absolute path) to regenerate the same bytes.

| File | Expected behavior |
| --- | --- |
| `revision-guide.txt` | Handles UTF-8 BOM/CRLF; read `ACTIVE RECALL`, `SPACED PRACTICE`, `café`; find `indigo notebook`. |
| `plant-science.pdf` | Two pages of selectable text, in order; find `silver fern` on page 2 (zero-based index 1). |
| `field-notes.epub` | Read EPUB spine order (Observation before Review), not ZIP filename order; find `copper sundial` in chapter 2. |
| `scanned-style.pdf` | Valid one-page PDF with graphics and no selectable text. The importer should report that OCR is needed rather than inventing text. |

Import the same file twice to verify that it resolves to the original library entry. In the PDF, mark the second page, reopen it, and verify the marker and reading progress survive.
