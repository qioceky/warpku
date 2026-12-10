#!/usr/bin/env python3
"""Mockup WarpKu: 4 gaya, layout sama persis, 720x1280."""
from PIL import Image, ImageDraw, ImageFont, ImageFilter
import math, os

W, H = 720, 1280
OUT = os.path.dirname(os.path.abspath(__file__))
FB = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
FR = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
FM = "/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf"

def f(path, size): return ImageFont.truetype(path, size)
def rr(d, box, r, **kw): d.rounded_rectangle(box, radius=r, **kw)
def text(d, xy, s, font, fill, anchor="la"): d.text(xy, s, font=font, fill=fill, anchor=anchor)

def gradient(c1, c2, c3=None):
    img = Image.new("RGB", (W, H))
    px = img.load()
    for y in range(H):
        t = y / H
        if c3 and t > 0.5:
            a, b, u = c2, c3, (t - 0.5) * 2
        else:
            a, b, u = c1, c2, t * (2 if c3 else 1)
        col = tuple(int(a[i] + (b[i] - a[i]) * u) for i in range(3))
        for x in range(W):
            px[x, y] = col
    return img

def blobs(img, specs):
    ov = Image.new("RGB", (W, H), (0, 0, 0))
    d = ImageDraw.Draw(ov)
    for (cx, cy, r, col) in specs:
        d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=col)
    ov = ov.filter(ImageFilter.GaussianBlur(120))
    return Image.blend(img, Image.blend(img, ov, 0.55), 0.8)

# palet per gaya
STYLES = {
 "A-minimal-soft": dict(
   bg=(243,246,251), card=(255,255,255), border=(226,232,240), bw=2,
   text=(31,36,48), muted=(100,116,139), accent=(79,70,229),
   accent_soft=(238,242,255), btn=(79,70,229), btn_text=(255,255,255),
   chip_off=(241,245,249), shadow=(15,23,42,18), radius=36, hard=False),
 "B-dark-soft": dict(
   bg=(38,42,56), card=(52,57,74), border=(52,57,74), bw=2,
   text=(241,245,249), muted=(148,163,184), accent=(110,231,183),
   accent_soft=(38,64,58), btn=(110,231,183), btn_text=(18,32,26),
   chip_off=(44,49,64), shadow=(0,0,0,60), radius=36, hard=False),
 "C-neobrutalism": dict(
   bg=(255,249,238), card=(255,255,255), border=(17,17,17), bw=4,
   text=(17,17,17), muted=(82,82,82), accent=(249,115,22),
   accent_soft=(255,237,213), btn=(249,115,22), btn_text=(17,17,17),
   chip_off=(255,255,255), shadow=(17,17,17,255), radius=28, hard=True),
 "D-liquid-glass": dict(
   bg=None, card=(255,255,255,46), border=(255,255,255,110), bw=2,
   text=(255,255,255), muted=(226,232,255), accent=(94,234,212),
   accent_soft=(255,255,255,60), btn=(15,23,42,215), btn_text=(255,255,255),
   chip_off=(255,255,255,34), shadow=(0,0,0,40), radius=40, hard=False),
}

def card(img, d, s, box, r=None):
    r = r or s["radius"]
    x0, y0, x1, y1 = box
    if s["hard"]:
        rr(d, [x0+8, y0+8, x1+8, y1+8], r, fill=(17,17,17))
    elif len(s["shadow"]) == 4 and s["shadow"][3] > 0:
        sh = Image.new("RGBA", (W, H), (0,0,0,0))
        ImageDraw.Draw(sh).rounded_rectangle([x0, y0+10, x1, y1+10], radius=r, fill=s["shadow"])
        img.paste(Image.alpha_composite(img.convert("RGBA"), sh.filter(ImageFilter.GaussianBlur(14))).convert("RGB"), (0,0))
        d = ImageDraw.Draw(img, "RGBA")
    fill = s["card"]
    rr(d, box, r, fill=fill, outline=s["border"], width=s["bw"])
    return d

def render(name, s):
    if name.startswith("D"):
        img = gradient((37,99,235), (124,58,237), (13,148,136))
        img = blobs(img, [(120,180,260,(56,189,248)), (640,420,280,(168,85,247)), (180,1050,300,(45,212,191))])
    else:
        img = Image.new("RGB", (W, H), s["bg"])
    d = ImageDraw.Draw(img, "RGBA")
    T, M, A = s["text"], s["muted"], s["accent"]

    # header
    text(d, (48, 64), "WarpKu", f(FB, 44), T)
    text(d, (48, 122), "WARP tanpa ribet", f(FR, 27), M)
    d = card(img, d, s, [560, 58, 672, 130], r=36)
    text(d, (616, 94), "v0.1", f(FM, 26), T, "mm")

    # kartu status
    d = card(img, d, s, [48, 176, 672, 560])
    cx, cy, R = 360, 322, 100
    d.ellipse([cx-R, cy-R, cx+R, cy+R], outline=A, width=10)
    d.ellipse([cx-R+22, cy-R+22, cx+R-22, cy+R-22], fill=s["accent_soft"])
    # ikon perisai sederhana
    d.polygon([(cx, cy-52), (cx+42, cy-34), (cx+42, cy+18), (cx, cy+56), (cx-42, cy+18), (cx-42, cy-34)], fill=A)
    d.line([(cx-20, cy+2), (cx-6, cy+18), (cx+24, cy-20)], fill=s["btn_text"] if name[0] in "BC" else (255,255,255), width=9, joint="curve")
    text(d, (360, 452), "Terhubung", f(FB, 40), T, "ma")
    text(d, (360, 502), "WireGuard · 2408 · 01:24:10", f(FM, 25), M, "ma")

    # pemilih transport
    text(d, (48, 606), "Transport", f(FB, 29), T)
    d = card(img, d, s, [48, 652, 352, 748], r=30)
    rr(d, [48, 652, 352, 748], 30, outline=A, width=4)
    text(d, (200, 668), "WireGuard", f(FB, 30), T, "ma")
    text(d, (200, 706), "aktif", f(FR, 23), A, "ma")
    d = card(img, d, s, [368, 652, 672, 748], r=30)
    text(d, (520, 668), "MASQUE", f(FB, 30), M, "ma")
    text(d, (520, 706), "tahap 2", f(FR, 23), M, "ma")

    # statistik
    d = card(img, d, s, [48, 784, 352, 924], r=30)
    text(d, (84, 812), "Unduh", f(FR, 25), M)
    text(d, (84, 848), "18,4 Mbps", f(FB, 34), T)
    d = card(img, d, s, [368, 784, 672, 924], r=30)
    text(d, (404, 812), "Unggah", f(FR, 25), M)
    text(d, (404, 848), "6,2 Mbps", f(FB, 34), T)

    # endpoint
    d = card(img, d, s, [48, 952, 672, 1048], r=30)
    text(d, (84, 978), "Endpoint", f(FR, 25), M)
    text(d, (84, 1010), "engage.cloudflareclient.com", f(FM, 25), T)

    # tombol utama
    if s["hard"]:
        rr(d, [56, 1096, 680, 1192], 48, fill=(17,17,17))
    rr(d, [48, 1088, 672, 1184], 48, fill=s["btn"],
       outline=s["border"] if s["hard"] else None, width=4 if s["hard"] else 1)
    text(d, (360, 1136), "Putuskan", f(FB, 34), s["btn_text"], "mm")

    img.save(os.path.join(OUT, name + ".png"))
    print(name, "ok")

for n, s in STYLES.items():
    render(n, s)
