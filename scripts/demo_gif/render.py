#!/usr/bin/env python3
"""Render docs/images/demo.gif, the README's tour of the app, from demo.html.

demo.html redraws the app's screens; it is not a recording. Its texts, icons, colors and model list
are read from the app's sources here, so a changed string shows up at the next render. Layout, and
the drawing of the hot bar, the ring and the budgie, are copies: change them by hand.

Setup (in any folder outside the repository):
    pip install playwright && playwright install chromium
    npm install gifski @fontsource-variable/roboto
Usage:
    python3 scripts/demo_gif/render.py --gifski GIFSKI --font roboto-latin-wght-normal.woff2
    ... --stills 3.5 6.2 --out DIR     # only these seconds, as PNG files, to check a change
"""

import argparse
import base64
import json
import re
import subprocess
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path

from playwright.sync_api import sync_playwright

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
RES = ROOT / "app/src/main/res"
KOTLIN = ROOT / "app/src/main/kotlin/io/github/oorgalorg/budgie"
ANDROID = "{http://schemas.android.com/apk/res/android}"
WIDTH, HEIGHT = 480, 936


def values(path: str, tag: str) -> dict[str, str]:
    root = ET.parse(RES / path).getroot()
    return {e.get("name", ""): "".join(e.itertext()) for e in root.iter(tag)}


def strings() -> dict[str, str]:
    return {
        name: text.replace("\\n", "\n").replace("\\'", "'").replace('\\"', '"')
        for name, text in values("values/strings.xml", "string").items()
    }


def icons() -> dict[str, dict[str, str]]:
    found = {}
    for file in (RES / "drawable").glob("ic_*.xml"):
        root = ET.parse(file).getroot()
        path = root.find("path")
        if path is not None:
            size = root.get(ANDROID + "viewportWidth", "24")
            found[file.stem] = {"size": size, "d": path.get(ANDROID + "pathData", "")}
    return found


def models() -> list[dict[str, str]]:
    source = (KOTLIN / "ModelCatalog.kt").read_text()
    fields = r'Model\(\s+name = "(.*?)",.*?sizeMb = (\d+),\s+accuracy = Accuracy\.(\w+),\s+languages = ModelLanguages\.(\w+)'
    found = [dict(zip(("name", "mb", "accuracy", "languages"), m)) for m in re.findall(fields, source, re.S)]
    if not found:
        raise SystemExit("No models found: ModelCatalog.kt changed its form.")
    return found


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--font", type=Path, required=True)
    parser.add_argument("--gifski", default="gifski")
    parser.add_argument("--chromium", help="a Chromium to use instead of Playwright's own")
    parser.add_argument("--out", type=Path, default=ROOT / "docs/images/demo.gif")
    parser.add_argument("--fps", type=int, default=20)
    parser.add_argument("--scale", type=float, default=1.25)
    parser.add_argument("--quality", type=int, default=70)
    parser.add_argument("--stills", type=float, nargs="+")
    args = parser.parse_args()

    app = {
        "s": strings(), "icons": icons(), "models": models(),
        "c": values("values/colors_m3.xml", "color") | values("values-night/colors_m3.xml", "color")
        | values("values/colors.xml", "color"),
    }
    font = base64.b64encode(args.font.read_bytes()).decode()
    with sync_playwright() as p, tempfile.TemporaryDirectory() as temp:
        browser = p.chromium.launch(executable_path=args.chromium)
        page = browser.new_page(viewport={"width": WIDTH, "height": HEIGHT}, device_scale_factor=args.scale)
        errors: list[str] = []
        page.on("pageerror", lambda e: errors.append(str(e)))
        page.add_init_script(f"window.APP = {json.dumps(app)}")
        page.goto((HERE / "demo.html").as_uri())
        page.add_style_tag(content=f"@font-face{{font-family:Roboto;font-weight:100 900;src:url(data:font/woff2;base64,{font})}}")
        page.evaluate("async () => { for (const w of [400, 500, 700]) await document.fonts.load(w + ' 16px Roboto'); start() }")
        seconds = page.evaluate("DURATION")
        if args.stills:
            args.out.mkdir(parents=True, exist_ok=True)
        folder = args.out if args.stills else Path(temp)
        frames = []
        for i, t in enumerate(args.stills or [n / args.fps for n in range(round(seconds * args.fps))]):
            page.evaluate("t => render(t)", t)
            frames.append(folder / (f"{t:05.2f}.png" if args.stills else f"{i:05d}.png"))
            page.screenshot(path=frames[-1])
        browser.close()
        if errors:
            raise SystemExit("\n".join(errors))
        if not args.stills:
            subprocess.run(
                [args.gifski, "--quiet", "--fps", str(args.fps), "--quality", str(args.quality),
                 "--width", str(round(WIDTH * args.scale)), "-o", args.out, *frames],
                check=True,
            )
            print(f"{args.out}: {seconds} s, {args.out.stat().st_size / 1e6:.1f} MB")


if __name__ == "__main__":
    main()
