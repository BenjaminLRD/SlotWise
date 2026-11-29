"""Tiny diagram toolkit: one drawing description -> an editable SVG and a high-resolution PNG.

Coordinates are logical pixels. The PNG is rendered at 3x and down-sampled to 2x for smooth edges.
"""
import math
import html
from PIL import Image, ImageDraw, ImageFont

FONTS = {
    ("sans", False): r"C:\Windows\Fonts\arial.ttf",
    ("sans", True): r"C:\Windows\Fonts\arialbd.ttf",
    ("mono", False): r"C:\Windows\Fonts\consola.ttf",
    ("mono", True): r"C:\Windows\Fonts\consolab.ttf",
}
_cache = {}


def font(size, bold=False, kind="sans", scale=1):
    key = (size, bold, kind, scale)
    if key not in _cache:
        _cache[key] = ImageFont.truetype(FONTS[(kind, bold)], int(round(size * scale)))
    return _cache[key]


def text_width(s, size, bold=False, kind="sans"):
    return font(size, bold, kind, 4).getlength(s) / 4.0


def wrap(s, width, size, bold=False, kind="sans"):
    lines = []
    for para in s.split("\n"):
        words = para.split(" ")
        cur = ""
        for w in words:
            t = (cur + " " + w).strip()
            if text_width(t, size, bold, kind) <= width or not cur:
                cur = t
            else:
                lines.append(cur)
                cur = w
        lines.append(cur)
    return lines


class D:
    def __init__(self, w, h, bg="#FFFFFF"):
        self.w, self.h, self.bg = w, h, bg
        self.ops = []

    # ---- primitives -------------------------------------------------------------------------
    def rect(self, x, y, w, h, fill="#FFFFFF", stroke="#2F5D9B", sw=2, r=8, dash=None):
        self.ops.append(("rect", x, y, w, h, fill, stroke, sw, r, dash))

    def text(self, x, y, s, size=16, bold=False, color="#1B2A41", anchor="start", kind="sans", italic=False):
        """y is the top of the text line."""
        self.ops.append(("text", x, y, s, size, bold, color, anchor, kind, italic))

    def lines(self, x, y, lines, size=16, bold=False, color="#1B2A41", anchor="start", kind="sans", lh=None):
        lh = lh or size * 1.3
        for i, s in enumerate(lines):
            self.text(x, y + i * lh, s, size, bold, color, anchor, kind)

    def box_text(self, x, y, w, h, s, size=16, bold=False, color="#1B2A41", kind="sans", valign="middle", pad=8, lh=None):
        ls = wrap(s, w - 2 * pad, size, bold, kind)
        lh = lh or size * 1.3
        total = len(ls) * lh
        y0 = y + (h - total) / 2 if valign == "middle" else y + pad
        for i, l in enumerate(ls):
            self.text(x + w / 2, y0 + i * lh, l, size, bold, color, "middle", kind)

    def line(self, pts, color="#44546A", sw=2, dash=None, end=None, start=None, size=12):
        """end/start: None | 'arrow' | 'open' | 'tri' (hollow triangle) | 'dia' | 'diaf' (filled diamond)"""
        self.ops.append(("line", list(pts), color, sw, dash, end, start, size))

    def ellipse(self, cx, cy, rx, ry, fill="#FFFFFF", stroke="#2F5D9B", sw=2):
        self.ops.append(("ellipse", cx, cy, rx, ry, fill, stroke, sw))

    def poly(self, pts, fill="#FFFFFF", stroke="#2F5D9B", sw=2):
        self.ops.append(("poly", list(pts), fill, stroke, sw))

    def diamond(self, cx, cy, w, h, fill="#FFF4D6", stroke="#B7791F", sw=2):
        self.poly([(cx, cy - h / 2), (cx + w / 2, cy), (cx, cy + h / 2), (cx - w / 2, cy)], fill, stroke, sw)

    # ---- arrow heads ------------------------------------------------------------------------
    @staticmethod
    def _head(p_from, p_to, kind, size):
        (x1, y1), (x2, y2) = p_from, p_to
        a = math.atan2(y2 - y1, x2 - x1)
        ux, uy = math.cos(a), math.sin(a)
        nx, ny = -uy, ux
        if kind in ("arrow", "open"):
            s = size
            pts = [(x2, y2), (x2 - ux * s + nx * s * 0.45, y2 - uy * s + ny * s * 0.45),
                   (x2 - ux * s - nx * s * 0.45, y2 - uy * s - ny * s * 0.45)]
            return pts, kind == "arrow", (x2 - ux * s * 0.9, y2 - uy * s * 0.9)
        if kind == "tri":
            s = size * 1.2
            pts = [(x2, y2), (x2 - ux * s + nx * s * 0.5, y2 - uy * s + ny * s * 0.5),
                   (x2 - ux * s - nx * s * 0.5, y2 - uy * s - ny * s * 0.5)]
            return pts, False, (x2 - ux * s, y2 - uy * s)
        if kind in ("dia", "diaf"):
            s = size * 1.1
            pts = [(x2, y2), (x2 - ux * s * 0.5 + nx * s * 0.4, y2 - uy * s * 0.5 + ny * s * 0.4),
                   (x2 - ux * s, y2 - uy * s), (x2 - ux * s * 0.5 - nx * s * 0.4, y2 - uy * s * 0.5 - ny * s * 0.4)]
            return pts, kind == "diaf", (x2 - ux * s, y2 - uy * s)
        return None, False, p_to

    # ---- output -----------------------------------------------------------------------------
    def save(self, base):
        self._svg(base + ".svg")
        self._png(base + ".png")

    def _expand_line(self, op):
        _, pts, color, sw, dash, end, start, size = op
        pts = list(pts)
        heads = []
        if end:
            hp, filled, new_end = self._head(pts[-2], pts[-1], end, size)
            if hp:
                heads.append((hp, filled))
                pts[-1] = new_end
        if start:
            hp, filled, new_start = self._head(pts[1], pts[0], start, size)
            if hp:
                heads.append((hp, filled))
                pts[0] = new_start
        return pts, heads

    def _svg(self, path):
        o = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{self.w}" height="{self.h}" viewBox="0 0 {self.w} {self.h}" '
             f'font-family="Arial, Helvetica, sans-serif">', f'<rect width="100%" height="100%" fill="{self.bg}"/>']
        for op in self.ops:
            k = op[0]
            if k == "rect":
                _, x, y, w, h, fill, stroke, sw, r, dash = op
                d = f' stroke-dasharray="{dash}"' if dash else ""
                o.append(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{r}" fill="{fill}" stroke="{stroke}" stroke-width="{sw}"{d}/>')
            elif k == "text":
                _, x, y, s, size, bold, color, anchor, kind, italic = op
                fam = "Consolas, 'Courier New', monospace" if kind == "mono" else "Arial, Helvetica, sans-serif"
                a = {"start": "start", "middle": "middle", "end": "end"}[anchor]
                wgt = ' font-weight="bold"' if bold else ""
                st = ' font-style="italic"' if italic else ""
                o.append(f'<text x="{x}" y="{y + size * 0.82:.1f}" font-size="{size}" fill="{color}" text-anchor="{a}" '
                         f'font-family="{fam}"{wgt}{st}>{html.escape(s)}</text>')
            elif k == "line":
                pts, heads = self._expand_line(op)
                _, _, color, sw, dash, _, _, _ = op
                d = f' stroke-dasharray="{dash}"' if dash else ""
                o.append('<polyline points="' + " ".join(f"{x:.1f},{y:.1f}" for x, y in pts) +
                         f'" fill="none" stroke="{color}" stroke-width="{sw}"{d} stroke-linejoin="round"/>')
                for hp, filled in heads:
                    fill = color if filled else "#FFFFFF"
                    o.append('<polygon points="' + " ".join(f"{x:.1f},{y:.1f}" for x, y in hp) +
                             f'" fill="{fill}" stroke="{color}" stroke-width="{sw}"/>')
            elif k == "ellipse":
                _, cx, cy, rx, ry, fill, stroke, sw = op
                o.append(f'<ellipse cx="{cx}" cy="{cy}" rx="{rx}" ry="{ry}" fill="{fill}" stroke="{stroke}" stroke-width="{sw}"/>')
            elif k == "poly":
                _, pts, fill, stroke, sw = op
                o.append('<polygon points="' + " ".join(f"{x:.1f},{y:.1f}" for x, y in pts) +
                         f'" fill="{fill}" stroke="{stroke}" stroke-width="{sw}"/>')
        o.append("</svg>")
        with open(path, "w", encoding="utf-8") as f:
            f.write("\n".join(o))

    def _png(self, path, ss=4, out=3):
        S = ss
        img = Image.new("RGB", (int(self.w * S), int(self.h * S)), self.bg)
        dr = ImageDraw.Draw(img)
        for op in self.ops:
            k = op[0]
            if k == "rect":
                _, x, y, w, h, fill, stroke, sw, r, dash = op
                dr.rounded_rectangle([x * S, y * S, (x + w) * S, (y + h) * S], radius=r * S, fill=fill)
                if dash:
                    self._dashed_rect(dr, x, y, w, h, stroke, sw, S)
                else:
                    dr.rounded_rectangle([x * S, y * S, (x + w) * S, (y + h) * S], radius=r * S, outline=stroke, width=int(sw * S))
            elif k == "text":
                _, x, y, s, size, bold, color, anchor, kind, italic = op
                f = font(size, bold, kind, S)
                w = f.getlength(s)
                xx = x * S - (w / 2 if anchor == "middle" else (w if anchor == "end" else 0))
                dr.text((xx, y * S), s, font=f, fill=color)
            elif k == "line":
                pts, heads = self._expand_line(op)
                _, _, color, sw, dash, _, _, _ = op
                sp = [(x * S, y * S) for x, y in pts]
                if dash:
                    self._dashed_poly(dr, sp, color, int(sw * S), dash, S)
                else:
                    dr.line(sp, fill=color, width=int(sw * S), joint="curve")
                for hp, filled in heads:
                    p = [(x * S, y * S) for x, y in hp]
                    dr.polygon(p, fill=color if filled else "#FFFFFF", outline=color, width=int(sw * S))
            elif k == "ellipse":
                _, cx, cy, rx, ry, fill, stroke, sw = op
                dr.ellipse([(cx - rx) * S, (cy - ry) * S, (cx + rx) * S, (cy + ry) * S], fill=fill, outline=stroke, width=int(sw * S))
            elif k == "poly":
                _, pts, fill, stroke, sw = op
                dr.polygon([(x * S, y * S) for x, y in pts], fill=fill, outline=stroke, width=int(sw * S))
        img = img.resize((int(self.w * out), int(self.h * out)), Image.LANCZOS)
        img.save(path, optimize=True)

    @staticmethod
    def _dashed_poly(dr, pts, color, width, dash, S):
        on, off = [float(v) * S for v in dash.replace(",", " ").split()][:2]
        for (x1, y1), (x2, y2) in zip(pts, pts[1:]):
            L = math.hypot(x2 - x1, y2 - y1)
            if L == 0:
                continue
            ux, uy = (x2 - x1) / L, (y2 - y1) / L
            pos = 0.0
            while pos < L:
                e = min(pos + on, L)
                dr.line([(x1 + ux * pos, y1 + uy * pos), (x1 + ux * e, y1 + uy * e)], fill=color, width=width)
                pos += on + off

    def _dashed_rect(self, dr, x, y, w, h, color, sw, S):
        pts = [(x * S, y * S), ((x + w) * S, y * S), ((x + w) * S, (y + h) * S), (x * S, (y + h) * S), (x * S, y * S)]
        self._dashed_poly(dr, pts, color, int(sw * S), "8 5", S)


# palette
BLUE_F, BLUE_S = "#E8F0FB", "#2F5D9B"
GREEN_F, GREEN_S = "#E6F4EA", "#2E7D4F"
AMBER_F, AMBER_S = "#FFF4D6", "#B7791F"
RED_F, RED_S = "#FDE8E8", "#B03A3A"
GRAY_F, GRAY_S = "#F1F3F5", "#6B7785"
PURPLE_F, PURPLE_S = "#F1E9FA", "#6B4BA1"
INK = "#1B2A41"
