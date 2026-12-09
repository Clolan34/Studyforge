"""SQLite smoke tests against the shipped native Kotlin schema, not an Android instrumentation run."""
import re
import sqlite3
import unittest
import unicodedata
from pathlib import Path

KOTLIN = (Path(__file__).resolve().parents[1] /
          'android/app/src/main/kotlin/com/readforge/app/LibraryStore.kt').read_text()
TABLES = re.findall(r'db\.execSQL\("""\s*(CREATE TABLE.*?)"""\.trimIndent\(\)\)', KOTLIN, re.S)
INDEXES = re.findall(r'db\.execSQL\("(CREATE INDEX[^"]+)"\)', KOTLIN)
PROGRESS = re.search(r'compileStatement\("""\s*(UPDATE documents.*?)"""\.trimIndent\(\)\)', KOTLIN, re.S)[1]
MATCH = re.search(r'val match = "([^"]+)"', KOTLIN)[1]


def fold(value):
    return ' '.join(unicodedata.normalize('NFKC', value).lower().split())


class LibrarySqlTests(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(':memory:')
        self.db.execute('PRAGMA foreign_keys = ON')
        self.db.execute('PRAGMA secure_delete = ON')
        self.assertEqual(len(TABLES), 4)
        for statement in TABLES + INDEXES:
            self.db.execute(statement)
        self.doc('alpha', 'Plant Course', 'alpha.pdf', 'a' * 64)
        self.page('alpha', 0, 'Chapter 1', 'Photosynthesis is here.')
        self.page('alpha', 1, 'Chapter 2', 'The rare phrase is silver  \n fern.')

    def tearDown(self):
        self.db.close()

    def doc(self, id, title, filename, sha, pages=2):
        self.db.execute('INSERT INTO documents(id,title,search_title,kind,filename,size,sha256,page_count,updated_at) VALUES(?,?,?,?,?,?,?,?,?)',
                        (id, title, fold(title), 'pdf', filename, 123, sha, pages, 0))

    def page(self, id, index, title, body):
        label = f'Page {index + 1}'
        self.db.execute('INSERT INTO pages(document_id,page_index,title,body,label,search_title,search_body) VALUES(?,?,?,?,?,?,?)',
                        (id, index, title, body, label, fold(title + ' ' + label), fold(body)))

    def test_duplicate_hash_rolls_back_and_never_creates_second_row(self):
        with self.assertRaises(sqlite3.IntegrityError):
            self.doc('different-id', 'Duplicate', 'new-copy.pdf', 'a' * 64)
        self.assertEqual(self.db.execute('SELECT id FROM documents').fetchall(), [('alpha',)])

    def test_progress_clamps_page_and_redundant_update_is_ignored(self):
        def update(p, s, stamp):
            return self.db.execute(PROGRESS, (p,p,p,s,stamp,'alpha',p,p,p,s)).rowcount
        self.assertEqual(update(1, 4, 20), 1)
        self.assertEqual(update(1, 4, 25), 0)
        self.assertEqual(self.db.execute('SELECT current_page,current_sentence,updated_at FROM documents').fetchone(), (1,4,20))
        self.assertEqual(update(-1, 91, 30), 1)
        self.assertEqual(self.db.execute('SELECT current_page,current_sentence,updated_at FROM documents').fetchone(), (0,0,30))
        self.assertEqual(update(999, -10, 40), 1)
        self.assertEqual(self.db.execute('SELECT current_page,current_sentence FROM documents').fetchone(), (1,0))

    def test_marks_deduplicate_by_position_text_and_foreign_key_cascades(self):
        mk = 'INSERT INTO marks(document_id,page_index,sentence,note,created_at) VALUES(?,?,?,?,?)'
        self.db.execute(mk, ('alpha',1,4,'',100))
        self.db.execute(mk, ('alpha',1,4,'My mark',100))
        with self.assertRaises(sqlite3.IntegrityError):
            self.db.execute(mk, ('alpha',1,4,'My mark',110))
        with self.assertRaises(sqlite3.IntegrityError):
            self.db.execute(mk, ('alpha',7,4,'',100))
        self.db.execute('DELETE FROM documents WHERE id=?', ('alpha',))
        self.assertEqual(self.db.execute('SELECT COUNT(*) FROM pages').fetchone()[0], 0)
        self.assertEqual(self.db.execute('SELECT COUNT(*) FROM marks').fetchone()[0], 0)

    def test_folder_removal_does_not_remove_documents(self):
        folder = self.db.execute('INSERT INTO folders(name,search_name,created_at) VALUES (?,?,0)',
                                 ('Revision','revision')).lastrowid
        self.db.execute('UPDATE documents SET folder_id=? WHERE id=?', (folder,'alpha'))
        self.db.execute('DELETE FROM folders WHERE id=?', (folder,))
        self.assertEqual(self.db.execute('SELECT id,folder_id FROM documents').fetchall(), [('alpha',None)])
        self.assertEqual(self.db.execute('SELECT COUNT(*) FROM pages').fetchone()[0], 2)

    def test_search_matches_text_across_line_breaks_and_document_title_and_never_wildcards(self):
        def search(q):
            query = fold(q)
            return self.db.execute(f'SELECT p.page_index FROM pages p JOIN documents d ON d.id=p.document_id WHERE {MATCH} ORDER BY p.page_index',
                                   (query,query,query)).fetchall()
        self.assertEqual(search('Silver fern'), [(1,)])
        self.assertEqual(search('plant course'), [(0,)])
        self.assertEqual(search('chapter 2'), [(1,)])
        self.assertEqual(search('%'), [])
        self.assertEqual(search("' OR 1=1 --"), [])


if __name__ == '__main__':
    unittest.main()
