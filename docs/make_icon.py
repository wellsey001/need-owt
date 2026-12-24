"""Draws the icon: a day-glo price ticket asking a question, with a tomato for the dot. Run from the repo root."""
import math, os, subprocess
RED, INK, GLO = "#D92B2B", "#1C1530", "#FFEB1A"

def burst(cx, cy, r, inner=0.86, n=14, turn=4):
    p = []
    for i in range(n * 2):
        a = math.radians(turn + i * 180 / n - 90)
        q = r if i % 2 == 0 else r * inner
        p.append(f"{cx + q * math.cos(a):.2f},{cy + q * math.sin(a):.2f}")
    return "M" + "L".join(p) + "Z"

BURST = burst(54, 54, 32)
HOOK = "M43.5,46.5C43.5,39.5 48,35.5 54.3,35.5C60.8,35.5 65,39.4 65,44.8C65,51.8 54.6,52 54.6,59.2"
def tomato(k):
    return [("M54.6,65.4C57.6,64.3 60.6,66.3 60.6,69.8C60.6,73.4 58,75.9 54.6,75.9C51.2,75.9 48.6,73.4 48.6,69.8C48.6,66.3 51.6,64.3 54.6,65.4Z", RED if k else INK),
            ("M54.6,67.6L51.4,66.4L53.4,65.2L52.6,63.2L54.6,64.2L56.6,63.2L55.8,65.2L57.8,66.4Z", "#1E8A3C" if k else INK)]

def svg(view, back):
    t = "".join(f'<path d="{d}" fill="{c}"/>' for d, c in tomato(True))
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{view}">{back}'
            f'<path d="{BURST}" fill="{GLO}"/><path d="{HOOK}" fill="none" stroke="{INK}" stroke-width="7.4" stroke-linecap="round"/>{t}</svg>')

square = svg("18 18 72 72", f'<rect x="18" y="18" width="72" height="72" rx="16" fill="{RED}"/>')
full = svg("14 14 80 80", f'<rect x="14" y="14" width="80" height="80" fill="{RED}"/>')
open("docs/icon.svg", "w").write(square)
open("server/web/icon.svg", "w").write(square)
open("/tmp/full.svg", "w").write(full)
for src, size, out in [("docs/icon.svg", 512, "docs/icon.png"), ("docs/icon.svg", 192, "server/web/icon-192.png"), ("docs/icon.svg", 512, "server/web/icon-512.png"), ("/tmp/full.svg", 512, "server/web/icon-full.png")]:
    subprocess.check_call(["rsvg-convert", "-w", str(size), src, "-o", out])

R = "android/app/src/main/res/"
os.makedirs(R + "drawable", exist_ok=True); os.makedirs(R + "mipmap-anydpi-v26", exist_ok=True)
def argb(c): return "#FF" + c[1:]
def vec(name, paths, size=108, view="", scale=None):
    body = "".join(paths)
    if scale: body = f'    <group android:translateX="{scale[1]}" android:translateY="{scale[2]}" android:scaleX="{scale[0]}" android:scaleY="{scale[0]}">\n{body}    </group>\n'
    vp = 24 if size == 24 else 108
    open(R + f"drawable/{name}.xml", "w").write(f'<vector xmlns:android="http://schemas.android.com/apk/res/android"\n    android:width="{size}dp" android:height="{size}dp" android:viewportWidth="{vp}" android:viewportHeight="{vp}">\n{body}</vector>\n')
fill = lambda d, c: f'    <path android:fillColor="{argb(c)}" android:pathData="{d}" />\n'
line = lambda d, c, w: f'    <path android:strokeColor="{argb(c)}" android:strokeWidth="{w}" android:strokeLineCap="round" android:pathData="{d}" />\n'
vec("ic_launcher_front", [fill(BURST, GLO), line(HOOK, INK, 7.4)] + [fill(d, c) for d, c in tomato(True)])
B = "#000000"
ring = f'    <path android:strokeColor="{argb(B)}" android:strokeWidth="3.4" android:strokeLineJoin="round" android:pathData="{burst(54, 54, 30)}" />\n'
vec("ic_launcher_mono", [ring, line(HOOK, B, 7.4), fill(tomato(False)[0][0], B)])
s = 24 / 68
vec("ic_notify", [ring, line(HOOK, B, 7.4), fill(tomato(False)[0][0], B)], 24, scale=(f"{s:.4f}", f"{12 - 54 * s:.3f}", f"{12 - 54 * s:.3f}"))
open(R + "mipmap-anydpi-v26/ic_launcher.xml", "w").write('<?xml version="1.0" encoding="utf-8"?>\n<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n    <background android:drawable="@color/ic_launcher_back" />\n    <foreground android:drawable="@drawable/ic_launcher_front" />\n    <monochrome android:drawable="@drawable/ic_launcher_mono" />\n</adaptive-icon>\n')
