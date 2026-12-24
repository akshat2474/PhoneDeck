#!/usr/bin/env python3
"""Generates the PhoneDeck app icon (Mac .icns + Android adaptive/legacy icons) from one geometry source.
Requires macOS tools: qlmanage, sips, iconutil."""
import os, subprocess, shutil, tempfile

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
RES = os.path.join(ROOT, "android-app/app/src/main/res")
OUT = os.path.join(ROOT, "assets/icon")
BG, W, R = "#000000", "#F4F4F6", "#D71921"

def rrect(x, y, w, h, r):
    return (f"M{x+r},{y} H{x+w-r} A{r},{r} 0 0 1 {x+w},{y+r} V{y+h-r} A{r},{r} 0 0 1 {x+w-r},{y+h} "
            f"H{x+r} A{r},{r} 0 0 1 {x},{y+h-r} V{y+r} A{r},{r} 0 0 1 {x+r},{y} Z")

CURSOR = "M262,330 L262,520 L312,474 L352,566 L392,548 L352,458 L420,458 Z"
# (path, fill, stroke, strokeWidth)
SHAPES = [
    (rrect(140, 214, 744, 460, 44), None, W, 28),
    (rrect(86, 716, 852, 34, 17), W, None, 0),
    (CURSOR, W, None, 0),
    (rrect(480, 400, 310, 420, 76), BG, BG, 40),   # knockout so the phone cleanly cuts the Mac outline
    (rrect(500, 420, 270, 380, 56), BG, W, 28),
]
for i in range(2):
    for j in range(2):
        hot = (i, j) == (1, 1)
        SHAPES.append((rrect(544 + j * 92, 508 + i * 112, 76, 88, 18), R if hot else None, R if hot else W, 14))

def svg_shapes():
    out = ""
    for d, fill, stroke, sw in SHAPES:
        out += (f'<path d="{d}" fill="{fill or "none"}"' +
                (f' stroke="{stroke}" stroke-width="{sw}"' if stroke else "") + "/>")
    return out

def master_svg(shape):
    # shape: 'mac' (inset rounded square), 'round', 'full'
    s = '<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="0 0 1024 1024">'
    if shape == "mac":
        s += f'<rect x="100" y="100" width="824" height="824" rx="185" fill="{BG}"/>'
        s += '<g transform="translate(512 512) scale(0.80) translate(-512 -490)">' + svg_shapes() + "</g>"
    elif shape == "round":
        s += f'<circle cx="512" cy="512" r="512" fill="{BG}"/>'
        s += '<g transform="translate(512 512) scale(0.78) translate(-512 -490)">' + svg_shapes() + "</g>"
    else:
        s += f'<rect width="1024" height="1024" rx="224" fill="{BG}"/>'
        s += '<g transform="translate(512 512) scale(0.92) translate(-512 -490)">' + svg_shapes() + "</g>"
    return s + "</svg>"

def render(svg_text, size, dest, tmp):
    p = os.path.join(tmp, "src.svg")
    open(p, "w").write(svg_text)
    subprocess.run(["qlmanage", "-t", "-s", "1024", "-o", tmp, p], check=True, capture_output=True)
    big = os.path.join(tmp, "src.svg.png")
    subprocess.run(["sips", "-z", str(size), str(size), big, "--out", dest], check=True, capture_output=True)

def android_foreground_xml():
    s, tx, ty = 0.058, 54 - 512 * 0.058, 54 - 490 * 0.058
    body = ""
    for d, fill, stroke, sw in SHAPES:
        attrs = f'android:pathData="{d}"'
        if fill: attrs += f' android:fillColor="{fill}"'
        if stroke: attrs += f' android:strokeColor="{stroke}" android:strokeWidth="{sw}"'
        body += f"        <path {attrs} />\n"
    return ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">\n'
            f'    <group android:scaleX="{s}" android:scaleY="{s}" android:translateX="{tx:.3f}" android:translateY="{ty:.3f}">\n'
            f"{body}    </group>\n</vector>\n")

def main():
    os.makedirs(OUT, exist_ok=True)
    tmp = tempfile.mkdtemp()
    open(os.path.join(OUT, "icon-mac.svg"), "w").write(master_svg("mac"))
    open(os.path.join(OUT, "icon-android-legacy.svg"), "w").write(master_svg("full"))
    # Mac .icns
    iconset = os.path.join(tmp, "AppIcon.iconset"); os.makedirs(iconset)
    for base in (16, 32, 128, 256, 512):
        render(master_svg("mac"), base, os.path.join(iconset, f"icon_{base}x{base}.png"), tmp)
        render(master_svg("mac"), base * 2, os.path.join(iconset, f"icon_{base}x{base}@2x.png"), tmp)
    subprocess.run(["iconutil", "-c", "icns", iconset, "-o", os.path.join(OUT, "AppIcon.icns")], check=True)
    render(master_svg("mac"), 1024, os.path.join(OUT, "icon-mac-1024.png"), tmp)
    # Android adaptive foreground (vector) + background
    open(os.path.join(RES, "drawable/ic_launcher_foreground.xml"), "w").write(android_foreground_xml())
    open(os.path.join(RES, "drawable/ic_launcher_background.xml"), "w").write(
        '<?xml version="1.0" encoding="utf-8"?>\n<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">\n'
        f'    <solid android:color="{BG}" />\n</shape>\n')
    # Android legacy launcher PNGs (replace old webp)
    for dens, px in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)):
        d = os.path.join(RES, f"mipmap-{dens}")
        for name, shape in (("ic_launcher", "full"), ("ic_launcher_round", "round")):
            w = os.path.join(d, name + ".webp")
            if os.path.exists(w): os.remove(w)
            render(master_svg(shape), px, os.path.join(d, name + ".png"), tmp)
    shutil.rmtree(tmp)
    print("icons generated")

if __name__ == "__main__":
    main()
