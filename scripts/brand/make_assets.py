"""Draws Munin's README assets as SVG, one file per theme.

    python -I -X utf8 scripts/brand/make_assets.py

Writes docs/assets/logo-{light,dark}.svg, docs/assets/hero-{light,dark}.svg, docs/assets/flights-{light,dark}.svg and
docs/assets/social-preview.svg. The raven is the one in the app's icon. Colours follow the design
system: blue only for what stays on the device, amber only for what leaves it.
"""

from pathlib import Path

OUT = Path(__file__).resolve().parents[2] / "docs" / "assets"

# The raven from the app's favicon, drawn in a 100-unit box.
RAVEN = (
    "M62,30 C71,29 81,33 86,40 C82,41.5 75,42 70,43.5 L69,46 L67.5,45.8 L68.5,48.5 L66.8,48.4 L67.6,51 "
    "C73,56 72,64 66,70 C61,75 54,77 47,77 L31,85.5 L25.5,82.5 L29,79 L38,70 C40,58 44,44 51,36 "
    "C54,30.5 57,29 62,30 Z M62.7,35.5 a1.8,1.8 0 1,0 3.6,0 a1.8,1.8 0 1,0 -3.6,0 Z "
    "M58,48 C60.5,59 54.5,68.5 42,74.5 C52.5,66.5 57,58.5 56.4,48.4 Z M54,76 h2.4 v9 h-2.4 Z "
    "M59.5,75 h2.4 v10 h-2.4 Z M38,85 h36 a1.4,1.4 0 0,1 0,2.8 h-36 a1.4,1.4 0 0,1 0,-2.8 Z"
)

THEMES = {
    "light": {
        "ink": "#18191B", "muted": "#5B5E66", "faint": "#8A8D94", "line": "#D9DADF",
        "card": "#FFFFFF", "well": "#F3F2F6", "blue": "#1C41E2", "blue_soft": "#E8ECFE",
        "amber": "#A84B05", "amber_soft": "#FCEFE3", "on_blue": "#FFFFFF",
    },
    "dark": {
        "ink": "#ECEDEF", "muted": "#A6A9B0", "faint": "#7D8088", "line": "#30343B",
        "card": "#17191C", "well": "#1E2125", "blue": "#6F86FF", "blue_soft": "#1B2350",
        "amber": "#F0A04B", "amber_soft": "#3A2610", "on_blue": "#FFFFFF",
    },
}

SERIF = "Newsreader, 'Iowan Old Style', Georgia, 'Times New Roman', serif"
SANS = "'Plus Jakarta Sans', 'Segoe UI', system-ui, -apple-system, Helvetica, Arial, sans-serif"
MONO = "'JetBrains Mono', 'SFMono-Regular', Consolas, 'Liberation Mono', monospace"


def mark(x: float, y: float, size: float, t: dict, eye_blue: bool = False) -> str:
    """The app icon: a white raven on a blue squircle, with the thought that flies drawn as an amber spark."""
    s = size / 112
    return f"""
  <g transform="translate({x} {y}) scale({s:.4f})">
    <rect width="112" height="112" rx="30" fill="{t['blue']}"/>
    <path fill="{t['on_blue']}" fill-rule="evenodd" transform="translate(-1 -4.9) scale(1.28)" d="{RAVEN}"/>
    <path d="M100 24 C112 10 124 6 136 8" fill="none" stroke="{t['amber']}" stroke-width="3" stroke-linecap="round" stroke-dasharray="1 7"/>
    <circle cx="140" cy="8" r="6" fill="{t['amber']}"/>
  </g>"""


def logo(t: dict) -> str:
    return f"""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 560 150" width="560" height="150" role="img" aria-labelledby="t d">
  <title id="t">Munin</title>
  <desc id="d">A white raven on a blue square, and the word Munin. Your scroll, remembered.</desc>{mark(12, 22, 108, t)}
  <text x="162" y="92" font-family="{SERIF}" font-size="72" font-weight="600" letter-spacing="-1" fill="{t['ink']}">Munin</text>
  <text x="165" y="126" font-family="{SANS}" font-size="20" fill="{t['muted']}">Your scroll, remembered.</text>
</svg>
"""


def hero(t: dict) -> str:
    """The idea in one picture: a reel's words go to the privacy router; your data stays, a creator's public words may fly."""
    return f"""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1200 420" width="1200" height="420" role="img" aria-labelledby="ht hd">
  <title id="ht">How Munin decides where AI runs</title>
  <desc id="hd">A reel you watched goes to the privacy router. Your searches, history, sensitive topics and images stay on the device with Gemini Nano 4 or Gemma 4. Only a creator's public words may go to Gemini in the cloud through Firebase AI Logic, and only after the ledger has recorded them.</desc>
  <style>
    .t {{ font-family: {SANS}; fill: {t['ink']}; }}
    .m {{ font-family: {SANS}; fill: {t['muted']}; }}
    .c {{ font-family: {MONO}; }}
    .flow {{ animation: dash 1.6s linear infinite; }}
    @keyframes dash {{ to {{ stroke-dashoffset: -24; }} }}
    @media (prefers-reduced-motion: reduce) {{ .flow {{ animation: none; }} .dot {{ display: none; }} }}
  </style>
  <defs>
    <path id="p-in" d="M262 210 C320 210 340 210 420 210"/>
    <path id="p-device" d="M660 196 C730 196 740 112 836 112"/>
    <path id="p-cloud" d="M660 224 C700 224 704 312 760 312 C790 312 806 312 836 312"/>
  </defs>

  <!-- the reel -->
  <rect x="40" y="96" width="222" height="228" rx="22" fill="{t['card']}" stroke="{t['line']}" stroke-width="1.5"/>
  <rect x="60" y="116" width="182" height="104" rx="12" fill="{t['well']}"/>
  <path d="M141 152 l26 16 -26 16 Z" fill="{t['faint']}"/>
  <text x="60" y="248" class="t" font-size="17" font-weight="600">A reel you watched</text>
  <rect x="60" y="262" width="164" height="8" rx="4" fill="{t['line']}"/>
  <rect x="60" y="278" width="120" height="8" rx="4" fill="{t['line']}"/>
  <text x="60" y="308" class="m" font-size="13">creator · caption · your attention</text>

  <!-- the router -->
  <rect x="420" y="150" width="240" height="120" rx="20" fill="{t['card']}" stroke="{t['ink']}" stroke-width="2"/>
  <text x="540" y="198" class="t" font-size="20" font-weight="700" text-anchor="middle">Privacy router</text>
  <text x="540" y="224" class="m" font-size="13.5" text-anchor="middle">whose data? how sensitive?</text>
  <text x="540" y="244" class="m" font-size="13.5" text-anchor="middle">which mode? which engines?</text>

  <!-- on this device -->
  <rect x="836" y="40" width="324" height="144" rx="20" fill="{t['blue_soft']}" stroke="{t['blue']}" stroke-width="2"/>
  <text x="860" y="78" class="t" font-size="19" font-weight="700" fill="{t['blue']}">On this device</text>
  <text x="860" y="106" class="t" font-size="15.5">Gemini Nano 4 · Gemma 4</text>
  <text x="860" y="134" class="m" font-size="13.5">your searches · history · habits</text>
  <text x="860" y="156" class="m" font-size="13.5">sensitive topics · every image</text>

  <!-- the cloud -->
  <rect x="836" y="240" width="324" height="144" rx="20" fill="{t['amber_soft']}" stroke="{t['amber']}" stroke-width="2" stroke-dasharray="7 5"/>
  <text x="860" y="278" class="t" font-size="19" font-weight="700" fill="{t['amber']}">Gemini in the cloud</text>
  <text x="860" y="306" class="t" font-size="15.5">through Firebase AI Logic + App Check</text>
  <text x="860" y="334" class="m" font-size="13.5">only a creator's public words,</text>
  <text x="860" y="356" class="m" font-size="13.5">only when you allow it</text>

  <!-- flows -->
  <use href="#p-in" fill="none" stroke="{t['faint']}" stroke-width="2.5"/>
  <use href="#p-device" fill="none" stroke="{t['blue']}" stroke-width="3" stroke-dasharray="8 4" class="flow"/>
  <use href="#p-cloud" fill="none" stroke="{t['amber']}" stroke-width="2.5" stroke-dasharray="3 9" class="flow"/>
  <text x="700" y="96" class="c" font-size="12.5" fill="{t['blue']}">ONLY_ON_DEVICE</text>
  <text x="694" y="356" class="c" font-size="12.5" text-anchor="end" fill="{t['amber']}">PREFER_IN_CLOUD</text>

  <!-- the ledger: written before anything leaves -->
  <rect x="724" y="296" width="104" height="32" rx="16" fill="{t['card']}" stroke="{t['amber']}" stroke-width="1.5"/>
  <text x="776" y="317" class="c" font-size="12" text-anchor="middle" fill="{t['amber']}">ledger first</text>

  <!-- moving thoughts -->
  <circle class="dot" r="6" fill="{t['ink']}"><animateMotion dur="2.4s" repeatCount="indefinite"><mpath href="#p-in"/></animateMotion></circle>
  <circle class="dot" r="6" fill="{t['blue']}" opacity="0"><set attributeName="opacity" to="1" begin="1.2s"/><animateMotion dur="2.4s" begin="1.2s" repeatCount="indefinite"><mpath href="#p-device"/></animateMotion></circle>
  <circle class="dot" r="6" fill="{t['blue']}" opacity="0"><set attributeName="opacity" to="1" begin="2.4s"/><animateMotion dur="2.4s" begin="2.4s" repeatCount="indefinite"><mpath href="#p-device"/></animateMotion></circle>
  <circle class="dot" r="5" fill="{t['amber']}" opacity="0"><set attributeName="opacity" to="1" begin="3s"/><animateMotion dur="4.8s" begin="3s" repeatCount="indefinite" keyPoints="0;1;1" keyTimes="0;0.5;1" calcMode="linear"><mpath href="#p-cloud"/></animateMotion></circle>
</svg>
"""


FLIGHT_ROWS = [
    ("09:41:02", "REEL_SUMMARY", True, "Gemini Nano 4", "nothing sent"),
    ("09:41:03", "CARD_EXTRACT", True, "Gemini Nano 4", "nothing sent"),
    ("09:41:07", "TRANSLATE", False, "Gemini, cloud", "214 B · sha256 9f2c…e07a · creator's caption"),
    ("09:41:12", "ANSWER", True, "Gemma 4", "nothing sent: your question stays here"),
    ("09:41:15", "SENSITIVITY_SCREEN", True, "Gemini Nano 4", "health topic: kept on this device"),
]


def flights(t: dict) -> str:
    """The AI ledger as a live feed: each request appears as it is recorded, stayed in blue, left in amber."""
    rows, frames = [], []
    for i, (time, task, stayed, engine, sent) in enumerate(FLIGHT_ROWS):
        y = 118 + i * 52
        start = 6 + i * 13
        frames.append(
            f"@keyframes r{i} {{ 0%, {start}% {{ opacity: 0; transform: translateY(8px); }} "
            f"{start + 4}%, 90% {{ opacity: 1; transform: none; }} 100% {{ opacity: 0; }} }} "
            f".r{i} {{ animation: r{i} 11s ease-out infinite; }}"
        )
        chip_fill, chip_ink, label = (t["blue_soft"], t["blue"], "stayed") if stayed else (t["amber_soft"], t["amber"], "left")
        rows.append(f"""
  <g class="r{i}">
    <line x1="40" y1="{y + 22}" x2="1160" y2="{y + 22}" stroke="{t['line']}"/>
    <text x="40" y="{y}" class="c m" font-size="15">{time}</text>
    <text x="150" y="{y}" class="c t" font-size="15" font-weight="600">{task}</text>
    <rect x="390" y="{y - 17}" width="74" height="24" rx="12" fill="{chip_fill}"/>
    <text x="427" y="{y}" class="t" font-size="13" font-weight="700" text-anchor="middle" fill="{chip_ink}">{label}</text>
    <text x="490" y="{y}" class="t" font-size="15">{engine}</text>
    <text x="700" y="{y}" class="m" font-size="14.5">{sent}</text>
  </g>""")
    return f"""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1200 400" width="1200" height="400" role="img" aria-labelledby="ft fd">
  <title id="ft">Flights: every AI request, recorded before it runs</title>
  <desc id="fd">An illustration of Munin's Flights screen. Five AI requests appear one by one. Four stayed on the device. One translation left for Gemini in the cloud, with its size and SHA-256 digest recorded before it was sent.</desc>
  <style>
    .t {{ font-family: {SANS}; fill: {t['ink']}; }}
    .m {{ font-family: {SANS}; fill: {t['muted']}; }}
    .c {{ font-family: {MONO}; }}
    {" ".join(frames)}
    @media (prefers-reduced-motion: reduce) {{ {" ".join(f".r{i} {{ animation: none; }}" for i in range(len(FLIGHT_ROWS)))} }}
  </style>
  <rect x="1" y="1" width="1198" height="398" rx="22" fill="{t['card']}" stroke="{t['line']}" stroke-width="1.5"/>
  <circle cx="44" cy="46" r="7" fill="{t['blue']}"><animate attributeName="opacity" values="1;0.25;1" dur="1.6s" repeatCount="indefinite"/></circle>
  <text x="62" y="52" class="t" font-size="19" font-weight="700">Flights</text>
  <text x="150" y="52" class="m" font-size="15">every AI request, written to the encrypted ledger before it runs</text>
  <text x="1160" y="52" class="c m" font-size="12.5" text-anchor="end">illustration</text>
  <line x1="40" y1="76" x2="1160" y2="76" stroke="{t['ink']}" stroke-width="1.5"/>{"".join(rows)}
</svg>
"""


def social(t: dict) -> str:
    """The 1280x640 card GitHub shows when the repository is shared."""
    return f"""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1280 640" width="1280" height="640">
  <rect width="1280" height="640" fill="#FAF9FB"/>
  <rect x="0" y="600" width="1280" height="40" fill="{t['blue']}"/>{mark(96, 140, 168, t)}
  <text x="330" y="246" font-family="{SERIF}" font-size="112" font-weight="600" letter-spacing="-2" fill="{t['ink']}">Munin</text>
  <text x="334" y="306" font-family="{SANS}" font-size="34" fill="{t['muted']}">Your scroll, remembered.</text>
  <text x="96" y="430" font-family="{SANS}" font-size="30" fill="{t['ink']}">A private memory platform for short-form video.</text>
  <text x="96" y="478" font-family="{SANS}" font-size="30" fill="{t['ink']}">Gemini Nano 4 on the device; the cloud only when a privacy router allows it.</text>
  <text x="96" y="556" font-family="{MONO}" font-size="24" fill="{t['blue']}">Firebase AI Logic · Android · Web · Chrome</text>
</svg>
"""


def thumbnail(t: dict) -> str:
    """Devpost's 3:2 gallery card: large enough to read at thumbnail size."""
    return f"""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1500 1000" width="1500" height="1000">
  <rect width="1500" height="1000" fill="#FAF9FB"/>{mark(120, 150, 300, t)}
  <text x="500" y="320" font-family="{SERIF}" font-size="176" font-weight="600" letter-spacing="-3" fill="{t['ink']}">Munin</text>
  <text x="508" y="412" font-family="{SANS}" font-size="52" fill="{t['muted']}">Your scroll, remembered.</text>
  <text x="120" y="600" font-family="{SANS}" font-size="54" font-weight="700" fill="{t['ink']}">Private memory for short-form video</text>
  <rect x="120" y="680" width="600" height="104" rx="52" fill="{t['blue']}"/>
  <text x="420" y="747" font-family="{SANS}" font-size="40" font-weight="700" fill="#FFFFFF" text-anchor="middle">Gemini Nano 4 on device</text>
  <rect x="750" y="680" width="630" height="104" rx="52" fill="none" stroke="{t['amber']}" stroke-width="5" stroke-dasharray="14 10"/>
  <text x="1065" y="747" font-family="{SANS}" font-size="40" font-weight="700" fill="{t['amber']}" text-anchor="middle">Cloud only for public words</text>
  <text x="120" y="900" font-family="{MONO}" font-size="40" fill="{t['blue']}">Firebase AI Logic · Android · Web · Chrome</text>
</svg>
"""


def main() -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    for name, t in THEMES.items():
        (OUT / f"logo-{name}.svg").write_text(logo(t), encoding="utf-8", newline="\n")
        (OUT / f"hero-{name}.svg").write_text(hero(t), encoding="utf-8", newline="\n")
        (OUT / f"flights-{name}.svg").write_text(flights(t), encoding="utf-8", newline="\n")
    (OUT / "social-preview.svg").write_text(social(THEMES["light"]), encoding="utf-8", newline="\n")
    (OUT / "devpost-thumbnail.svg").write_text(thumbnail(THEMES["light"]), encoding="utf-8", newline="\n")
    print("wrote", sorted(p.name for p in OUT.glob("*.svg")))


if __name__ == "__main__":
    main()
