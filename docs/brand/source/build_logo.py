"""Build every ProViewer logo master from code.

Usage (needs fontTools for the wordmark; a venv is fine):
    python build_logo.py            # writes ../logo/*.svg and the Android res files

The symbol is the "Panel P": a manga page split into panels by 16-unit gutters,
with the bottom-right panel left out so the remaining panels read as a P.
"""
import math
import os

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.normpath(os.path.join(HERE, "..", "logo"))
RES = os.path.normpath(os.path.join(HERE, "..", "..", "..", "app", "src", "main", "res"))
FONT = os.path.join(HERE, "fonts", "Manrope.ttf")

VERMILION = "#E0402A"  # Panel Vermilion
INK = "#16171B"        # Ink
PAPER = "#FFFFFF"

OPTICAL = (6, 5)  # icon-context nudge (256 units): the P's mass sits up-left
R = 36  # outer page corner radius (256-unit canvas)


# ---------------------------------------------------------------- geometry
def rpoly(pts, radii):
    """Closed polygon with a per-vertex corner radius, as SVG path data with arcs."""
    n = len(pts)
    d = []
    for i in range(n):
        p0, p1, p2 = pts[i - 1], pts[i], pts[(i + 1) % n]
        r = radii[i]
        v1 = (p0[0] - p1[0], p0[1] - p1[1])
        v2 = (p2[0] - p1[0], p2[1] - p1[1])
        l1, l2 = math.hypot(*v1), math.hypot(*v2)
        u1 = (v1[0] / l1, v1[1] / l1)
        u2 = (v2[0] / l2, v2[1] / l2)
        ang = math.acos(max(-1.0, min(1.0, u1[0] * u2[0] + u1[1] * u2[1])))
        t = r / math.tan(ang / 2) if r else 0
        a = (p1[0] + u1[0] * t, p1[1] + u1[1] * t)
        b = (p1[0] + u2[0] * t, p1[1] + u2[1] * t)
        sweep = 0 if v1[0] * v2[1] - v1[1] * v2[0] > 0 else 1
        d.append(("M" if i == 0 else "L") + f"{fmt(a[0])} {fmt(a[1])}")
        if r:
            d.append(f"A{fmt(r)} {fmt(r)} 0 0 {sweep} {fmt(b[0])} {fmt(b[1])}")
    return "".join(d) + "Z"


def fmt(v):
    s = f"{v:.2f}".rstrip("0").rstrip(".")
    return "0" if s == "-0" else s


def rect(x0, y0, x1, y1, tl, tr, br, bl):
    return rpoly([(x0, y0), (x1, y0), (x1, y1), (x0, y1)], [tl, tr, br, bl])


def symbol_paths(cut="master"):
    """Return the symbol as one path-data string (even-odd) in the 256 canvas."""
    if cut == "master":      # 16-unit gutter, 36-unit bowl ring
        stem = rect(24, 24, 84, 232, R, 8, 8, R)
        bowl = rect(100, 24, 232, 152, 8, R, 60, 8)
        hole = rect(136, 60, 196, 116, 6, 6, 24, 6)
    elif cut == "small":     # <= 32 px: wider gutter and counter so they stay open
        stem = rect(24, 24, 80, 232, R, 8, 8, R)
        bowl = rect(104, 24, 232, 156, 8, R, 60, 8)
        hole = rect(136, 56, 200, 124, 6, 6, 28, 6)
    elif cut == "reversed":  # light-on-dark: ~1.5 units thinner against irradiation
        stem = rect(25, 25, 82.5, 231, R - 1, 7, 7, R - 1)
        bowl = rect(101.5, 25, 231, 151, 7, R - 1, 59, 7)
        hole = rect(134.5, 58.5, 197.5, 117.5, 6.5, 6.5, 25.5, 6.5)
    else:
        raise ValueError(cut)
    return stem + bowl + hole


# ---------------------------------------------------------------- wordmark
def wordmark(cap_height):
    """'ProViewer' in Manrope Bold, outlined, with a square panel i-dot.

    Returns (path_data, width, cap_height) with the baseline at y = cap_height
    (cap top at y = 0)."""
    from fontTools.ttLib import TTFont
    from fontTools.varLib.instancer import instantiateVariableFont
    from fontTools.pens.svgPathPen import SVGPathPen
    from fontTools.pens.transformPen import TransformPen
    from fontTools.pens.recordingPen import DecomposingRecordingPen
    from fontTools.pens.boundsPen import BoundsPen

    font = instantiateVariableFont(TTFont(FONT), {"wght": 700})
    gs = font.getGlyphSet()
    cmap = font.getBestCmap()
    upm_cap = font["OS/2"].sCapHeight
    s = cap_height / upm_cap
    tracking = 6 / s * (cap_height / 100)  # +6 units per 100 of cap height, in font units
    # optical kerning (font units, negative = tighter)
    kern = {("P", "r"): -10, ("r", "o"): 0, ("o", "V"): -30, ("V", "i"): -10,
            ("i", "e"): 0, ("e", "w"): -14, ("w", "e"): -14, ("e", "r"): 0}

    # i-dot geometry from the font's own i, replaced by a rounded square
    rec = DecomposingRecordingPen(gs)
    gs["i"].draw(rec)
    bp = BoundsPen(gs)
    gs["dotlessi"].draw(bp)
    stem_top = bp.bounds[3]
    stem_w = bp.bounds[2] - bp.bounds[0]
    bp_i = BoundsPen(gs)
    gs["i"].draw(bp_i)
    dot_top = bp_i.bounds[3]

    out = []
    x = 0.0
    text = "ProViewer"
    for idx, ch in enumerate(text):
        gname = "dotlessi" if ch == "i" else cmap[ord(ch)]
        pen = SVGPathPen(gs, ntos=lambda v: fmt(v))
        tp = TransformPen(pen, (s, 0, 0, -s, x * s, cap_height))
        gs[gname].draw(tp)
        out.append(pen.getCommands())
        if ch == "i":
            lsb = font["hmtx"][gname][1]
            side = stem_w * 1.04
            x0 = x + lsb + (stem_w - side) / 2
            y_top = dot_top
            y_bot = y_top - side
            # font units -> canvas
            X0, X1 = x0 * s, (x0 + side) * s
            Y0, Y1 = cap_height - y_top * s, cap_height - y_bot * s
            r = side * s * 0.16
            out.append(rect(X0, Y0, X1, Y1, r, r, r, r))
        adv = font["hmtx"][gname][0]
        x += adv + tracking
        if idx + 1 < len(text):
            x += kern.get((ch, text[idx + 1]), 0)
    width = (x - tracking) * s
    return "".join(out), width, cap_height


# ---------------------------------------------------------------- svg writers
def svg_doc(w, h, body, title="ProViewer logo"):
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {fmt(w)} {fmt(h)}">\n'
            f"  <title>{title}</title>\n{body}</svg>\n")


def p(d, fill, transform=None, rule="evenodd"):
    """rule: 'evenodd' for the symbol (real holes); 'nonzero' for font outlines,
    whose variable-font contours overlap."""
    t = f' transform="{transform}"' if transform else ""
    return f'  <path fill="{fill}" fill-rule="{rule}"{t} d="{d}"/>\n'


def write(name, content):
    path = os.path.join(OUT, name)
    with open(path, "w", encoding="utf-8", newline="\n") as fh:
        fh.write(content)
    print("wrote", os.path.relpath(path, HERE))


def build():
    os.makedirs(OUT, exist_ok=True)
    sym = symbol_paths("master")
    small = symbol_paths("small")
    rev = symbol_paths("reversed")

    # symbol masters
    write("proviewer-symbol.svg", svg_doc(256, 256, p(sym, "#000000")))
    write("proviewer-symbol-color.svg", svg_doc(256, 256, p(sym, VERMILION)))
    write("proviewer-symbol-small.svg", svg_doc(256, 256, p(small, "#000000")))
    write("proviewer-symbol-reversed.svg", svg_doc(256, 256, p(rev, PAPER)))
    write("proviewer-symbol-on-dark.svg",
          svg_doc(256, 256, f'  <rect width="256" height="256" fill="{INK}"/>\n' + p(rev, PAPER)))

    # app-icon tile (Play Store 512 master; full-bleed square, the store applies its own mask)
    # Full-bleed tile: mark at 60 % of the tile, nudged right/down by OPTICAL
    # because the P's mass sits up-left (the empty bottom-right panel).
    k = 0.60 * 256 / 208
    off = 128 - 128 * k
    ox = off + OPTICAL[0] * k
    oy = off + OPTICAL[1] * k
    tile = f'  <rect width="256" height="256" fill="{VERMILION}"/>\n'
    write("proviewer-app-icon.svg",
          svg_doc(256, 256, tile + p(sym, PAPER, f"translate({fmt(ox)} {fmt(oy)}) scale({k:.6f})")))

    # wordmark + lockups: cap height 104 (= half the mark), centred on the mark.
    wm, wm_w, cap = wordmark(104)
    write("proviewer-wordmark.svg", svg_doc(wm_w, cap, p(wm, "#000000", rule="nonzero")))

    def horizontal(sym_d, sym_fill, word_fill, bg=None):
        gap = 52  # ~ counter width + gutter
        x_word = 232 + gap
        y_word = 128 - cap / 2
        w = x_word + wm_w + 24
        body = f'  <rect width="{fmt(w)}" height="256" fill="{bg}"/>\n' if bg else ""
        body += p(sym_d, sym_fill)
        body += p(wm, word_fill, f"translate({fmt(x_word)} {fmt(y_word)})", rule="nonzero")
        return svg_doc(w, 256, body)

    write("proviewer-horizontal.svg", horizontal(sym, "#000000", "#000000"))
    write("proviewer-horizontal-color.svg", horizontal(sym, VERMILION, INK))
    write("proviewer-horizontal-reversed.svg", horizontal(rev, PAPER, PAPER))
    write("proviewer-horizontal-on-dark.svg", horizontal(rev, VERMILION, PAPER, INK))

    def stacked(sym_d, sym_fill, word_fill, bg=None):
        wm2, w2, cap2 = wordmark(72)
        w = max(256, w2 + 48)
        sx = (w - 256) / 2
        y_word = 232 + 44
        h = y_word + cap2 + 24
        body = f'  <rect width="{fmt(w)}" height="{fmt(h)}" fill="{bg}"/>\n' if bg else ""
        body += p(sym_d, sym_fill, f"translate({fmt(sx)} 0)")
        body += p(wm2, word_fill, f"translate({fmt((w - w2) / 2)} {fmt(y_word)})", rule="nonzero")
        return svg_doc(w, h, body)

    write("proviewer-stacked.svg", stacked(sym, "#000000", "#000000"))
    write("proviewer-stacked-color.svg", stacked(sym, VERMILION, INK))
    write("proviewer-stacked-on-dark.svg", stacked(rev, VERMILION, PAPER, INK))

    android(sym)


# ---------------------------------------------------------------- android
def android(sym):
    """Adaptive + themed (monochrome) launcher icon. minSdk 29, so no legacy PNGs."""
    size_dp = 48.0                 # mark footprint inside the 108 dp canvas (66 dp safe circle)
    scale = size_dp / 208
    tx = (108 - size_dp) / 2 + (OPTICAL[0] - 24) * scale
    ty = (108 - size_dp) / 2 + (OPTICAL[1] - 24) * scale
    header = '<?xml version="1.0" encoding="utf-8"?>\n'

    def vector(fill):
        return (header +
                '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
                '    android:width="108dp"\n    android:height="108dp"\n'
                '    android:viewportWidth="108"\n    android:viewportHeight="108">\n'
                f'    <group\n        android:scaleX="{scale:.6f}"\n        android:scaleY="{scale:.6f}"\n'
                f'        android:translateX="{tx:.4f}"\n        android:translateY="{ty:.4f}">\n'
                '        <path\n'
                f'            android:fillColor="{fill}"\n'
                '            android:fillType="evenOdd"\n'
                f'            android:pathData="{sym}" />\n'
                '    </group>\n</vector>\n')

    files = {
        "drawable/ic_launcher_foreground.xml": vector("#FFFFFF"),
        "drawable/ic_launcher_monochrome.xml": vector("#FFFFFF"),
        "values/ic_launcher_colors.xml": (
            header + "<resources>\n"
            f'    <color name="ic_launcher_background">{VERMILION}</color>\n'
            "</resources>\n"),
    }
    adaptive = (header +
                '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
                '    <background android:drawable="@color/ic_launcher_background" />\n'
                '    <foreground android:drawable="@drawable/ic_launcher_foreground" />\n'
                '    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />\n'
                "</adaptive-icon>\n")
    files["mipmap-anydpi-v26/ic_launcher.xml"] = adaptive
    files["mipmap-anydpi-v26/ic_launcher_round.xml"] = adaptive
    for rel, content in files.items():
        path = os.path.join(RES, rel)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="utf-8", newline="\n") as fh:
            fh.write(content)
        print("wrote", os.path.relpath(path, HERE))


if __name__ == "__main__":
    build()
