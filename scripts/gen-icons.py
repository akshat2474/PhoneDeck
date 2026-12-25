#!/usr/bin/env python3
"""Packages assets/icon/master-icon.png into macOS AppIcon.icns and Android adaptive + legacy icons.
Uses macOS CoreGraphics (via swift) and iconutil for crisp RGBA squircle/circle masking."""
import os
import shutil
import subprocess
import sys
import tempfile

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
RES = os.path.join(ROOT, "android-app/app/src/main/res")
OUT = os.path.join(ROOT, "assets/icon")
MASTER = sys.argv[1] if len(sys.argv) > 1 else os.path.join(OUT, "master-icon.png")

SWIFT_RENDERER = r"""
import Cocoa
import CoreGraphics
import ImageIO
import UniformTypeIdentifiers

let args = CommandLine.arguments
guard args.count >= 6 else {
    fputs("Usage: render <src> <dst> <size> <mode:mac|android_fg|android_sq|android_round> <zoom>\n", stderr)
    exit(1)
}
let srcPath = args[1]
let dstPath = args[2]
let size = Int(args[3]) ?? 1024
let mode = args[4]
let zoom = CGFloat(Double(args[5]) ?? 1.0)

guard let srcUrl = URL(fileURLWithPath: srcPath) as CFURL?,
      let imgSrc = CGImageSourceCreateWithURL(srcUrl, nil),
      let cgImg = CGImageSourceCreateImageAtIndex(imgSrc, 0, nil) else {
    fputs("Failed to load image: \(srcPath)\n", stderr)
    exit(1)
}

let w = CGFloat(size)
let h = CGFloat(size)
let colorSpace = CGColorSpace(name: CGColorSpace.sRGB)!
guard let ctx = CGContext(
    data: nil,
    width: size,
    height: size,
    bitsPerComponent: 8,
    bytesPerRow: 0,
    space: colorSpace,
    bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
) else {
    fputs("Failed to create CGContext\n", stderr)
    exit(1)
}

ctx.interpolationQuality = .high
ctx.setAllowsAntialiasing(true)
ctx.setShouldAntialias(true)

func drawScaledMaster(in rect: CGRect, scale: CGFloat) {
    let drawW = rect.width * scale
    let drawH = rect.height * scale
    let drawX = rect.midX - drawW / 2.0
    let drawY = rect.midY - drawH / 2.0
    ctx.draw(cgImg, in: CGRect(x: drawX, y: drawY, width: drawW, height: drawH))
}

switch mode {
case "mac":
    // Apple macOS icon grid: 824x824 rounded squircle centered in 1024x1024 with subtle drop shadow & rim.
    let inset = w * (100.0 / 1024.0)
    let box = CGRect(x: inset, y: inset, width: w - inset * 2.0, height: h - inset * 2.0)
    let radius = w * (185.0 / 1024.0)
    let path = CGPath(roundedRect: box, cornerWidth: radius, cornerHeight: radius, transform: nil)

    // Soft ambient shadow under squircle
    ctx.saveGState()
    ctx.setShadow(
        offset: CGSize(width: 0, height: -w * 0.012),
        blur: w * 0.024,
        color: CGColor(red: 0, green: 0, blue: 0, alpha: 0.45)
    )
    ctx.setFillColor(CGColor(red: 0.03, green: 0.03, blue: 0.04, alpha: 1.0))
    ctx.addPath(path)
    ctx.fillPath()
    ctx.restoreGState()

    // Clipped studio hardware icon inside squircle
    ctx.saveGState()
    ctx.addPath(path)
    ctx.clip()
    ctx.setFillColor(CGColor(red: 0, green: 0, blue: 0, alpha: 1))
    ctx.fill(box)
    drawScaledMaster(in: box, scale: zoom)
    ctx.restoreGState()

    // Subtle machined top-to-bottom specular hairline rim so dark icon separates cleanly on dark Dock
    ctx.saveGState()
    let strokeWidth = max(1.0, w * 0.0028)
    let rimBox = box.insetBy(dx: strokeWidth / 2.0, dy: strokeWidth / 2.0)
    let rimPath = CGPath(roundedRect: rimBox, cornerWidth: radius - strokeWidth / 2.0, cornerHeight: radius - strokeWidth / 2.0, transform: nil)
    ctx.addPath(rimPath)
    ctx.setStrokeColor(CGColor(red: 1, green: 1, blue: 1, alpha: 0.14))
    ctx.setLineWidth(strokeWidth)
    ctx.strokePath()
    ctx.restoreGState()

case "android_fg":
    // Android adaptive icon 108dp transparent foreground layer (safe zone sits in center 66dp).
    let full = CGRect(x: 0, y: 0, width: w, height: h)
    drawScaledMaster(in: full, scale: zoom)

case "android_round":
    let full = CGRect(x: 0, y: 0, width: w, height: h)
    let circle = CGPath(ellipseIn: full.insetBy(dx: 1, dy: 1), transform: nil)
    ctx.saveGState()
    ctx.addPath(circle)
    ctx.clip()
    ctx.setFillColor(CGColor(red: 0, green: 0, blue: 0, alpha: 1))
    ctx.fill(full)
    drawScaledMaster(in: full, scale: zoom)
    ctx.restoreGState()

default: // android_sq
    let full = CGRect(x: 0, y: 0, width: w, height: h)
    let radius = w * 0.22
    let sq = CGPath(roundedRect: full, cornerWidth: radius, cornerHeight: radius, transform: nil)
    ctx.saveGState()
    ctx.addPath(sq)
    ctx.clip()
    ctx.setFillColor(CGColor(red: 0, green: 0, blue: 0, alpha: 1))
    ctx.fill(full)
    drawScaledMaster(in: full, scale: zoom)
    ctx.restoreGState()
}

guard let outImg = ctx.makeImage(),
      let dstUrl = URL(fileURLWithPath: dstPath) as CFURL?,
      let dest = CGImageDestinationCreateWithURL(dstUrl, UTType.png.identifier as CFString, 1, nil) else {
    fputs("Failed to write PNG: \(dstPath)\n", stderr)
    exit(1)
}
CGImageDestinationAddImage(dest, outImg, nil)
guard CGImageDestinationFinalize(dest) else {
    fputs("Failed to finalize PNG: \(dstPath)\n", stderr)
    exit(1)
}
"""

MONOCHROME_XML = """<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <!-- Dual Plane silhouette for Android 13+ Material You themed icons -->
    <path
        android:fillColor="#00000000"
        android:strokeColor="#FFFFFF"
        android:strokeWidth="4.2"
        android:pathData="M31,36h32c3.3,0 6,2.7 6,6v16c0,3.3 -2.7,6 -6,6H31c-3.3,0 -6,-2.7 -6,-6V42c0,-3.3 2.7,-6 6,-6z" />
    <path
        android:fillColor="#FFFFFF"
        android:fillType="evenOdd"
        android:pathData="M62,43h14c3.3,0 6,2.7 6,6v22c0,3.3 -2.7,6 -6,6H62c-3.3,0 -6,-2.7 -6,-6V49c0,-3.3 2.7,-6 6,-6z M69,67.5a2.3,2.3 0 1,0 0,4.6a2.3,2.3 0 1,0 0,-4.6z" />
</vector>
"""

ADAPTIVE_XML = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />
</adaptive-icon>
"""


def compile_renderer(tmp_dir: str) -> str:
    swift_src = os.path.join(tmp_dir, "render.swift")
    bin_path = os.path.join(tmp_dir, "render")
    with open(swift_src, "w") as f:
        f.write(SWIFT_RENDERER)
    subprocess.run(["swiftc", "-O", swift_src, "-o", bin_path], check=True)
    return bin_path


def render(bin_path: str, src: str, dst: str, size: int, mode: str, zoom: float) -> None:
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    subprocess.run([bin_path, src, dst, str(size), mode, f"{zoom:.3f}"], check=True)


def main() -> None:
    if not os.path.exists(MASTER):
        sys.exit(f"Master icon not found: {MASTER}")
    os.makedirs(OUT, exist_ok=True)
    tmp = tempfile.mkdtemp(prefix="phonedeck-icons-")
    try:
        renderer = compile_renderer(tmp)

        # 1. macOS AppIcon.icns + 1024px preview
        iconset = os.path.join(tmp, "AppIcon.iconset")
        os.makedirs(iconset)
        for base in (16, 32, 128, 256, 512):
            render(renderer, MASTER, os.path.join(iconset, f"icon_{base}x{base}.png"), base, "mac", 1.06)
            render(renderer, MASTER, os.path.join(iconset, f"icon_{base}x{base}@2x.png"), base * 2, "mac", 1.06)
        subprocess.run(["iconutil", "-c", "icns", iconset, "-o", os.path.join(OUT, "AppIcon.icns")], check=True)
        render(renderer, MASTER, os.path.join(OUT, "icon-mac-1024.png"), 1024, "mac", 1.06)

        # 2. Android adaptive foreground PNG (transparent RGBA layer over obsidian radial background)
        old_vec_fg = os.path.join(RES, "drawable/ic_launcher_foreground.xml")
        if os.path.exists(old_vec_fg):
            os.remove(old_vec_fg)
        android_fg_src = os.path.join(OUT, "android-fg.png")
        if os.path.exists(android_fg_src):
            render(renderer, android_fg_src, os.path.join(RES, "drawable-nodpi/ic_launcher_foreground.png"), 512, "android_fg", 1.00)
        else:
            render(renderer, MASTER, os.path.join(RES, "drawable-nodpi/ic_launcher_foreground.png"), 512, "android_fg", 0.70)

        with open(os.path.join(RES, "drawable/ic_launcher_background.xml"), "w") as f:
            f.write(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                '<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">\n'
                '    <gradient\n'
                '        android:type="radial"\n'
                '        android:centerX="0.5"\n'
                '        android:centerY="0.18"\n'
                '        android:gradientRadius="95%"\n'
                '        android:startColor="#1A1A22"\n'
                '        android:centerColor="#0B0B0F"\n'
                '        android:endColor="#040406" />\n'
                '</shape>\n'
            )
        with open(os.path.join(RES, "drawable/ic_launcher_monochrome.xml"), "w") as f:
            f.write(MONOCHROME_XML)

        for name in ("ic_launcher.xml", "ic_launcher_round.xml"):
            with open(os.path.join(RES, "mipmap-anydpi-v26", name), "w") as f:
                f.write(ADAPTIVE_XML)

        # 3. Android legacy mipmap PNGs (square + circular)
        for dens, px in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)):
            d = os.path.join(RES, f"mipmap-{dens}")
            for name, mode, zoom in (
                ("ic_launcher", "android_sq", 1.04),
                ("ic_launcher_round", "android_round", 1.00),
            ):
                webp = os.path.join(d, f"{name}.webp")
                if os.path.exists(webp):
                    os.remove(webp)
                render(renderer, MASTER, os.path.join(d, f"{name}.png"), px, mode, zoom)

        print("Packaged Mac AppIcon.icns and Android adaptive + legacy icons successfully.")
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


if __name__ == "__main__":
    main()
