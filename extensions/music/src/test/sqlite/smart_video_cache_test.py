"""Exercise the production schema in native SQLite outside Android."""
import re
import sqlite3
import tempfile
import unittest
from pathlib import Path

source = (
    Path(__file__).resolve().parents[2]
    / "main/java/app/morphe/extension/music/patches/SmartVideoCache.java"
).read_text(encoding="utf-8")
create = re.search(r'"""\s*(CREATE TABLE verified_links .*?)\s*"""', source, re.S)[1]
alter = re.search(r'"(ALTER TABLE verified_links ADD COLUMN offset_ms INTEGER)"', source)[1]
indexes = re.findall(r'"(CREATE INDEX IF NOT EXISTS cache_by_[^"]+)"', source)


class SmartVideoCacheSchemaTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.path = Path(directory.name) / "smart_video_cache.db"

    def open(self):
        db = sqlite3.connect(self.path)
        self.addCleanup(db.close)
        return db

    def insert(self, db, video="BBBBBBBBBBB", manual=0, verified=1):
        db.execute(
            """INSERT INTO verified_links
               (audio_id, video_id, video_type, title, artist, artist_id, audio_ms,
                video_ms, source, evidence, saved_at, verified_at, manual)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            ("AAAAAAAAAAA", video, "MUSIC_VIDEO_TYPE_OMV", "Song", "Artist", "artist-id",
             190_000, 200_000, "MUSIC", "verified_player_mv", 1, verified, manual),
        )

    def test_multiple_video_links_survive_reopen_and_manual_row_is_preferred(self):
        db = self.open()
        db.execute(create)
        for index in indexes:
            db.execute(index)
        self.insert(db, manual=1)
        self.insert(db, video="CCCCCCCCCCC", verified=2)
        db.commit()
        db.close()
        db = self.open()
        sql = """SELECT video_id FROM verified_links WHERE audio_id = ? AND active = 1
                 ORDER BY manual DESC, verified_at DESC, audio_id, video_id LIMIT 2"""
        self.assertEqual([("BBBBBBBBBBB",), ("CCCCCCCCCCC",)],
                         db.execute(sql, ("AAAAAAAAAAA",)).fetchall())
        self.assertIn("cache_by_audio", str(db.execute("EXPLAIN QUERY PLAN " + sql,
                                                       ("AAAAAAAAAAA",)).fetchall()))
        reverse = "SELECT audio_id FROM verified_links WHERE video_id = ? AND active = 1"
        for video in ("BBBBBBBBBBB", "CCCCCCCCCCC"):
            self.assertEqual([("AAAAAAAAAAA",)], db.execute(reverse, (video,)).fetchall())
        result = db.execute(
            "UPDATE verified_links SET title = ? WHERE audio_id = ? AND video_id = ? AND manual = 0",
            ("Replacement", "AAAAAAAAAAA", "BBBBBBBBBBB"),
        )
        self.assertEqual(0, result.rowcount)
        db.execute("UPDATE verified_links SET active = 0 WHERE audio_id = ? AND video_id = ?",
                   ("AAAAAAAAAAA", "CCCCCCCCCCC"))
        self.assertEqual([("BBBBBBBBBBB",)], db.execute(sql, ("AAAAAAAAAAA",)).fetchall())

    def test_migration_preserves_data_and_rolls_back_on_schema_error(self):
        db = self.open()
        db.execute(create.replace("offset_ms INTEGER, ", ""))
        self.insert(db, manual=1)
        db.commit()
        with self.assertRaises(sqlite3.OperationalError):
            with db:
                db.execute("BEGIN")
                db.execute(alter)
                db.execute("SELECT missing_column FROM verified_links")
        self.assertNotIn("offset_ms", [column[1] for column in db.execute(
            "PRAGMA table_info(verified_links)")])
        with db:
            db.execute(alter)
            for index in indexes:
                db.execute(index)
        self.assertEqual([("BBBBBBBBBBB", 1, None, 1, 1)], db.execute(
            "SELECT video_id, manual, offset_ms, saved_at, verified_at FROM verified_links"
        ).fetchall())


if __name__ == "__main__":
    unittest.main()
