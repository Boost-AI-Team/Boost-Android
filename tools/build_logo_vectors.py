"""Rebuild the brand vectors from the logo geometry.

logo.svg is the single source of truth for the Boost mark: the geometry below
was fitted against logo.png (the 1600x1600 master) and the same path data is
emitted for the in-app drawable and for the adaptive launcher foreground, each
mapped onto its own viewport at the artwork's natural scale - the mark is never
upscaled beyond the framing it has in logo.png.

Usage:
    python tools/build_logo_vectors.py
"""
import math
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app", "src", "main", "res")

# --- base construction (800 unit design space) -------------------------------
# hexagon ring + centre circle + three connectors, all stroked.
HEX = [
    ("Q", (380.0, 131.55), (400.0, 120.0), (420.0, 131.55)),
    ("L", (420.0, 131.55), None, (622.49, 248.45)),
    ("Q", (622.49, 248.45), (642.49, 260.0), (642.49, 283.09)),
    ("L", (642.49, 283.09), None, (642.49, 516.91)),
    ("Q", (642.49, 516.91), (642.49, 540.0), (622.49, 551.55)),
    ("L", (622.49, 551.55), None, (420.0, 668.45)),
    ("Q", (420.0, 668.45), (400.0, 680.0), (380.0, 668.45)),
    ("L", (380.0, 668.45), None, (177.51, 551.55)),
    ("Q", (177.51, 551.55), (157.51, 540.0), (157.51, 516.91)),
    ("L", (157.51, 516.91), None, (157.51, 283.09)),
    ("Q", (157.51, 283.09), (157.51, 260.0), (177.51, 248.45)),
    ("L", (177.51, 248.45), None, (380.0, 131.55)),
]
BASE_TOP_ARC = ("Q", (380.0, 131.55), (400.0, 120.0), (420.0, 131.55))
BASE_BOT_ARC = ("Q", (420.0, 668.45), (400.0, 680.0), (380.0, 668.45))
BASE_CORNER_R = ("Q", (622.49, 248.45), (642.49, 260.0), (642.49, 283.09))
BASE_CORNER_L = ("Q", (177.51, 248.45), (157.51, 260.0), (157.51, 283.09))
BASE_CIRCLE = (400.0, 400.0, 78.0)

SCALE = 0.854      # uniform scale of the base construction
STROKE = 37.0      # stroke width in the 800 unit space
CONNECTOR_DEG = 30.0   # connectors meet the circle at 30 degrees above centre


def sc(p):
    """Scale a base point into the artwork space."""
    return (400.0 + (p[0] - 400.0) * SCALE, 400.0 + (p[1] - 400.0) * SCALE)


def fmt(v):
    return f"{v:.2f}".rstrip("0").rstrip(".")


def quad_mid(kind, a, c, b):
    """Mid point of a quadratic curve."""
    p0, cp, p1 = sc(a), sc(c), sc(b)
    return (0.25 * p0[0] + 0.5 * cp[0] + 0.25 * p1[0],
            0.25 * p0[1] + 0.5 * cp[1] + 0.25 * p1[1])


def hexagon_path():
    start = sc(HEX[0][1])
    out = [f"M {fmt(start[0])},{fmt(start[1])}"]
    for kind, a, c, b in HEX:
        p = sc(b)
        if kind == "Q":
            q = sc(c)
            out.append(f"Q {fmt(q[0])},{fmt(q[1])} {fmt(p[0])},{fmt(p[1])}")
        else:
            out.append(f"L {fmt(p[0])},{fmt(p[1])}")
    out.append("Z")
    return " ".join(out)


def circle_path():
    r = BASE_CIRCLE[2] * SCALE
    cx = BASE_CIRCLE[0]
    return (f"M {fmt(cx - r)},{fmt(BASE_CIRCLE[1])} "
            f"A {fmt(r)},{fmt(r)} 0 1,1 {fmt(cx + r)},{fmt(BASE_CIRCLE[1])} "
            f"A {fmt(r)},{fmt(r)} 0 1,1 {fmt(cx - r)},{fmt(BASE_CIRCLE[1])}")


def connector_paths():
    r_out = BASE_CIRCLE[2] * SCALE + STROKE / 2.0
    ang = math.radians(-CONNECTOR_DEG)
    end_r = (400.0 + r_out * math.cos(ang), 400.0 + r_out * math.sin(ang))
    end_l = (400.0 - r_out * math.cos(ang), 400.0 + r_out * math.sin(ang))
    start_r = quad_mid(*BASE_CORNER_R)
    start_l = quad_mid(*BASE_CORNER_L)
    return [
        (start_r, end_r),
        (start_l, end_l),
    ]


def stem_path():
    """Vertical stem from the hexagon bottom corner up to the circle."""
    bottom = quad_mid(*BASE_BOT_ARC)
    top = 400.0 + BASE_CIRCLE[2] * SCALE + STROKE / 2.0
    return (400.0, bottom[1]), (400.0, top)


def stroke_attrs(color, width=STROKE):
    return (f'android:fillColor="#00000000" android:strokeWidth="{fmt(width)}" '
            f'android:strokeLineCap="round" android:strokeLineJoin="round" '
            f'android:strokeColor="{color}"')


def build_svg():
    lines = [
        '<svg xmlns="http://www.w3.org/2000/svg" width="800" height="800" viewBox="0 0 800 800" role="img" aria-label="Boost AI">',
        '  <style>',
        '    .hex-ring {',
        '      --ink: #000000;',
        f'      --w: {fmt(STROKE)};',
        '      fill: none;',
        '      stroke: var(--ink);',
        '      stroke-width: var(--w);',
        '      stroke-linecap: round;',
        '      stroke-linejoin: round;',
        '    }',
        '  </style>',
        '',
        '  <g class="hex-ring">',
        f'    <path d="{hexagon_path()}"/>',
        f'    <circle cx="400" cy="400" r="{fmt(BASE_CIRCLE[2] * SCALE)}"/>',
    ]
    for a, b in connector_paths():
        lines.append(f'    <path d="M {fmt(a[0])},{fmt(a[1])} L {fmt(b[0])},{fmt(b[1])}"/>')
    s0, s1 = stem_path()
    lines.append(f'    <path d="M {fmt(s0[0])},{fmt(s0[1])} L {fmt(s1[0])},{fmt(s1[1])}"/>')
    lines.append('  </g>')
    lines.append('</svg>')
    return "\n".join(lines) + "\n"


def build_drawable(name, width, height, viewport, color, scale=None):
    paths = [
        f'        <path\n            android:pathData="{hexagon_path()}"\n            {stroke_attrs(color)} />',
        f'        <path\n            android:pathData="{circle_path()}"\n            {stroke_attrs(color)} />',
    ]
    for a, b in connector_paths():
        d = f"M {fmt(a[0])},{fmt(a[1])} L {fmt(b[0])},{fmt(b[1])}"
        paths.append(f'        <path\n            android:pathData="{d}"\n            {stroke_attrs(color)} />')
    s0, s1 = stem_path()
    d = f"M {fmt(s0[0])},{fmt(s0[1])} L {fmt(s1[0])},{fmt(s1[1])}"
    paths.append(f'        <path\n            android:pathData="{d}"\n            {stroke_attrs(color)} />')
    body = "\n".join(paths)
    if scale is None:
        inner = body
    else:
        inner = (f'    <group\n        android:scaleX="{scale:.4f}"\n'
                 f'        android:scaleY="{scale:.4f}">\n{body}\n    </group>')
    return (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        f'<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        f'    android:width="{width}"\n'
        f'    android:height="{height}"\n'
        f'    android:viewportWidth="{viewport}"\n'
        f'    android:viewportHeight="{viewport}">\n'
        f'{inner}\n'
        '</vector>\n'
    )


def main():
    svg = build_svg()
    with open(os.path.join(ROOT, "logo.svg"), "w", encoding="utf-8") as fh:
        fh.write(svg)

    drawable = os.path.join(RES, "drawable")
    with open(os.path.join(drawable, "ic_boost_logo.xml"), "w", encoding="utf-8") as fh:
        fh.write(build_drawable("ic_boost_logo", "24dp", "24dp", "800", "#FFFFFF"))

    # adaptive foreground: the artwork keeps its own framing inside the 108dp
    # canvas, so the mark sits at 56% of the width instead of being blown up.
    with open(os.path.join(drawable, "ic_launcher_foreground.xml"), "w", encoding="utf-8") as fh:
        fh.write(build_drawable("ic_launcher_foreground", "108dp", "108dp", "108", "#E8750C", scale=108.0 / 800.0))

    print("logo.svg, ic_boost_logo.xml, ic_launcher_foreground.xml written")


if __name__ == "__main__":
    main()
