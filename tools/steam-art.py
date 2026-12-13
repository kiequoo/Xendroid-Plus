#!/usr/bin/env python3
"""Build Xenia360's Steam library artwork (original art from ui/assets/logo.svg).

Writes SVG sources and the rendered files to ui/assets/steam/:
  portrait.jpg 600x900, banner.jpg 920x430, hero.jpg 1920x620, logo.png
  (transparent, 1280x352). Needs rsvg-convert and ImageMagick (magick).
Run from the repository root: python3 tools/steam-art.py
"""
import re
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "ui/assets/steam"
LOGO = (ROOT / "ui/assets/logo.svg").read_text()

# The logo's gradients and shapes, reused inside each artwork.
DEFS = re.search(r"<defs>(.*?)</defs>", LOGO, re.S).group(1)
MARK = "".join(re.findall(r'(<path fill="url\(#(?:silver|lime|fold)\)".*?/>)', LOGO, re.S))
WORDMARK = "".join(re.findall(r'(<g transform="translate\((?:105|255) 30\)".*?</g>)', LOGO, re.S))

BACKDROP_DEFS = """
  <radialGradient id="glow" cx="{cx}" cy="{cy}" r="{r}" gradientUnits="userSpaceOnUse">
    <stop offset="0" stop-color="#2f6a1c"/>
    <stop offset=".45" stop-color="#12290f"/>
    <stop offset="1" stop-color="#050b06"/>
  </radialGradient>
  <linearGradient id="ribbon" x1="0" y1="0" x2="1" y2="0">
    <stop offset="0" stop-color="#7ac14c" stop-opacity="0"/>
    <stop offset=".35" stop-color="#90d750" stop-opacity=".55"/>
    <stop offset=".7" stop-color="#45a749" stop-opacity=".35"/>
    <stop offset="1" stop-color="#45a749" stop-opacity="0"/>
  </linearGradient>
  <linearGradient id="sheen" x1="0" y1="0" x2="0" y2="1">
    <stop offset="0" stop-color="#ffffff" stop-opacity=".07"/>
    <stop offset=".5" stop-color="#ffffff" stop-opacity="0"/>
  </linearGradient>
"""


def ribbons(w, h, base):
    """Soft wave bands across the lower part, like the dashboard wallpaper."""
    out = []
    for i, (lift, amp, thick, alpha) in enumerate(
        [(0.00, 0.10, 0.050, 0.9), (0.06, 0.13, 0.020, 0.8), (0.11, 0.08, 0.090, 0.45), (0.16, 0.12, 0.012, 0.9)]
    ):
        y = h * (base - lift)
        a = h * amp
        t = h * thick
        d = (
            f"M{-0.1*w:.0f} {y+a:.0f} C{0.25*w:.0f} {y-a:.0f} {0.55*w:.0f} {y+1.6*a:.0f} {1.1*w:.0f} {y-0.6*a:.0f} "
            f"L{1.1*w:.0f} {y-0.6*a+t:.0f} C{0.55*w:.0f} {y+1.6*a+t:.0f} {0.25*w:.0f} {y-a+t:.0f} {-0.1*w:.0f} {y+a+t:.0f} Z"
        )
        out.append(f'<path d="{d}" fill="url(#ribbon)" opacity="{alpha}"/>')
    return "\n  ".join(out)


def backdrop(w, h, cx, cy, r, base):
    return f"""<defs>{DEFS}{BACKDROP_DEFS.format(cx=cx, cy=cy, r=r)}</defs>
  <rect width="{w}" height="{h}" fill="url(#glow)"/>
  {ribbons(w, h, base)}
  <rect width="{w}" height="{h*0.5:.0f}" fill="url(#sheen)"/>"""


def mark(x, y, size):
    s = size / 96
    return f'<g transform="translate({x} {y}) scale({s:.4f})">{MARK}</g>'


def full_logo(x, y, width):
    s = width / 350
    return f'<g transform="translate({x} {y}) scale({s:.4f})">{MARK}{WORDMARK}</g>'


def wordmark(x, y, width):
    """The XENIA360 letters alone (they span x 105..340, y 30..66 in logo.svg)."""
    s = width / 235
    return f'<g transform="translate({x} {y}) scale({s:.4f}) translate(-105 -30)">{WORDMARK}</g>'


def tagline(x, y, size, anchor="middle"):
    return (
        f'<text x="{x}" y="{y}" fill="#a4be87" font-family="Open Sans" font-weight="600" '
        f'font-size="{size}" letter-spacing="{size*0.28:.1f}" text-anchor="{anchor}">CONSOLE DASHBOARD FOR XENIA</text>'
    )


def svg(w, h, body):
    return f'<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{h}" viewBox="0 0 {w} {h}">\n  {body}\n</svg>\n'


ART = {
    # Library capsule: mark large, wordmark under it.
    "portrait": svg(600, 900, backdrop(600, 900, 300, 330, 620, 0.86)
        + mark(150, 170, 300) + wordmark(75, 520, 450) + tagline(300, 640, 17)),
    # Header / banner.
    "banner": svg(920, 430, backdrop(920, 430, 460, 190, 560, 1.0) + full_logo(110, 96, 700) + tagline(460, 330, 17)),
    # Hero: art only (Steam lays the logo over it).
    "hero": svg(1920, 620, backdrop(1920, 620, 1350, 250, 1200, 0.80) + mark(1180, 120, 380)),
    # Logo: transparent wordmark.
    "logo": svg(1280, 352, f"<defs>{DEFS}</defs>" + full_logo(0, 0, 1280)),
}


def render(source, png):
    """rsvg-convert when installed, else ImageMagick (transparent background)."""
    try:
        subprocess.run(["rsvg-convert", "-o", str(png), str(source)], check=True)
    except FileNotFoundError:
        subprocess.run(["magick", "-background", "none", str(source), "-depth", "8", str(png)], check=True)


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    for name, text in ART.items():
        source = OUT / f"{name}.svg"
        source.write_text(text)
        png = OUT / f"{name}.png"
        render(source, png)
        if name != "logo":
            subprocess.run(["magick", str(png), "-quality", "90", str(OUT / f"{name}.jpg")], check=True)
            png.unlink()
    print("wrote", ", ".join(sorted(p.name for p in OUT.iterdir())))


if __name__ == "__main__":
    main()
