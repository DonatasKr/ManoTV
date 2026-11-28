"""Sugeneruoja demonstracinius duomenis ekrano nuotraukoms: grojaraštį, logotipus, XMLTV EPG (gz)."""
import gzip
import os
import random
import time
from datetime import datetime, timedelta, timezone

from PIL import Image, ImageDraw, ImageFont

OUT = os.path.join(os.path.dirname(__file__), "www")
HOST = "http://10.0.2.2:8000"
os.makedirs(f"{OUT}/logo", exist_ok=True)
os.makedirs(f"{OUT}/art", exist_ok=True)
random.seed(7)

FONT = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"


def font(sz):
    try:
        return ImageFont.truetype(FONT, sz)
    except Exception:
        return ImageFont.load_default()


STREAMS = [
    "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8",
    "https://devstreaming-cdn.apple.com/videos/streaming/examples/bipbop_16x9/bipbop_16x9_variant.m3u8",
    "https://demo.unified-streaming.com/k8s/features/stable/video/tears-of-steel/tears-of-steel.ism/.m3u8",
]

# (pavadinimas, grupė, spalva, žanras, archyvas)
CHANNELS = [
    ("Žinios 24", "Lietuviški", (200, 40, 60), "news", True),
    ("Pirmas HD", "Lietuviški", (40, 90, 200), "general", True),
    ("Retro TV", "Lietuviški", (150, 110, 60), "general", True),
    ("Kino Klubas", "Filmai", (120, 40, 160), "movie", True),
    ("Kino Klubas 2", "Filmai", (90, 30, 130), "movie", True),
    ("Komedija", "Filmai", (230, 150, 20), "movie", False),
    ("Sportas+", "Sportas", (20, 150, 80), "sport", True),
    ("Arena Sport", "Sportas", (10, 110, 140), "sport", True),
    ("Mažyliai", "Vaikams", (240, 90, 140), "kids", True),
    ("Animacija", "Vaikams", (250, 120, 40), "kids", False),
    ("Gamta HD", "Dokumentika", (40, 140, 60), "doc", True),
    ("Istorija", "Dokumentika", (120, 80, 50), "doc", True),
    ("Mokslas", "Dokumentika", (30, 120, 180), "doc", True),
    ("Muzika Hits", "Muzika", (200, 30, 160), "music", False),
    ("Kulinarija", "Laisvalaikis", (210, 80, 30), "food", True),
    ("Kelionės", "Laisvalaikis", (20, 160, 170), "travel", True),
]

TITLES = {
    "news": ["Žinios", "Dienos aktualijos", "Verslo žinios", "Orai", "Pasaulio panorama", "Interviu", "Savaitės apžvalga"],
    "general": ["Labas rytas", "Šeimos vakaras", "Viktorina", "Pokalbių šou", "Serialas „Kaimynai“", "Vakaro žinios", "Talentų šou"],
    "movie": ["Paskutinis traukinys", "Šiaurės žvaigždė", "Tylus miestas", "Lietaus ritmas", "Didysis pabėgimas", "Vasaros naktis", "Kelias namo"],
    "sport": ["Krepšinis: Žalgiris – Rytas", "Futbolo apžvalga", "Teniso turnyras", "Sporto žinios", "Ralis: Dakaras", "Bėgimo maratonas"],
    "kids": ["Mažasis drakoniukas", "Pasakos prieš miegą", "Linksmoji abėcėlė", "Kosmoso nuotykiai", "Miško draugai", "Piešiame kartu"],
    "doc": ["Baltijos jūros paslaptys", "Laukinė Afrika", "Senovės Roma", "Kosmoso ribos", "Didieji išradimai", "Šiaurės pašvaistė"],
    "music": ["Top 20", "Gyvai iš studijos", "Klasikos vakaras", "Retro hitai", "Naujos dainos", "Koncertas"],
    "food": ["Greita vakarienė", "Lietuviška virtuvė", "Desertų meistrai", "Gatvės maistas", "Kepame duoną"],
    "travel": ["Aplink pasaulį", "Kuršių nerija", "Islandijos keliai", "Japonijos miestai", "Kalnų trasos"],
}
CATS = {"news": "Naujienos", "general": "Pramogos", "movie": "Filmas", "sport": "Sportas", "kids": "Vaikams",
        "doc": "Dokumentika", "music": "Muzika", "food": "Kulinarija", "travel": "Kelionės"}
DESC = {
    "news": "Svarbiausi dienos įvykiai Lietuvoje ir pasaulyje, komentarai ir orų prognozė.",
    "general": "Pramoginė laida visai šeimai su svečiais studijoje ir netikėtais siurprizais.",
    "movie": "Įtempta drama apie žmogų, kuris turi priimti sunkiausią savo gyvenimo sprendimą.",
    "sport": "Tiesioginė transliacija su ekspertų komentarais ir geriausiais momentais.",
    "kids": "Spalvingi nuotykiai mažiesiems – draugystė, smalsumas ir daug juoko.",
    "doc": "Dokumentinis pasakojimas apie gamtos ir žmonijos paslaptis su įspūdingais vaizdais.",
    "music": "Populiariausi kūriniai ir gyvi pasirodymai.",
    "food": "Paprasti receptai, kuriuos galima pagaminti namuose per pusvalandį.",
    "travel": "Kelionė po įspūdingiausias pasaulio vietas su vietinių patarimais.",
}


def logo(name, color, path):
    w, h = 320, 180
    im = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rounded_rectangle([8, 18, w - 8, h - 18], 28, fill=color + (255,))
    words = name.replace("+", " +").split()
    txt = words[0][:9].upper()
    sub = " ".join(words[1:]).upper()
    f = font(54 if len(txt) <= 6 else 42)
    tw = d.textlength(txt, font=f)
    d.text(((w - tw) / 2, 40 if sub else 60), txt, font=f, fill="white")
    if sub:
        f2 = font(30)
        sw = d.textlength(sub, font=f2)
        d.text(((w - sw) / 2, 104), sub, font=f2, fill=(255, 255, 255, 220))
    im.save(path)


def art(color, seed, path):
    rnd = random.Random(seed)
    w, h = 960, 540
    im = Image.new("RGB", (w, h))
    px = im.load()
    c2 = tuple(min(255, int(x * 0.25)) for x in color)
    for y in range(h):
        for x in range(0, w, 4):
            t = (x / w) * 0.6 + (y / h) * 0.4
            col = tuple(int(color[i] * (1 - t) + c2[i] * t) for i in range(3))
            for k in range(4):
                if x + k < w:
                    px[x + k, y] = col
    d = ImageDraw.Draw(im, "RGBA")
    for _ in range(9):
        r = rnd.randint(60, 260)
        x, y = rnd.randint(0, w), rnd.randint(0, h)
        d.ellipse([x - r, y - r, x + r, y + r], fill=(255, 255, 255, rnd.randint(12, 40)))
    im.save(path, quality=85)


def xmltv_time(dt):
    return dt.strftime("%Y%m%d%H%M%S +0000")


def esc(s):
    return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace('"', "&quot;")


lines = [f'#EXTM3U url-tvg="{HOST}/epg.xml.gz"']
xml = ['<?xml version="1.0" encoding="UTF-8"?>', '<tv generator-info-name="ManoTV demo">']
now = datetime.now(timezone.utc).replace(second=0, microsecond=0)
start0 = (now - timedelta(days=3)).replace(minute=0)

for i, (name, grp, color, genre, arch) in enumerate(CHANNELS):
    cid = f"demo{i + 1}.lt"
    slug = f"ch{i + 1}"
    logo(name, color, f"{OUT}/logo/{slug}.png")
    for k in range(3):
        art(color, i * 10 + k, f"{OUT}/art/{slug}_{k}.jpg")
    catch = ' catchup="shift" catchup-days="7"' if arch else ""
    lines.append(f'#EXTINF:-1 tvg-id="{cid}" tvg-name="{name}" tvg-logo="{HOST}/logo/{slug}.png" group-title="{grp}"{catch},{name}')
    lines.append(STREAMS[i % len(STREAMS)])

    xml.append(f'<channel id="{cid}"><display-name>{esc(name)}</display-name></channel>')
    t = start0 + timedelta(minutes=random.choice([0, 15, 30]))
    end = now + timedelta(days=1)
    n = 0
    titles = TITLES[genre]
    while t < end:
        dur = random.choice([30, 45, 60, 60, 90, 120]) if genre in ("movie", "doc") else random.choice([20, 30, 30, 45, 60])
        t2 = t + timedelta(minutes=dur)
        title = titles[n % len(titles)]
        icon = f' <icon src="{HOST}/art/{slug}_{n % 3}.jpg"/>'
        xml.append(
            f'<programme start="{xmltv_time(t)}" stop="{xmltv_time(t2)}" channel="{cid}">'
            f'<title lang="lt">{esc(title)}</title><desc lang="lt">{esc(DESC[genre])}</desc>'
            f'<category lang="lt">{CATS[genre]}</category>{icon}</programme>'
        )
        t = t2
        n += 1

xml.append("</tv>")
with open(f"{OUT}/playlist.m3u", "w", encoding="utf-8") as f:
    f.write("\n".join(lines) + "\n")
with gzip.open(f"{OUT}/epg.xml.gz", "wt", encoding="utf-8") as f:
    f.write("\n".join(xml))
print("demo ok", len(CHANNELS), "kanalai")
