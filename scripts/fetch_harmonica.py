"""三角洲口琴曲库索引。默认只保存公开元数据，用 --save-scores 另存开放下载的文件。"""

import argparse
import csv
import html
import io
import json
import re
import sys
import time
import zipfile
from datetime import datetime
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import quote
from urllib.request import Request, urlopen


OUTPUT = Path(__file__).resolve().parents[1] / "exports" / "harmonica"
SITES = {
    "shushu": "https://shushu.fan/fun/harmonica",
    "shuplay": "https://shuplay.cn/scores.html",
    "precision": "https://precisionmidi.cloud/game/deltaforce",
    "jiko": "https://jiko-official.top/delta/",
    "tdhp": "https://codeload.github.com/KanzakiD/To-DeltaHarmonicaPlayer/zip/refs/heads/main",
    "airnote": "https://raw.githubusercontent.com/Atetra2007/airnote/main/scores/bundled/manifest.json",
    "yansuan": "https://raw.githubusercontent.com/yansuan212/delta-harmonica-bot/main/songs.json",
    "scoreboard": "https://zhichucen.github.io/DeltaHarmonica/library/index.json",
}


def read_url(url):
    req = Request(url, headers={"User-Agent": "DeltaHarmonica/1.0 (catalog research)"})
    for attempt in range(2):
        try:
            with urlopen(req, timeout=35) as response:
                data = response.read(12_000_001)
                if len(data) > 12_000_000:
                    raise ValueError("响应超过 12 MB")
                return data
        except HTTPError as exc:
            if attempt or exc.code not in (502, 503, 504, 522):
                raise
        except OSError:
            if attempt:
                raise
        time.sleep(2)


def merge_shushu(first, extra):
    by_url = {row["url"]: row for row in first}
    for entry in extra:
        url = entry["url"]
        if not re.fullmatch(re.escape(SITES["shushu"]) + "/[a-f0-9]{32}", url) or not entry["title"]:
            raise ValueError("无效的鼠鼠工具详情链接或标题")
        row = by_url.setdefault(url, dict(url=url, access="网页详情"))
        for key in ("title", "artist", "duration", "likes", "favorites", "difficulty"):
            if isinstance(entry.get(key), str) and entry[key]:
                row[key] = entry[key]
    return list(by_url.values())


def scroll_catalog(page, total):
    from playwright.sync_api import TimeoutError as BrowserTimeout

    links = page.locator('li div > a[href^="/fun/harmonica/"]')
    links.first.wait_for(timeout=16000)
    retries = 0
    for _ in range(60):
        size = links.count()
        if size >= total:
            break
        retry = page.get_by_text("加载失败，点击重试", exact=True)
        if retry.is_visible():
            if retries >= 2:
                break
            page.wait_for_timeout(4000)
            if not retry.is_visible():
                continue
            try:
                retry.click(timeout=3500)
            except BrowserTimeout:
                continue
            retries += 1
        else:
            links.last.evaluate("a => a.scrollIntoView({block:'center'})")
        for _ in range(50):
            page.wait_for_timeout(500)
            if links.count() > size:
                retries = 0
                page.wait_for_timeout(1800)
                break
            if retry.is_visible():
                break
        else:
            break
    return links.evaluate_all("""anchors => anchors.map(a => {
        const li = a.closest("li");
        const info = li.querySelectorAll("p > span");
        return {url: a.href, title: a.innerText.trim(),
                difficulty: a.nextElementSibling?.innerText || "",
                artist: info[0]?.innerText.trim() || "", duration: info[1]?.innerText.trim() || "",
                likes: li.querySelector('[title="点赞"]')?.innerText || "",
                favorites: li.querySelector('[title="收藏"]')?.innerText || ""};
    })""")


def browser_catalog():
    from playwright.sync_api import sync_playwright

    with sync_playwright() as pw:
        browser = pw.chromium.launch(channel="chrome", headless=False)
        page = browser.new_page(locale="zh-CN")
        page.goto("https://shushu.fan/", wait_until="domcontentloaded")
        input("请在新窗口登录鼠鼠工具，完成后回到终端按回车。")
        page.goto(SITES["shushu"], wait_until="domcontentloaded")
        _, total = shushu(page.content())
        return scroll_catalog(page, total or 3600)


def shushu(text):
    # The first page is JSON embedded in a Next.js HTML response. Never run scripts.
    for block in re.findall(r'<script[^>]*>self\.__next_f\.push\((.*?)\)</script>', text, re.S):
        if "initialSongs" not in block:
            continue
        props = json.loads(block)[1]
        match = re.search(r'"initialSongs"\s*:\s*', props)
        if not match:
            continue
        songs, _ = json.JSONDecoder().raw_decode(props, match.end())
        total = re.search(r'"initialTotal"\s*:\s*(\d+)', props)
        rows = []
        for item in songs:
            if not re.fullmatch("[a-f0-9]{32}", item["songId"]):
                raise ValueError("无效曲目 ID")
            rows.append(dict(title=item["title"], artist=item.get("authorName"),
                             bpm=round(item.get("bpm") or 0, 2) or None,
                             duration_ms=item.get("durationMs"), difficulty=item.get("difficulty"),
                             url=SITES["shushu"] + "/" + item["songId"], access="网页详情"))
        return rows, int(total[1]) if total else None
    raise ValueError("未找到鼠鼠工具首屏目录")


def field(pattern, text):
    match = re.search(pattern, text, re.S)
    return html.unescape(match[1]).strip() if match else ""


def shuplay(text):
    rows = []
    for block in re.findall(r'<article class="song"[^>]*>(.*?)</article>', text, re.S):
        path = field(r'href="(/scores/[^"]+\.html)"', block)
        title = field(r'<h3>\s*<a[^>]*>(.*?)</a>', block)
        if path and title:
            rows.append(dict(title=title, url="https://shuplay.cn" + path,
                             artist=field(r'<p>([^<]+)', block),
                             category=field(r'href="/categories/[^"]+">([^<]+)', block),
                             access=field(r'class="song-tag[^"]*">([^<]+)', block)))
    return rows


def precision(text):
    rows = []
    for path, body in re.findall(r'<a [^>]*href="(/song/[^"]+)"[^>]*>(.*?)</a>', text, re.S):
        title = field(r'class="t">([^<]+)', body)
        if title:
            rows.append(dict(title=title, url="https://precisionmidi.cloud" + html.unescape(path),
                             artist=field(r'class="u">([^<]+)', body), access="登录及积分",
                             difficulty=field(r'class="badge [^"]+">([^<]+)', body)))
    return rows


def jiko(text):
    # Only the HTML search index, never the site's protected score library.
    rows = []
    for name, detail in re.findall(r'class="seo-song-name">([^<]+)</span>\s*'
                                   r'<span class="seo-song-meta">([^<]+)</span>', text):
        bpm = field(r'(\d+(?:\.\d+)?) BPM', detail)
        rows.append(dict(title=html.unescape(name), artist=html.unescape(detail.split(" · ")[0]),
                         bpm=float(bpm) if bpm else None, url=SITES["jiko"], access="仅限站内"))
    return rows


def tdhp(data, folder):
    rows = []
    scores = {}
    with zipfile.ZipFile(io.BytesIO(data)) as src:
        for info in src.infolist():
            match = re.fullmatch(r'[^/]+/src/DeltaHarmonica/scores/([^/\\:]+\.txt)', info.filename)
            if not match or info.file_size > 512_000 or len(scores) >= 5000:
                continue
            content = src.read(info)
            header, _, body = content.decode("utf-8-sig").replace("\r\n", "\n").partition("\n\n")
            meta = dict(re.findall(r"^@(\w+)=(.*)$", header, re.M))
            if meta.get("format") != "DHScore/1" or not body.strip():
                continue
            name = match[1]
            url = "https://github.com/KanzakiD/To-DeltaHarmonicaPlayer/blob/main/src/DeltaHarmonica/scores/"
            rows.append(dict(title=meta["title"], bpm=float(meta["bpm"]), url=url + quote(name),
                             file=name, access="DHScore/1"))
            scores[name] = content
    if folder and scores:
        with zipfile.ZipFile(folder / "tdhp.zip", "w", zipfile.ZIP_DEFLATED) as dest:
            for name, content in scores.items():
                dest.writestr(name, content)
    return rows


def airnote(data):
    base = "https://github.com/Atetra2007/airnote/blob/main/scores/bundled/"
    return [dict(title=s["title"], file=s["file"], url=base + quote(s["file"], safe=""),
                 work_id=s["work_id"], access=s["redistribution"]) for s in data["songs"]]


def parse(source, data, folder):
    if source == "shushu":
        return shushu(data.decode())
    if source == "tdhp":
        return tdhp(data, folder), None
    if source == "airnote":
        manifest = json.loads(data)
        return airnote(manifest), manifest["total_scores"]
    if source == "yansuan":
        songs = json.loads(data)
        rows = [dict(title=title, bpm=s["bpm"], category=s.get("category"), url=SITES[source],
                     access="JSON 简谱" if s.get("jianpu") else "JSON 音符")
                for title, s in songs.items() if s.get("jianpu") or s.get("notes")]
        if rows and folder:
            (folder / "yansuan.json").write_bytes(data)
        return rows, len(songs)
    if source == "scoreboard":
        return [dict(title=s["title"], artist=s["artist"], bpm=s["bpm"], difficulty=s["level"],
                     access="口琴谱台", url=SITES[source].removesuffix("index.json") + quote(s["id"]) + ".json")
                for s in json.loads(data)["songs"]], None
    parser = {"shuplay": shuplay, "precision": precision, "jiko": jiko}[source]
    return parser(data.decode()), None


def write_csv(path, columns, rows):
    with path.open("w", encoding="utf-8-sig", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=columns)
        writer.writeheader()
        for song in rows:
            # Keep the exact text in JSON. Prevent formulas when the CSV opens in Excel.
            writer.writerow({k: "'" + v if isinstance(v, str) and v.lstrip().startswith(("=", "+", "-", "@"))
                             else v for k, v in song.items()})


def write_report(report, folder):
    (folder / "catalog.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    songs = report["songs"]
    columns = ["source", "title", "artist", "bpm", "difficulty", "category", "access", "url"]
    extra = sorted({key for song in songs for key in song} - set(columns))
    write_csv(folder / "catalog.csv", columns + extra, songs)

    # The Android catalog displays the filename stem, which can differ from @title.
    links = {s["file"].removesuffix(".txt"): s["url"] for s in songs if s["source"] == "tdhp"}
    fields = {"曲名": "title", "投稿者": "artist", "难度": "difficulty", "时长": "duration",
              "点赞": "likes", "收藏": "favorites", "详情页": "url"}
    rows = []
    for song in songs:
        if song["source"] == "shushu":
            row = {heading: song.get(key, "") for heading, key in fields.items()}
            row["TDHP 同名曲谱"] = links.get(song["title"], "")
            rows.append(row)
    if rows:
        write_csv(folder / "shushu.csv", [*fields, "TDHP 同名曲谱"], rows)


def collect(sources, folder, save_scores=False, download=read_url, browser_rows=None):
    folder.mkdir(parents=True, exist_ok=True)
    report = {"time": datetime.now().astimezone().isoformat(), "sources": {}, "songs": [], "errors": {}}
    for name in sources:
        try:
            rows, total = parse(name, download(SITES[name]), folder if save_scores else None)
            if name == "shushu" and browser_rows:
                rows = merge_shushu(rows, browser_rows)
            if not rows:
                raise ValueError("未解析到任何曲目，可能需要登录或页面结构已变更")
            report["sources"][name] = dict(url=SITES[name], count=len(rows), reported_total=total)
            report["songs"].extend(dict(source=name, **row) for row in rows)
        except (ValueError, OSError, KeyError, TypeError, zipfile.BadZipFile) as exc:
            report["errors"][name] = str(exc)
    if report["songs"]:
        write_report(report, folder)
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=OUTPUT, help="输出文件夹")
    parser.add_argument("--sources", nargs="+", choices=SITES, default=list(SITES))
    parser.add_argument("--save-scores", action="store_true", help="另存 TDHP 文本谱和 yansuan 曲库")
    login = parser.add_mutually_exclusive_group()
    login.add_argument("--browser", action="store_true", help="使用 Playwright 和 Chrome 手动登录鼠鼠工具并滚动读取目录")
    login.add_argument("--shushu-file", type=Path, help="复用之前导出的 shushu-browser.json")
    args = parser.parse_args()
    browser_rows = None
    if args.browser:
        browser_rows = browser_catalog()
        args.output.mkdir(parents=True, exist_ok=True)
        if browser_rows:
            (args.output / "shushu-browser.json").write_text(
                json.dumps(browser_rows, ensure_ascii=False, indent=2), encoding="utf-8")
    elif args.shushu_file:
        browser_rows = json.loads(args.shushu_file.read_text(encoding="utf-8"))
    report = collect(dict.fromkeys(args.sources), args.output, args.save_scores, browser_rows=browser_rows)
    for name, stats in report["sources"].items():
        print(name, stats["count"], "/", stats["reported_total"] or "-")
    for name, error in report["errors"].items():
        print(name, error, file=sys.stderr)
    if report["songs"]:
        print(args.output, len(report["songs"]), "条")
    return int(bool(report["errors"]))


if __name__ == "__main__":
    sys.exit(main())
