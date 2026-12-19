"""Measure only a synthetic test phrase with KK's audio functions in Edge and native PCM."""
import base64
import hashlib
import math
import subprocess
from array import array
from pathlib import Path
from playwright.sync_api import sync_playwright

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "app/build/melodica"
OUT.mkdir(parents=True, exist_ok=True)
URL = "https://www.kkrb.net/melodica_minigame.html"
PHRASE = [[0, 48, 500], [700, 60, 100], [1000, 61, 500], [1500, 69, 2000],
          [3700, 72, 500], [4400, 84, 500], [5100, 69, 4000],
          [9300, 60, 2000], [9300, 64, 2000], [9300, 67, 2000]]

def reference():
    with sync_playwright() as p:
        browser = p.chromium.launch(channel="msedge", headless=True)
        page = browser.new_page()
        html = subprocess.check_output(["curl.exe", "-fsSL", "--max-time", "40", URL])
        if hashlib.sha256(html).hexdigest() != "0a230b54ade920d7e9527fe04df00e70d6b72786efc9720f86a24e87d2afdb4a":
            raise ValueError("Reference changed")
        page.route("**/*", lambda r: r.fulfill(body=html, content_type="text/html; charset=utf-8")
                   if r.request.url == URL else r.abort())
        response = page.goto(URL, wait_until="domcontentloaded", timeout=50000)
        assert response.ok, response.status
        print(response.status, page.url, browser.version)
        data = page.evaluate("""async notes => {
            // Run the site's real graph in sample time without speaker or network jitter.
            // Match the 80 ms scheduling lead in playOrigin and trim it from the export.
            const lead = 80;
            const offline = new OfflineAudioContext(1, (11500+lead)*48, 48000);
            window.AudioContext = function(){ return offline };
            let seed = 12345;
            const random = Math.random;
            Math.random = () => {
                seed ^= seed << 13; seed ^= seed >>> 17; seed ^= seed << 5;
                return (seed >>> 0) / 4294967296;
            };
            document.getElementById("volume").value = 100;
            initAudio();
            Math.random = random;
            notes.forEach(([ms, midi, hold], i) => makeVoice('probe'+i, midi, (ms+lead)/1000, hold/1000));
            const samples = (await offline.startRendering()).getChannelData(0);
            const bytes = new Uint8Array(samples.buffer, lead * 48 * 4);
            let s = '';
            for(let i=0; i<bytes.length; i+=8192)
                s += String.fromCharCode(...bytes.subarray(i,i+8192));
            return btoa(s);
        }""", PHRASE)
        browser.close()
        (OUT / "kk.f32").write_bytes(base64.b64decode(data))


def rms(x):
    return math.sqrt(sum(v*v for v in x) / len(x))


def db(x):
    return 20 * math.log10(max(1e-10, x))


def partial(x, hz):
    re, im = 0., 0.
    for i, v in enumerate(x):
        w = v * (1 - math.cos(2 * math.pi * i / len(x)))
        a = 2 * math.pi * i * hz / 48000
        re += w * math.cos(a)
        im += w * math.sin(a)
    return 2 * math.hypot(re, im) / len(x)


def compare():
    import wave
    kk = array("f", (OUT / "kk.f32").read_bytes())
    native = [s / 32767 for s in array("h", (OUT / "native.pcm").read_bytes())]
    assert len(kk) == len(native) == 11500 * 48
    for name, data in [("KK", kk), ("DeltaHarmonica", native)]:
        with wave.open(str(OUT / (name + ".wav")), "wb") as wav:
            wav.setparams((1, 2, 48000, len(data), "NONE", ""))
            wav.writeframes(array("h", (round(v*32767) for v in data)).tobytes())
        print(name, "peak", max(map(abs, data)))
    print("ms      dBFS(KK) dBFS(native) delta   correlation")
    for a, b in [(6, 18), (18, 166), (706, 806), (1006, 1506), (1506, 3506),
                 (3706, 4206), (4406, 4906), (5106, 5118), (5118, 5266), (5266, 5906),
                 (5906, 6706), (6706, 7706), (7706, 8706), (8706, 9106), (9106, 9161),
                 (9306, 11306)]:
        x, y = kk[a*48:b*48], native[a*48:b*48]
        corr = sum(p*q for p, q in zip(x, y)) / len(x) / rms(x) / rms(y)
        print(f"{a}-{b} {db(rms(x)):.3f} {db(rms(y)):.3f} {db(rms(y)/rms(x)):+.3f} {corr:.6f}")
    c6 = native[4406*48:4906*48]
    for shift in [-1, 0, 1]:
        ref = kk[4406*48+shift:4906*48+shift]
        score = sum(p*q for p,q in zip(ref, c6)) / len(c6) / rms(c6) / rms(ref)
        print("C6 lag frames", shift, "correlation", round(score, 7))
    # Early A4 window with low vibrato depth. Average non-harmonic bins around 1800 Hz.
    for name, data in [("KK", kk), ("DeltaHarmonica", native)]:
        x = data[5126*48:5226*48]
        base = partial(x, 440)
        levels = [db(partial(x, 440*i)/base) for i in range(1, 17)]
        print(name, "harmonic dBc", [round(v, 2) for v in levels])
        if name == "KK":
            reference_levels = levels
        else:
            assert max(abs(a-b) for a,b in zip(levels, reference_levels)) < 0.1
        for t in (5106, 9106, 9166):
            print(name, t, "ms boundary step", abs(data[t*48] - data[t*48-1]))
        print(name, "A4 last nonzero frame after note-off",
              max(i for i,v in enumerate(data[9106*48:9300*48]) if v != 0))
        print(name, "air proxy dBc", db(rms([partial(x, hz) for hz in range(1500, 2050, 10)
                                               if abs(hz - 1760) > 80]) / base))


if __name__ == "__main__":
    import sys
    if "--cached" not in sys.argv:
        reference()
    compare()

