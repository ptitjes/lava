#!/usr/bin/env python3
"""
Generate Android adaptive icon vector drawables and iOS 1024x1024 AppIcon PNGs
from the canonical LavaLogoImageVector geometry (ui-icons/src/LavaIcons.kt).

Requirements:
  - python3
  - inkscape (used for boolean path union/difference and SVG -> PNG rasterization)
"""

from __future__ import annotations

import os
import subprocess
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

# Canonical LavaLogoImageVector geometry (from ui-icons/src/LavaIcons.kt)
LOGO_W = 89.45706
LOGO_H = 86.17494
GROUP_TX = -33.51561
GROUP_TY = -105.61736

PATH_BLOB_1 = (
    "M38.45198,138.91133 "
    "c8.034175,-14.81492 24.172178,-26.00752 45.276088,-31.89458 "
    "c25.870821,-7.216835 40.617291,14.67976 39.143711,38.15152 "
    "c-1.47357,23.47176 -27.930221,47.35075 -61.275175,39.99631 "
    "c-33.036109,-7.28632 -31.178799,-31.43833 -23.144624,-46.25325 z"
)

PATH_BLOB_2 = (
    "M115.25174,179.34638 "
    "c9.35067,-14.89736 5.84359,-34.42296 -0.1311,-46.62892 "
    "c-2.98734,-6.10298 -12.01922,-15.82513 -25.520171,-18.81511 "
    "c-13.500949,-2.98998 -31.470953,0.75222 -40.179395,13.29974 "
    "c-17.416886,25.09505 -3.08724,44.51713 2.020486,49.05295 "
    "c5.107724,4.5358 19.435036,14.90011 34.890039,15.48486 "
    "c15.455001,0.58475 22.559301,-3.73552 28.920141,-12.39352 z"
)

PATH_NODES = (
    "M87.56998,123.27072 "
    "a6.747981,6.655297 0 0,0 -6.747913,6.65539 "
    "a6.747981,6.655297 0 0,0 0.869714,3.26337 "
    "l-14.388269,13.16717 "
    "a6.655297,6.655297 0 0,0 -4.378027,-1.64281 "
    "a6.655297,6.655297 0 0,0 -6.655408,6.65541 "
    "a6.655297,6.655297 0 0,0 6.655408,6.65489 "
    "a6.655297,6.655297 0 0,0 5.449796,-2.83962 "
    "l18.888769,7.91528 "
    "a6.655297,6.655297 0 0,0 -0.18965,1.56528 "
    "a6.655297,6.655297 0 0,0 6.65541,6.65489 "
    "a6.655297,6.655297 0 0,0 6.654891,-6.65489 "
    "a6.655297,6.655297 0 0,0 -6.654891,-6.6554 "
    "a6.655297,6.655297 0 0,0 -5.36918,2.73059 "
    "l-18.948203,-7.88531 "
    "a6.655297,6.655297 0 0,0 0.168466,-1.48571 "
    "a6.655297,6.655297 0 0,0 -0.867648,-3.28507 "
    "l14.574825,-13.01833 "
    "a6.747981,6.655297 0 0,0 4.28191,1.51567 "
    "a6.747981,6.655297 0 0,0 6.7479,-6.6554 "
    "a6.747981,6.655297 0 0,0 -6.7479,-6.6554 z"
)


def compute_cutout_path() -> str:
    """Use Inkscape to compute union(blob1, blob2) \\ nodes as a single SVG path `d`."""
    with tempfile.TemporaryDirectory() as tmpdir:
        in_svg = Path(tmpdir) / "in.svg"
        out_svg = Path(tmpdir) / "out.svg"
        in_svg.write_text(
            f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {LOGO_W} {LOGO_H}">
  <path id="blob1" d="{PATH_BLOB_1}" fill="#000000"/>
  <path id="blob2" d="{PATH_BLOB_2}" fill="#000000"/>
  <path id="nodes" d="{PATH_NODES}" fill="#ffffff"/>
</svg>
''',
            encoding="utf-8",
        )
        subprocess.run(
            [
                "inkscape",
                str(in_svg),
                "--actions=select-by-id:blob1,blob2;path-union;select-all;path-difference;export-filename:"
                + str(out_svg)
                + ";export-plain-svg;export-do",
            ],
            check=True,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        tree = ET.parse(out_svg)
        root = tree.getroot()
        ns = {"svg": "http://www.w3.org/2000/svg"}
        paths = root.findall(".//svg:path", ns)
        if len(paths) != 1:
            raise RuntimeError(f"Expected 1 resulting cutout path, found {len(paths)}")
        return paths[0].attrib["d"]


def write_android_icons(cutout_path: str) -> None:
    res_dir = ROOT / "app" / "androidApp" / "res"

    # 108dp canvas, 66dp safe zone -> scale logo to 60dp wide (~57.8dp tall)
    target_w = 60.0
    scale = target_w / LOGO_W
    target_h = LOGO_H * scale
    tx = (108.0 - target_w) / 2.0 + GROUP_TX * scale
    ty = (108.0 - target_h) / 2.0 + GROUP_TY * scale

    # Background: solid black
    bg_path = res_dir / "drawable" / "ic_launcher_background.xml"
    bg_path.write_text(
        '''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path
        android:fillColor="#000000"
        android:pathData="M0,0h108v108h-108z" />
</vector>
''',
        encoding="utf-8",
    )

    # Foreground: full-color Lava logo
    fg_path = res_dir / "drawable-v24" / "ic_launcher_foreground.xml"
    fg_path.write_text(
        f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <group
        android:translateX="{tx:.5f}"
        android:translateY="{ty:.5f}"
        android:scaleX="{scale:.6f}"
        android:scaleY="{scale:.6f}">
        <path android:pathData="{PATH_BLOB_1}">
            <aapt:attr name="android:fillColor">
                <gradient
                    android:type="linear"
                    android:startX="109.32968"
                    android:startY="162.43358"
                    android:endX="75.978935"
                    android:endY="132.62224">
                    <item android:offset="0" android:color="#FF7D89BD" />
                    <item android:offset="1" android:color="#FF6ED3BF" />
                </gradient>
            </aapt:attr>
        </path>
        <path
            android:fillAlpha="0.850837"
            android:pathData="{PATH_BLOB_2}">
            <aapt:attr name="android:fillColor">
                <gradient
                    android:type="linear"
                    android:startX="104.7604"
                    android:startY="187.70221"
                    android:endX="66.207626"
                    android:endY="142.6044">
                    <item android:offset="0" android:color="#FF8134CF" />
                    <item android:offset="1" android:color="#FF54CFB3" />
                </gradient>
            </aapt:attr>
        </path>
        <path
            android:fillColor="#FFF4F4"
            android:pathData="{PATH_NODES}" />
    </group>
</vector>
''',
        encoding="utf-8",
    )

    # Monochrome: blob silhouette with 3-node cutout
    mono_path = res_dir / "drawable" / "ic_launcher_monochrome.xml"
    mono_path.write_text(
        f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <group
        android:translateX="{tx:.5f}"
        android:translateY="{ty:.5f}"
        android:scaleX="{scale:.6f}"
        android:scaleY="{scale:.6f}">
        <path
            android:fillColor="#000000"
            android:pathData="{cutout_path}" />
    </group>
</vector>
''',
        encoding="utf-8",
    )

    # Adaptive icon descriptors
    adaptive_xml = '''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />
</adaptive-icon>
'''
    (res_dir / "mipmap-anydpi-v26" / "ic_launcher.xml").write_text(adaptive_xml, encoding="utf-8")
    (res_dir / "mipmap-anydpi-v26" / "ic_launcher_round.xml").write_text(adaptive_xml, encoding="utf-8")


def render_svg_to_png(svg_content: str, out_png: Path, size: int = 1024) -> None:
    with tempfile.TemporaryDirectory() as tmpdir:
        svg_file = Path(tmpdir) / "icon.svg"
        svg_file.write_text(svg_content, encoding="utf-8")
        subprocess.run(
            [
                "inkscape",
                str(svg_file),
                f"--export-width={size}",
                f"--export-height={size}",
                f"--export-filename={out_png}",
            ],
            check=True,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )


def write_ios_icons(cutout_path: str) -> None:
    iconset_dir = ROOT / "app" / "iosApp" / "src" / "Assets.xcassets" / "AppIcon.appiconset"

    size = 1024.0
    target_w = size * 0.72  # 737.28px wide, balanced inside iOS squircle
    scale = target_w / LOGO_W
    target_h = LOGO_H * scale
    tx = (size - target_w) / 2.0 + GROUP_TX * scale
    ty = (size - target_h) / 2.0 + GROUP_TY * scale

    def color_svg(bg_color: str) -> str:
        return f'''<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="0 0 1024 1024">
  <defs>
    <linearGradient id="g1" gradientUnits="userSpaceOnUse" x1="109.32968" y1="162.43358" x2="75.978935" y2="132.62224">
      <stop offset="0" stop-color="#7D89BD"/>
      <stop offset="1" stop-color="#6ED3BF"/>
    </linearGradient>
    <linearGradient id="g2" gradientUnits="userSpaceOnUse" x1="104.7604" y1="187.70221" x2="66.207626" y2="142.6044">
      <stop offset="0" stop-color="#8134CF"/>
      <stop offset="1" stop-color="#54CFB3"/>
    </linearGradient>
  </defs>
  <rect width="1024" height="1024" fill="{bg_color}"/>
  <g transform="translate({tx:.5f} {ty:.5f}) scale({scale:.6f})">
    <path d="{PATH_BLOB_1}" fill="url(#g1)"/>
    <path d="{PATH_BLOB_2}" fill="url(#g2)" fill-opacity="0.850837"/>
    <path d="{PATH_NODES}" fill="#FFF4F4"/>
  </g>
</svg>
'''

    tinted_svg = f'''<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="0 0 1024 1024">
  <rect width="1024" height="1024" fill="#000000"/>
  <g transform="translate({tx:.5f} {ty:.5f}) scale({scale:.6f})">
    <path d="{cutout_path}" fill="#FFFFFF"/>
  </g>
</svg>
'''

    render_svg_to_png(color_svg("#000000"), iconset_dir / "app-icon-1024.png")
    render_svg_to_png(color_svg("#1C1C1E"), iconset_dir / "app-icon-dark-1024.png")
    render_svg_to_png(tinted_svg, iconset_dir / "app-icon-tinted-1024.png")

    (iconset_dir / "Contents.json").write_text(
        '''{
  "images": [
    {
      "filename": "app-icon-1024.png",
      "idiom": "universal",
      "platform": "ios",
      "size": "1024x1024"
    },
    {
      "appearances": [
        {
          "appearance": "luminosity",
          "value": "dark"
        }
      ],
      "filename": "app-icon-dark-1024.png",
      "idiom": "universal",
      "platform": "ios",
      "size": "1024x1024"
    },
    {
      "appearances": [
        {
          "appearance": "luminosity",
          "value": "tinted"
        }
      ],
      "filename": "app-icon-tinted-1024.png",
      "idiom": "universal",
      "platform": "ios",
      "size": "1024x1024"
    }
  ],
  "info": {
    "author": "xcode",
    "version": 1
  }
}
''',
        encoding="utf-8",
    )


def main() -> None:
    cutout_path = compute_cutout_path()
    write_android_icons(cutout_path)
    write_ios_icons(cutout_path)
    print("Successfully generated Android and iOS app icons.")


if __name__ == "__main__":
    main()
