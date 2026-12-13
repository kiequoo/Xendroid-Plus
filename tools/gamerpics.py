#!/usr/bin/env python3
"""Build Xenia360's gamer picture gallery (original artwork).

Writes one SVG source and one 256x256 PNG per picture to ui/assets/gamerpics/
(01.svg/01.png ...). The dashboard shows the PNG and, when a picture is
chosen, scales it to the 64x64 and 32x32 tiles Xenia reads from the profile.
Needs ImageMagick (magick) with SVG support.
Run from the repository root: python3 tools/gamerpics.py
"""
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "ui/assets/gamerpics"


def tile(name, top, bottom, body, glow="#ffffff"):
    """A square tile: two-colour backdrop, soft glow behind the subject,
    the subject, then a glassy sheen across the top half."""
    return f"""<svg xmlns="http://www.w3.org/2000/svg" width="256" height="256" viewBox="0 0 256 256">
<!-- Xenia360 gamer picture "{name}" - original artwork -->
<defs>
  <linearGradient id="bg" x1="0" y1="0" x2="0.35" y2="1">
    <stop offset="0" stop-color="{top}"/>
    <stop offset="1" stop-color="{bottom}"/>
  </linearGradient>
  <radialGradient id="halo" cx="128" cy="132" r="118" gradientUnits="userSpaceOnUse">
    <stop offset="0" stop-color="{glow}" stop-opacity=".30"/>
    <stop offset="1" stop-color="{glow}" stop-opacity="0"/>
  </radialGradient>
  <linearGradient id="sheen" x1="0" y1="0" x2="0" y2="1">
    <stop offset="0" stop-color="#ffffff" stop-opacity=".28"/>
    <stop offset="1" stop-color="#ffffff" stop-opacity="0"/>
  </linearGradient>
  <radialGradient id="vignette" cx="128" cy="128" r="190" gradientUnits="userSpaceOnUse">
    <stop offset=".6" stop-color="#000000" stop-opacity="0"/>
    <stop offset="1" stop-color="#000000" stop-opacity=".45"/>
  </radialGradient>
</defs>
<rect width="256" height="256" fill="url(#bg)"/>
<rect width="256" height="256" fill="url(#halo)"/>
{body}
<rect width="256" height="256" fill="url(#vignette)"/>
<path d="M0 0H256V92C180 120 80 118 0 104Z" fill="url(#sheen)"/>
</svg>
"""


def star_points(cx, cy, outer, inner, n=5, rot=-90):
    import math
    pts = []
    for i in range(n * 2):
        r = outer if i % 2 == 0 else inner
        a = math.radians(rot + i * 180 / n)
        pts.append(f"{cx + r * math.cos(a):.1f},{cy + r * math.sin(a):.1f}")
    return " ".join(pts)


PICTURES = [
    ("orb", "#2f8f2a", "#082a0c", """
  <defs><radialGradient id="o" cx="108" cy="104" r="90" gradientUnits="userSpaceOnUse">
    <stop offset="0" stop-color="#e9ffd2"/><stop offset=".35" stop-color="#8fdc4e"/>
    <stop offset="1" stop-color="#1d6a1a"/></radialGradient></defs>
  <circle cx="128" cy="132" r="76" fill="#06200a" opacity=".45"/>
  <circle cx="128" cy="128" r="74" fill="url(#o)"/>
  <ellipse cx="128" cy="128" rx="104" ry="30" fill="none" stroke="#d9ffb8" stroke-width="7" opacity=".85" transform="rotate(-22 128 128)"/>
  <ellipse cx="104" cy="96" rx="26" ry="16" fill="#ffffff" opacity=".55" transform="rotate(-30 104 96)"/>
""", "#b6ff7a"),
    ("gamepad", "#1f9e8a", "#06302c", """
  <path d="M62 104C70 88 86 84 100 88H156C170 84 186 88 194 104L214 168C220 188 200 204 184 190L164 170H92L72 190C56 204 36 188 42 168Z"
        fill="#f4fbf9" stroke="#0b3b35" stroke-width="5" stroke-linejoin="round"/>
  <rect x="78" y="112" width="12" height="40" rx="3" fill="#0b3b35"/>
  <rect x="64" y="126" width="40" height="12" rx="3" fill="#0b3b35"/>
  <circle cx="176" cy="116" r="8" fill="#e8b21c"/><circle cx="192" cy="132" r="8" fill="#d83a2e"/>
  <circle cx="160" cy="132" r="8" fill="#2a7fd6"/><circle cx="176" cy="148" r="8" fill="#3fae3a"/>
  <circle cx="128" cy="118" r="9" fill="#9fd9cf"/>
""", "#c9fff4"),
    ("bolt", "#5b2a9e", "#180a33", """
  <path d="M146 26L62 146H118L98 230L194 100H136Z" fill="#ffd93b" stroke="#ff9d1c" stroke-width="7" stroke-linejoin="round"/>
  <path d="M146 26L118 98H136L104 200L110 176L128 108H112Z" fill="#fff6b8" opacity=".7"/>
""", "#ffe680"),
    ("star", "#1f4fa8", "#081634", f"""
  <polygon points="{star_points(128, 136, 86, 36)}" fill="#ffc933" stroke="#fff1b0" stroke-width="6" stroke-linejoin="round"/>
  <polygon points="{star_points(128, 136, 50, 22)}" fill="#ffe27a"/>
  <polygon points="{star_points(54, 60, 14, 5, 4, 0)}" fill="#ffffff"/>
  <polygon points="{star_points(206, 74, 10, 4, 4, 0)}" fill="#ffffff"/>
  <polygon points="{star_points(204, 206, 12, 4, 4, 0)}" fill="#cfe2ff"/>
""", "#ffe680"),
    ("flame", "#4a1208", "#120403", """
  <path d="M128 232C78 232 54 196 60 156C66 118 98 104 96 62C120 78 128 104 126 124C140 108 146 86 140 58C182 86 206 128 198 172C192 210 166 232 128 232Z"
        fill="#ff5a1f"/>
  <path d="M128 232C98 232 84 210 88 184C92 160 112 150 112 124C130 138 136 156 134 170C146 160 150 146 148 128C170 150 176 178 170 198C164 220 148 232 128 232Z"
        fill="#ffb020"/>
  <path d="M128 232C114 232 106 220 108 206C110 192 122 186 124 170C138 184 146 198 144 210C142 224 136 232 128 232Z" fill="#fff1a8"/>
""", "#ff8a3c"),
    ("crown", "#9e1b2c", "#2c050b", """
  <path d="M46 182L34 88L88 132L128 62L168 132L222 88L210 182Z" fill="#ffc53d" stroke="#fff0b5" stroke-width="6" stroke-linejoin="round"/>
  <rect x="44" y="180" width="168" height="26" rx="6" fill="#e6a315" stroke="#fff0b5" stroke-width="5"/>
  <circle cx="128" cy="150" r="13" fill="#2fbf71" stroke="#ffffff" stroke-width="3"/>
  <circle cx="84" cy="160" r="9" fill="#3a8ef0" stroke="#ffffff" stroke-width="3"/>
  <circle cx="172" cy="160" r="9" fill="#3a8ef0" stroke="#ffffff" stroke-width="3"/>
  <circle cx="34" cy="88" r="8" fill="#ffe27a"/><circle cx="128" cy="62" r="9" fill="#ffe27a"/><circle cx="222" cy="88" r="8" fill="#ffe27a"/>
""", "#ffd36b"),
    ("planet", "#1b2a6b", "#05081e", """
  <circle cx="44" cy="52" r="3" fill="#fff"/><circle cx="214" cy="40" r="2.5" fill="#fff"/>
  <circle cx="200" cy="214" r="3" fill="#fff"/><circle cx="36" cy="200" r="2" fill="#fff"/><circle cx="96" cy="30" r="2" fill="#cfe"/>
  <defs><radialGradient id="p" cx="104" cy="104" r="90" gradientUnits="userSpaceOnUse">
    <stop offset="0" stop-color="#ffcf8a"/><stop offset=".6" stop-color="#e0703a"/><stop offset="1" stop-color="#7a2a1c"/></radialGradient>
    <clipPath id="front"><rect x="0" y="128" width="256" height="128" transform="rotate(-18 128 128)"/></clipPath></defs>
  <ellipse cx="128" cy="128" rx="112" ry="28" fill="none" stroke="#bfe3ff" stroke-width="9" opacity=".75" transform="rotate(-18 128 128)"/>
  <circle cx="128" cy="128" r="64" fill="url(#p)"/>
  <path d="M70 112C100 120 156 120 190 108M66 140C104 150 156 148 192 134" stroke="#ffe1b5" stroke-width="7" fill="none" opacity=".45"/>
  <g clip-path="url(#front)"><ellipse cx="128" cy="128" rx="112" ry="28" fill="none" stroke="#e8f5ff" stroke-width="9" transform="rotate(-18 128 128)"/></g>
""", "#9ccbff"),
    ("rocket", "#3aa0e8", "#0d2a5c", """
  <path d="M96 196C84 212 80 230 78 240C96 232 110 226 120 214Z" fill="#ffb020"/>
  <path d="M128 22C164 50 178 100 170 168H86C78 100 92 50 128 22Z" fill="#f2f6fa" stroke="#28405e" stroke-width="5" stroke-linejoin="round"/>
  <path d="M128 22C146 36 158 56 164 78H92C98 56 110 36 128 22Z" fill="#e2463a"/>
  <circle cx="128" cy="112" r="20" fill="#5cc3ff" stroke="#28405e" stroke-width="6"/>
  <path d="M86 140L52 186L88 176ZM170 140L204 186L168 176Z" fill="#e2463a" stroke="#28405e" stroke-width="5" stroke-linejoin="round"/>
  <path d="M106 168H150L140 196H116Z" fill="#28405e"/>
  <path d="M116 196H140C140 216 134 228 128 240C122 228 116 216 116 196Z" fill="#ffd34d"/>
""", "#d8f0ff"),
    ("melody", "#c2187a", "#3a0626", """
  <path d="M104 60L196 40V164" stroke="#fff" stroke-width="14" fill="none" stroke-linejoin="round"/>
  <path d="M104 60V184" stroke="#fff" stroke-width="14"/>
  <path d="M104 60L196 40V70L104 90Z" fill="#fff"/>
  <ellipse cx="82" cy="186" rx="28" ry="21" fill="#fff" transform="rotate(-20 82 186)"/>
  <ellipse cx="174" cy="166" rx="28" ry="21" fill="#fff" transform="rotate(-20 174 166)"/>
  <circle cx="48" cy="80" r="6" fill="#ffc2e4"/><circle cx="214" cy="206" r="5" fill="#ffc2e4"/>
""", "#ff9fd6"),
    ("headset", "#0f7f8c", "#032227", """
  <path d="M56 150V128C56 84 88 52 128 52C168 52 200 84 200 128V150" stroke="#e8f8fa" stroke-width="16" fill="none" stroke-linecap="round"/>
  <rect x="40" y="132" width="44" height="72" rx="18" fill="#1d2b33" stroke="#e8f8fa" stroke-width="6"/>
  <rect x="172" y="132" width="44" height="72" rx="18" fill="#1d2b33" stroke="#e8f8fa" stroke-width="6"/>
  <rect x="52" y="148" width="20" height="40" rx="8" fill="#5be0c8"/>
  <rect x="184" y="148" width="20" height="40" rx="8" fill="#5be0c8"/>
  <path d="M84 192C96 214 112 220 132 220" stroke="#e8f8fa" stroke-width="7" fill="none" stroke-linecap="round"/>
  <circle cx="138" cy="220" r="10" fill="#5be0c8" stroke="#e8f8fa" stroke-width="4"/>
""", "#a6fff0"),
    ("finish", "#d22d2d", "#3d0707", """
  <rect x="58" y="36" width="10" height="196" rx="4" fill="#d9d9d9"/>
  <path d="M68 44C108 30 140 60 196 44V140C140 156 108 126 68 140Z" fill="#ffffff"/>
  <g fill="#111">
    <path d="M68 44C78 41 87 40 96 41V65C87 64 78 65 68 68Z"/>
    <path d="M124 49C134 53 144 57 154 58V82C144 81 134 77 124 73Z"/>
    <path d="M96 65C106 66 115 69 124 73V97C115 93 106 90 96 89Z"/>
    <path d="M154 82C168 83 182 81 196 76V100C182 105 168 107 154 106Z"/>
    <path d="M68 92C78 89 87 88 96 89V113C87 112 78 113 68 116Z"/>
    <path d="M124 97C134 101 144 105 154 106V130C144 129 134 125 124 121Z"/>
    <path d="M154 58C168 59 182 54 196 44V52C182 57 168 59 154 58Z"/>
    <path d="M96 113C106 114 115 117 124 121V138C115 134 106 132 96 131Z"/>
  </g>
""", "#ffb0a0"),
    ("guardian", "#3d5f86", "#0c1828", """
  <path d="M128 36L204 62V128C204 176 172 212 128 228C84 212 52 176 52 128V62Z" fill="#cfd9e6" stroke="#f4f8fc" stroke-width="6" stroke-linejoin="round"/>
  <path d="M128 52L190 74V128C190 168 164 198 128 212Z" fill="#8ea6c2"/>
  <path d="M128 52L66 74V128C66 168 92 198 128 212Z" fill="#b8c8da"/>
  <path d="M128 84L140 116H174L146 136L156 170L128 150L100 170L110 136L82 116H116Z" fill="#ffcc3a" stroke="#fff3c4" stroke-width="4" stroke-linejoin="round"/>
""", "#cfe4ff"),
    ("spirit", "#4a2a8c", "#120826", """
  <path d="M72 216V118C72 82 96 56 128 56C160 56 184 82 184 118V216L166 200L148 216L128 200L108 216L90 200Z" fill="#f4f0ff"/>
  <ellipse cx="108" cy="122" rx="12" ry="16" fill="#2a1650"/>
  <ellipse cx="148" cy="122" rx="12" ry="16" fill="#2a1650"/>
  <circle cx="112" cy="116" r="4" fill="#fff"/><circle cx="152" cy="116" r="4" fill="#fff"/>
  <path d="M116 156C122 162 134 162 140 156" stroke="#2a1650" stroke-width="6" fill="none" stroke-linecap="round"/>
  <ellipse cx="94" cy="146" rx="9" ry="5" fill="#ffb4d6" opacity=".8"/><ellipse cx="162" cy="146" rx="9" ry="5" fill="#ffb4d6" opacity=".8"/>
""", "#cdb8ff"),
    ("paw", "#e08a12", "#4a2304", """
  <path d="M128 132C160 132 190 166 190 192C190 214 170 222 150 214C140 210 134 208 128 208C122 208 116 210 106 214C86 222 66 214 66 192C66 166 96 132 128 132Z" fill="#fff3e0"/>
  <ellipse cx="82" cy="112" rx="20" ry="26" fill="#fff3e0" transform="rotate(-24 82 112)"/>
  <ellipse cx="174" cy="112" rx="20" ry="26" fill="#fff3e0" transform="rotate(24 174 112)"/>
  <ellipse cx="108" cy="72" rx="20" ry="27" fill="#fff3e0" transform="rotate(-8 108 72)"/>
  <ellipse cx="148" cy="72" rx="20" ry="27" fill="#fff3e0" transform="rotate(8 148 72)"/>
""", "#ffd9a0"),
    ("summit", "#ff8f5a", "#5a1d4a", """
  <circle cx="128" cy="118" r="54" fill="#ffd77a"/>
  <path d="M0 196L70 104L112 156L150 96L256 208V256H0Z" fill="#3a1f4f"/>
  <path d="M70 104L84 122L74 128L62 116ZM150 96L170 120L156 126L142 112L132 120Z" fill="#fbe9ff"/>
  <path d="M0 226L60 180L118 214L180 170L256 224V256H0Z" fill="#24132f"/>
""", "#ffd0a0"),
    ("unit", "#1ab0d8", "#05324a", """
  <rect x="122" y="30" width="12" height="30" fill="#dfe9ef"/><circle cx="128" cy="30" r="11" fill="#ff5a5a" stroke="#fff" stroke-width="3"/>
  <rect x="56" y="62" width="144" height="128" rx="28" fill="#e6eef3" stroke="#0e3550" stroke-width="6"/>
  <rect x="34" y="104" width="22" height="44" rx="8" fill="#b7c8d3" stroke="#0e3550" stroke-width="5"/>
  <rect x="200" y="104" width="22" height="44" rx="8" fill="#b7c8d3" stroke="#0e3550" stroke-width="5"/>
  <rect x="76" y="86" width="104" height="56" rx="18" fill="#0e3550"/>
  <circle cx="106" cy="114" r="13" fill="#62f0ff"/><circle cx="150" cy="114" r="13" fill="#62f0ff"/>
  <rect x="94" y="158" width="68" height="14" rx="7" fill="#0e3550"/>
  <path d="M106 158V172M120 158V172M134 158V172M148 158V172" stroke="#e6eef3" stroke-width="4"/>
""", "#b8f6ff"),
]


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    for i, (name, top, bottom, body, glow) in enumerate(PICTURES, start=1):
        svg = OUT / f"{i:02}.svg"
        png = OUT / f"{i:02}.png"
        svg.write_text(tile(name, top, bottom, body, glow))
        subprocess.run(
            ["magick", "-background", "none", "-density", "96", str(svg),
             "-resize", "256x256!", "-depth", "8", "-strip", f"PNG32:{png}"],
            check=True,
        )
        print(f"{png.relative_to(ROOT)}  {name}")


if __name__ == "__main__":
    main()
