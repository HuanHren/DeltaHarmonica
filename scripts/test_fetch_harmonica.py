import csv
import io
import json
import tempfile
import unittest
import zipfile
from pathlib import Path

import fetch_harmonica as fetch


def archive(files):
    data = io.BytesIO()
    with zipfile.ZipFile(data, "w") as z:
        for name, body in files.items():
            z.writestr(name, body)
    return data.getvalue()


class CatalogTests(unittest.TestCase):
    def test_shushu_export_links_only_exact_app_titles_and_retains_variants(self):
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            fetch.write_report({"songs": [
                dict(source="shushu", title="练习", artist="A", url="page1"),
                dict(source="shushu", title="练习", artist="B", url="page2"),
                dict(source="shushu", title="练习（片段）", url="page3"),
                dict(source="tdhp", title="练习（片段）", file="练习.txt", url="score"),
            ]}, folder)
            file = folder / "shushu.csv"
            self.assertTrue(file.exists())
            with file.open(encoding="utf-8-sig") as f:
                rows = list(csv.DictReader(f))
            self.assertEqual([r["TDHP 同名曲谱"] for r in rows], ["score", "score", ""])
            self.assertEqual([r["详情页"] for r in rows], ["page1", "page2", "page3"])

    def test_browser_rows_extend_public_results_by_id_without_importing_account_state(self):
        url = "https://shushu.fan/fun/harmonica/"
        extra = [{"url": url + "a"*32, "title": "风", "likes": "123", "session": "secret"},
                 {"url": url + "b"*32, "title": "风", "duration": "1:30"}]
        rows = fetch.merge_shushu([{"title": "风", "url": url + "a"*32, "bpm": 80}], extra)
        self.assertEqual(len(rows), 2)
        self.assertEqual(rows[0]["bpm"], 80)
        self.assertEqual(rows[0]["likes"], "123")
        self.assertNotIn("secret", str(rows))
        with self.assertRaises(ValueError):
            fetch.merge_shushu([], [{"url": "https://example.org/", "title": "wrong"}])

    def test_shushu_distinguishes_total_from_first_page_and_omits_account_data(self):
        song = dict(songId="a" * 32, title='风 "A"', durationMs=1250,
                    bpm=79.99999, authorName="投稿者", authorAvatar="private")
        props = json.dumps(dict(initialSongs=[song], initialTotal=700, isLoggedIn=True))
        html = "<script>self.__next_f.push(" + json.dumps([1, "18:" + props]) + ")</script>"
        rows, total = fetch.shushu(html)
        self.assertEqual(total, 700)
        self.assertEqual(len(rows), 1)
        self.assertEqual(rows[0]["title"], '风 "A"')
        self.assertEqual(rows[0]["bpm"], 80)
        self.assertNotIn("private", str(rows))
        self.assertEqual(rows[0]["url"], "https://shushu.fan/fun/harmonica/" + "a" * 32)

    def test_shuplay_preserves_same_title_and_separates_sponsor_variants(self):
        part = ('<article class="song"><h3><a href="/scores/scan-abc.html">A&amp;B</a></h3>'
                '<p>作者<span> / </span><a href="/categories/c.html">类别</a></p>'
                '<span class="song-tag">公开</span></article>')
        rows = fetch.shuplay(part + part.replace('tag">公开', 'tag paid">赞助'))
        self.assertEqual([s["title"] for s in rows], ["A&B", "A&B"])
        self.assertEqual([s["access"] for s in rows], ["公开", "赞助"])
        self.assertEqual(rows[0]["url"], "https://shuplay.cn/scores/scan-abc.html")

    def test_only_indexes_public_song_pages(self):
        rows = fetch.precision('<a href="/song/test.mid"><span class="t">歌</span></a>'
                               '<a href="/deltamusic/get"><span class="t">下载</span></a>')
        self.assertEqual([s["title"] for s in rows], ["歌"])
        self.assertEqual(rows[0]["url"], "https://precisionmidi.cloud/song/test.mid")
        rows = fetch.jiko('<span class="seo-song-name">风</span>'
                          '<span class="seo-song-meta">作者 · 1=D · 4/4 · 90 BPM · 贡献 甲</span>')
        self.assertEqual((rows[0]["artist"], rows[0]["bpm"]), ("作者", 90))

    def test_archive_only_retains_actual_score_files(self):
        score = "@format=DHScore/1\n@title=练习\n@bpm=121.19\n@gap=25\n\n1 2 3\n"
        data = archive({"repo/src/DeltaHarmonica/scores/练习.txt": score,
                        "repo/src/DeltaHarmonica/scores/../other.txt": score,
                        "repo/src/DeltaHarmonica/scores/bad.txt": "登录提示",
                        "repo/app.exe": "ignore"})
        with tempfile.TemporaryDirectory() as tmp:
            rows = fetch.tdhp(data, Path(tmp))
            self.assertEqual([(r["title"], r["bpm"]) for r in rows], [("练习", 121.19)])
            with zipfile.ZipFile(Path(tmp) / "tdhp.zip") as z:
                self.assertEqual(z.namelist(), ["练习.txt"])
                self.assertEqual(z.read("练习.txt").decode(), score)

    def test_manifest_uses_version_id_and_retains_permissions(self):
        item = dict(file="one.txt", catalog_id="one", title="曲", work_id="w",
                    redistribution="permission-unconfirmed")
        rows = fetch.airnote({"songs": [item, dict(item, file="two.txt", catalog_id="two")]})
        self.assertEqual(len(rows), 2)
        self.assertNotEqual(rows[0]["url"], rows[1]["url"])
        self.assertEqual(rows[0]["access"], "permission-unconfirmed")

    def test_partial_failure_preserves_other_results_and_excel_safe_title(self):
        payload = {"=1+2": {"bpm": 96, "category": "练习", "notes": [["C4", 1]]},
                   "风": {"bpm": 95, "category": "练习", "jianpu": "1 2", "tonic": "C4"}}
        def download(url):
            return json.dumps(payload).encode() if url.endswith("songs.json") else b"<html>login</html>"

        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            report = fetch.collect(["shuplay", "yansuan"], folder, download=download)
            self.assertIn("shuplay", report["errors"])
            self.assertEqual(len(report["songs"]), 2)
            with (folder / "catalog.csv").open(encoding="utf-8-sig") as f:
                self.assertEqual(next(csv.DictReader(f))["title"], "'=1+2")
            data = json.loads((folder / "catalog.json").read_text(encoding="utf-8"))
            self.assertEqual(data["songs"][0]["title"], "=1+2")
            self.assertNotIn("jianpu", data["songs"][1])
            self.assertFalse((folder / "yansuan.json").exists())


if __name__ == "__main__":
    unittest.main()
