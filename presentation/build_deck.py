import os, sys
from pptx import Presentation
from pptx.util import Inches, Pt, Emu
from pptx.dml.color import RGBColor
from pptx.enum.shapes import MSO_SHAPE, MSO_CONNECTOR
from pptx.enum.text import PP_ALIGN, MSO_ANCHOR
from pptx.oxml.ns import qn
from lxml import etree
from PIL import Image

sys.path.insert(0, os.path.dirname(__file__))
from script_data import SLIDES

A = r"E:\apps\Java project\presentation\assets" + "\\"
OUT = r"E:\apps\Java project\presentation\SlotWise_Presentation.pptx"

INK, CARD, CARD2, LINE = "0A1622", "12283C", "183450", "2C4A66"
WHITE, MUTE = "F4F7FA", "A9BCCB"
AMBER, MINT, CORAL, SKY, SLATE = "F5A524", "3DDC97", "FF6B6B", "5BB6FF", "28496A"
FONT = "Calibri"
SYM = "Segoe UI Symbol"
EMO = "Segoe UI Emoji"

prs = Presentation()
prs.slide_width, prs.slide_height = Inches(13.333), Inches(7.5)
BLANK = prs.slide_layouts[6]


def rgb(h):
    return RGBColor.from_string(h)


def set_alpha(fill_fore_color_elm, pct):
    pass


def shape(slide, kind, x, y, w, h, fill=None, line=None, lw=1.0, radius=None, name=None, alpha=None, dash=False):
    s = slide.shapes.add_shape(kind, Inches(x), Inches(y), Inches(w), Inches(h))
    if radius is not None and kind == MSO_SHAPE.ROUNDED_RECTANGLE:
        s.adjustments[0] = min(0.5, radius / min(w, h))
    if fill:
        s.fill.solid(); s.fill.fore_color.rgb = rgb(fill)
        if alpha is not None:
            clr = s.fill._xPr.find(qn('a:solidFill')).find(qn('a:srgbClr'))
            a = etree.SubElement(clr, qn('a:alpha')); a.set('val', str(int(alpha * 1000)))
    else:
        s.fill.background()
    if line:
        s.line.color.rgb = rgb(line); s.line.width = Pt(lw)
        if dash:
            ln = s.line._get_or_add_ln()
            pd = etree.SubElement(ln, qn('a:prstDash')); pd.set('val', 'dash')
    else:
        s.line.fill.background()
    s.shadow.inherit = False
    if name:
        s.name = name
    return s


def rect(slide, x, y, w, h, fill=None, line=None, lw=1.0, radius=0.12, name=None, alpha=None, dash=False):
    return shape(slide, MSO_SHAPE.ROUNDED_RECTANGLE, x, y, w, h, fill, line, lw, radius, name, alpha, dash)


def oval(slide, x, y, d, fill=None, line=None, lw=1.0, name=None):
    return shape(slide, MSO_SHAPE.OVAL, x, y, d, d, fill, line, lw, None, name)


def text(slide, x, y, w, h, paras, size=18, color=WHITE, bold=False, align="l", anchor="t", font=FONT,
         italic=False, ls=None, name=None, space=0, charsp=None):
    tb = slide.shapes.add_textbox(Inches(x), Inches(y), Inches(w), Inches(h))
    tf = tb.text_frame
    tf.word_wrap = True
    tf.margin_left = tf.margin_right = tf.margin_top = tf.margin_bottom = 0
    tf.vertical_anchor = {"t": MSO_ANCHOR.TOP, "m": MSO_ANCHOR.MIDDLE, "b": MSO_ANCHOR.BOTTOM}[anchor]
    if isinstance(paras, str):
        paras = [paras]
    for i, para in enumerate(paras):
        p = tf.paragraphs[0] if i == 0 else tf.add_paragraph()
        p.alignment = {"l": PP_ALIGN.LEFT, "c": PP_ALIGN.CENTER, "r": PP_ALIGN.RIGHT}[align]
        if ls:
            p.line_spacing = ls
        if space and i:
            p.space_before = Pt(space)
        runs = [(para, {})] if isinstance(para, str) else para
        for t, o in runs:
            r = p.add_run(); r.text = t
            f = r.font
            f.name = o.get("font", font); f.size = Pt(o.get("size", size)); f.bold = o.get("bold", bold)
            f.italic = o.get("italic", italic); f.color.rgb = rgb(o.get("color", color))
            cs = o.get("charsp", charsp)
            if cs:
                r._r.get_or_add_rPr().set('spc', str(int(cs * 100)))
    if name:
        tb.name = name
    return tb


def arrow(slide, x1, y1, x2, y2, color=AMBER, w=2.5, name=None):
    c = slide.shapes.add_connector(MSO_CONNECTOR.STRAIGHT, Inches(x1), Inches(y1), Inches(x2), Inches(y2))
    c.line.color.rgb = rgb(color); c.line.width = Pt(w)
    ln = c.line._get_or_add_ln()
    te = etree.SubElement(ln, qn('a:tailEnd')); te.set('type', 'triangle'); te.set('w', 'med'); te.set('len', 'med')
    if name:
        c.name = name
    return c


def pic(slide, path, x, y, w, h=None, radius=0.035, border="46688A", descr="", name=None):
    if h is None:
        iw, ih = Image.open(path).size
        h = w * ih / iw
    p = slide.shapes.add_picture(path, Inches(x), Inches(y), Inches(w), Inches(h))
    p.auto_shape_type = MSO_SHAPE.ROUNDED_RECTANGLE
    av = p._element.spPr.find(qn('a:prstGeom')).find(qn('a:avLst'))
    if av is None:
        av = etree.SubElement(p._element.spPr.find(qn('a:prstGeom')), qn('a:avLst'))
    gd = etree.SubElement(av, qn('a:gd')); gd.set('name', 'adj'); gd.set('fmla', 'val %d' % int(radius * 100000 / min(1, 1)))
    if border:
        p.line.color.rgb = rgb(border); p.line.width = Pt(1.25)
    p._element.nvPicPr.cNvPr.set('descr', descr)
    if name:
        p.name = name
    return p, h


def glyph_circle(slide, x, y, d, ch, fill, color=INK, size=18, font=SYM, name=None):
    oval(slide, x, y, d, fill=fill, name=name)
    text(slide, x, y, d, d, ch, size=size, color=color, bold=True, align="c", anchor="m", font=font)


def new_slide(n, kicker=None, title=None, notes=None):
    s = prs.slides.add_slide(BLANK)
    bg = s.shapes.add_picture(A + "bg.png", 0, 0, prs.slide_width, prs.slide_height)
    bg.name = "Background"; bg._element.nvPicPr.cNvPr.set('descr', 'Dark background')
    if kicker:
        text(s, 0.7, 0.42, 11.9, 0.3, kicker, size=14, color=AMBER, bold=True, charsp=2, name="Kicker")
    if title:
        text(s, 0.7, 0.72, 11.9, 0.85, title, size=38, color=WHITE, bold=True, name="Title", anchor="m")
    if n > 1:
        text(s, 0.7, 7.08, 6, 0.25, "SlotWise  ·  UCS553 Mini Project", size=11, color=MUTE, name="Footer")
        text(s, 11.6, 7.08, 1.05, 0.25, f"{n} / 8", size=11, color=MUTE, align="r", name="Slide number")
    if notes:
        s.notes_slide.notes_text_frame.text = notes
    return s


def note_for(i):
    d = SLIDES[i - 1]
    return (f"PRESENTER: {d['who']}   |   TARGET: ~{d['secs']} s\n\n{d['say']}\n\nTRANSITION: {d['transition']}"
            + (f"\n\nEXTRA DETAIL (do not read out): {d['extra']}" if d.get('extra') else ""))


# =====================================================================================  SLIDE 1
s = new_slide(1, notes=note_for(1))
text(s, 0.7, 0.72, 7, 0.3, "UCS553  ·  ENTERPRISE WEB APPLICATION  ·  MINI PROJECT", size=14, color=AMBER, bold=True, charsp=2, name="Kicker")
text(s, 0.7, 1.15, 6.4, 1.6, "SlotWise", size=88, color=WHITE, bold=True, name="Title", anchor="m")
text(s, 0.7, 2.85, 6.2, 0.95, "Smart Resource Reservation & Queue Management Platform", size=24, color=WHITE, name="Subtitle")
text(s, 0.7, 3.95, 6.2, 0.45, "Smarter access to shared resources.", size=22, color=AMBER, bold=True, italic=True, name="Tagline")
team = [("Rohandeep Singh", "1024170087"), ("Gulnaz Singh", "1024170109"), ("Lalramdina Zadeng", "1024170084")]
for i, (n_, r_) in enumerate(team):
    x = 0.7 + i * 2.15
    text(s, x, 4.85, 2.1, 0.32, n_, size=17, color=WHITE, bold=True, name=f"Student {i+1}")
    text(s, x, 5.2, 2.1, 0.28, r_, size=14, color=MUTE, name=f"Roll {i+1}")
text(s, 0.7, 5.95, 6.3, 0.32, [[("Submitted to  ", {"color": MUTE}), ("Nardeep Singh", {"bold": True})]], size=17, name="Supervisor")
text(s, 0.7, 6.32, 6.3, 0.3, "Thapar Institute of Engineering & Technology, Patiala", size=14, color=MUTE, name="Institution")

# timetable visual
rect(s, 7.2, 0.85, 5.45, 5.85, fill=CARD, line=LINE, radius=0.22, name="Timetable card")
text(s, 7.5, 1.1, 3, 0.3, "TODAY · SHARED RESOURCES", size=13, color=MUTE, bold=True, charsp=1.5)
hours = ["09:00", "10:00", "11:00", "12:00", "13:00"]
gx0, gw = 9.05, 3.35
for k, h_ in enumerate(hours):
    gx = gx0 + k * gw / 4
    text(s, gx - 0.4, 1.55, 0.8, 0.25, h_, size=12, color=MUTE, align="c")
    ln = s.shapes.add_connector(MSO_CONNECTOR.STRAIGHT, Inches(gx), Inches(1.9), Inches(gx), Inches(6.35))
    ln.line.color.rgb = rgb(LINE); ln.line.width = Pt(0.75)
rows = [("Computer Lab", [(9, 11, "booked"), (11, 12, "mine"), (12, 13, "booked")]),
        ("Seminar Hall", [(9, 10.5, "booked"), (11, 13, "booked")]),
        ("Study Room", [(10, 12, "booked"), (12, 13, "free")]),
        ("Library Room", [(9, 9.75, "booked"), (10.25, 11.5, "booked"), (11.5, 13, "free")])]
for r_i, (label, bars) in enumerate(rows):
    ry = 2.15 + r_i * 1.05
    text(s, 7.5, ry + 0.08, 1.5, 0.4, label, size=14, color=WHITE, anchor="m")
    for (a, b, kind) in bars:
        bx = gx0 + (a - 9) * gw / 4; bw = (b - a) * gw / 4 - 0.06
        if kind == "booked":
            rect(s, bx, ry, bw, 0.58, fill=SLATE, radius=0.12)
        elif kind == "mine":
            rect(s, bx, ry, bw, 0.58, fill=AMBER, radius=0.12, name="Your slot")
            text(s, bx, ry, bw, 0.58, "✔ You", size=13, color=INK, bold=True, align="c", anchor="m", font=SYM)
        else:
            rect(s, bx, ry, bw, 0.58, line=MINT, lw=1.5, radius=0.12, dash=True)
            text(s, bx, ry, bw, 0.58, "free", size=13, color=MINT, align="c", anchor="m")
rect(s, 7.5, 6.28, 0.28, 0.2, fill=AMBER, radius=0.05)
text(s, 7.88, 6.23, 1.8, 0.3, "your booking", size=12, color=MUTE, anchor="m")
rect(s, 9.4, 6.28, 0.28, 0.2, fill=SLATE, radius=0.05)
text(s, 9.78, 6.23, 1.2, 0.3, "taken", size=12, color=MUTE, anchor="m")
rect(s, 10.7, 6.28, 0.28, 0.2, line=MINT, lw=1.25, radius=0.05, dash=True)
text(s, 11.08, 6.23, 1.2, 0.3, "free", size=12, color=MUTE, anchor="m")

# =====================================================================================  SLIDE 2
s = new_slide(2, "02  ·  THE PROBLEM", "From chaos to one shared calendar", note_for(2))
rect(s, 0.7, 1.85, 5.4, 4.95, fill=CARD, line=CORAL, lw=1.5, radius=0.2, name="Before panel")
text(s, 1.05, 2.08, 4.5, 0.3, "TODAY", size=15, color=CORAL, bold=True, charsp=2)
left = ["Scattered booking channels", "Double-booking clashes", "Lost cancellations & queues", "Availability nobody can see"]
right = ["One shared calendar", "Conflict-proof booking", "Fair FIFO waitlist", "Availability at a glance"]
for i, t_ in enumerate(left):
    y = 2.55 + i * 1.07
    rect(s, 1.0, y, 4.8, 0.88, fill=CARD2, radius=0.14, name=f"Problem {i+1}")
    glyph_circle(s, 1.2, y + 0.17, 0.54, "✕", CORAL, INK, 18)
    text(s, 1.95, y, 3.75, 0.88, t_, size=20, color=WHITE, bold=True, anchor="m")
rect(s, 7.25, 1.85, 5.4, 4.95, fill=CARD, line=MINT, lw=1.5, radius=0.2, name="After panel")
text(s, 7.6, 2.08, 4.5, 0.3, "WITH SLOTWISE", size=15, color=MINT, bold=True, charsp=2)
for i, t_ in enumerate(right):
    y = 2.55 + i * 1.07
    rect(s, 7.55, y, 4.8, 0.88, fill=CARD2, radius=0.14, name=f"Solution {i+1}")
    glyph_circle(s, 7.75, y + 0.17, 0.54, "✔", MINT, INK, 18)
    text(s, 8.5, y, 3.75, 0.88, t_, size=20, color=WHITE, bold=True, anchor="m")
glyph_circle(s, 6.38, 4.0, 0.62, "→", AMBER, INK, 26, name="Arrow")

# =====================================================================================  SLIDE 3
s = new_slide(3, "03  ·  HOW IT WORKS", "How SlotWise works", note_for(3))
steps1 = [("t_browse", "Browse resources"), ("t_avail", "Check availability"), ("t_reserve", "Reserve"), ("t_confirm", "Confirmation")]
steps2 = [("t_waitlist", "Join the waitlist"), ("t_cancel", "Someone cancels"), ("t_offer", "Automatic offer"), ("t_accept", "Accept → booked")]
W3 = 2.6
xs = [0.64 + i * (W3 + 0.55) for i in range(4)]
descr = {"t_browse": "Resource list", "t_avail": "Weekly availability calendar", "t_reserve": "Booking form", "t_confirm": "Reservation confirmed",
         "t_waitlist": "Waitlist entry", "t_cancel": "Cancelled reservation", "t_offer": "Waitlist offer", "t_accept": "Offer accepted"}


def flow_row(y_tag, tag, tcol, y_img, steps, start_no, accent):
    rect(s, 0.64, y_tag, 2.25 if tcol == MINT else 2.4, 0.34, fill=None, line=tcol, lw=1.25, radius=0.17)
    text(s, 0.64, y_tag, 2.25 if tcol == MINT else 2.4, 0.34, tag, size=13, color=tcol, bold=True, align="c", anchor="m", charsp=1)
    for i, (img, label) in enumerate(steps):
        p, h = pic(s, A + img + ".png", xs[i], y_img, W3, descr=descr[img], name=f"Screen {start_no+i}")
        text(s, xs[i], y_img + h + 0.08, W3, 0.4,
             [[(f"{start_no+i}  ", {"color": accent, "bold": True}), (label, {"bold": True})]], size=16, name=f"Step label {start_no+i}")
        if i < 3:
            arrow(s, xs[i] + W3 + 0.08, y_img + h / 2, xs[i + 1] - 0.08, y_img + h / 2, color=accent, w=2.75)


flow_row(1.62, "TIME IS FREE", MINT, 2.05, steps1, 1, AMBER)
flow_row(4.42, "IF THE TIME IS TAKEN", CORAL, 4.85, steps2, 5, AMBER)

# =====================================================================================  SLIDE 4
s = new_slide(4, "04  ·  ARCHITECTURE", "A modular monolith on Spring Boot", note_for(4))
rect(s, 0.6, 1.75, 7.2, 5.15, fill="F7FAFC", line=LINE, radius=0.12, name="Diagram card")
DX, DY, DW = 0.8, 1.88, 6.8
DH = DW * 1080 / 1500
pic(s, A + "architecture.png", DX, DY, DW, DH, radius=0.0, border=None, descr="SlotWise architecture diagram: browser, security filter chain, controllers, service modules, persistence, PostgreSQL", name="Architecture diagram")
marks = [(1, 905, 35), (2, 1420, 205), (3, 1425, 355), (4, 1170, 520), (5, 825, 850), (6, 1430, 985)]
for n_, lx, ly in marks:
    cx = DX + lx / 1500 * DW - 0.19; cy = DY + ly / 1080 * DH - 0.19
    glyph_circle(s, cx, cy, 0.38, str(n_), AMBER, INK, 16, font=FONT, name=f"Callout {n_}")
legend = [("Thymeleaf pages", "Server-rendered UI with Bootstrap"),
          ("Spring Security", "Sessions, CSRF, roles per organization"),
          ("Java 25 + Spring Boot 4.2", "Controllers call business services"),
          ("Modular monolith", "One application, nine modules, not microservices"),
          ("JPA / Hibernate", "Repositories and row locks"),
          ("PostgreSQL 17", "Integrity rules live in the database")]
for i, (t_, sub) in enumerate(legend):
    y = 1.8 + i * 0.86
    glyph_circle(s, 8.2, y + 0.06, 0.44, str(i + 1), AMBER, INK, 17, font=FONT)
    text(s, 8.8, y, 3.95, 0.4, t_, size=20, color=WHITE, bold=True)
    text(s, 8.8, y + 0.38, 3.95, 0.4, sub, size=14, color=MUTE)

# =====================================================================================  SLIDE 5
s = new_slide(5, "05  ·  THE ENGINEERING HIGHLIGHT", "One slot. One booking.", note_for(5))
users = [("Alice", "A", AMBER, 2.2), ("Bob", "B", SKY, 3.75)]
for nm, ini, col, y in users:
    rect(s, 0.7, y, 2.75, 1.0, fill=CARD, line=LINE, radius=0.16, name=f"User {nm}")
    glyph_circle(s, 0.9, y + 0.2, 0.6, ini, col, INK, 22, font=FONT)
    text(s, 1.65, y + 0.1, 1.75, 0.4, nm, size=20, bold=True)
    text(s, 1.65, y + 0.5, 1.75, 0.25, "Study Room A", size=13, color=MUTE)
    text(s, 1.65, y + 0.72, 1.75, 0.25, "14:00 – 15:00", size=13, color=MUTE)
stages = [("🔒", "1  Lock the resource", "Requests for one room are handled one at a time", LINE),
          ("⚙", "2  One transaction", "Check the rules, then save: all or nothing", LINE),
          ("🛡", "3  Database guard", "PostgreSQL exclusion constraint rejects overlapping times", AMBER)]
SX = [3.9, 6.25, 8.6]
for (ic, t_, sub, bc), x in zip(stages, SX):
    rect(s, x, 1.95, 1.95, 3.1, fill=CARD, line=bc, lw=2.25 if bc == AMBER else 1.25, radius=0.18, name=t_)
    glyph_circle(s, x + 0.67, 2.15, 0.62, ic, CARD2, WHITE, 22, font=EMO)
    text(s, x + 0.15, 2.95, 1.65, 0.7, t_, size=18, bold=True, align="c")
    text(s, x + 0.15, 3.7, 1.65, 1.2, sub, size=14, color=MUTE, align="c")
arrow(s, 3.5, 2.7, 3.85, 3.35, color=AMBER); arrow(s, 3.5, 4.25, 3.85, 3.75, color=AMBER)
arrow(s, 5.9, 3.5, 6.2, 3.5, color=AMBER); arrow(s, 8.25, 3.5, 8.55, 3.5, color=AMBER)
arrow(s, 10.6, 3.2, 11.0, 2.7, color=MINT); arrow(s, 10.6, 3.8, 11.0, 4.25, color=CORAL)
rect(s, 11.05, 2.2, 1.6, 1.0, fill=MINT, radius=0.16, name="Result Alice")
text(s, 11.05, 2.2, 1.6, 1.0, [[("✔ Alice", {"font": SYM, "size": 19, "bold": True})], [("Booked", {"size": 16})]], color=INK, align="c", anchor="m")
rect(s, 11.05, 3.75, 1.6, 1.0, fill=CORAL, radius=0.16, name="Result Bob")
text(s, 11.05, 3.75, 1.6, 1.0, [[("✖ Bob", {"font": SYM, "size": 19, "bold": True})], [("Slot taken", {"size": 16})]], color=INK, align="c", anchor="m")
# waitlist strip
rect(s, 0.7, 5.4, 11.95, 1.45, fill=CARD, line=LINE, radius=0.16, name="Waitlist strip")
text(s, 1.0, 5.62, 2.2, 0.3, "FIFO WAITLIST", size=15, color=AMBER, bold=True, charsp=1.5)
text(s, 1.0, 5.98, 2.0, 0.7, "first in line gets the offer", size=14, color=MUTE)
chips = [(3.2, 2.25, "Alice cancels", CORAL, WHITE), (5.95, 3.15, "Offer to #1 for 10 minutes", AMBER, INK), (9.45, 3.0, "Accepted → booked", MINT, INK)]
for x, w, t_, fc, tc in chips:
    rect(s, x, 5.82, w, 0.72, fill=fc, radius=0.36, name=t_)
    text(s, x, 5.82, w, 0.72, t_, size=16, color=tc, bold=True, align="c", anchor="m")
arrow(s, 5.5, 6.18, 5.9, 6.18, color=WHITE, w=2.5); arrow(s, 9.15, 6.18, 9.4, 6.18, color=WHITE, w=2.5)

# =====================================================================================  SLIDE 6
s = new_slide(6, "06  ·  LIVE IN THE APP", "See it in action", note_for(6))
p, h = pic(s, A + "calendar.png", 0.65, 1.85, 7.2, descr="Weekly availability calendar of Study Room A", name="Calendar screenshot")
text(s, 0.65, 1.85 + h + 0.1, 7.2, 0.35, [[("Availability calendar  ", {"bold": True}), ("free, booked and maintenance time", {"color": MUTE})]], size=17)
p, h2 = pic(s, A + "conflict.png", 8.55, 1.85, 4.0, descr="Booking conflict message: that time is no longer available", name="Conflict screenshot")
text(s, 8.55, 1.85 + h2 + 0.08, 4.0, 0.32, [[("Clash caught  ", {"bold": True, "color": CORAL}), ("a clear message", {"color": MUTE})]], size=16)
p, h3 = pic(s, A + "analytics.png", 8.55, 4.5, 4.0, descr="Administrator analytics dashboard", name="Analytics screenshot")
text(s, 8.55, 4.5 + h3 + 0.08, 4.0, 0.32, [[("Analytics  ", {"bold": True, "color": AMBER}), ("usage at a glance", {"color": MUTE})]], size=16)

# =====================================================================================  SLIDE 7
s = new_slide(7, "07  ·  DEMONSTRATION ORGANIZATION", "Demo campus: Thapar Institute", note_for(7))
p, h = pic(s, A + "map_white.png", 0.65, 1.8, 6.3, descr="Interactive Thapar campus map with 21 white markers: five places and 16 hostels", name="Campus map screenshot")
text(s, 0.65, 1.8 + h + 0.1, 6.3, 0.35, [[("21 markers, one white style  ", {"bold": True, "color": AMBER}), ("16 are hostels", {"color": MUTE})]], size=17)
p, h2 = pic(s, A + "hostel_popup.png", 8.0, 1.8, 4.7, descr="Hostel K popup listing its two illustrative guest rooms with the simulated-request notice", name="Hostel popup screenshot")
tiles7 = [("32 guest rooms: illustrative demo inventory", MUTE, AMBER), ("Request = simulation. No hostel office contacted.", MUTE, CORAL),
          ("API: simulated + displayStatus; status stays CONFIRMED", MUTE, SKY)]
for i, (t_, _, col) in enumerate(tiles7):
    y = 1.8 + h2 + 0.12 + i * 0.53
    rect(s, 8.0, y, 4.7, 0.46, fill=CARD, line=col, lw=1.25, radius=0.12, name=f"Fact {i+1}")
    text(s, 8.15, y, 4.5, 0.46, t_, size=13, bold=True, anchor="m")
rect(s, 0.65, 6.6, 12.05, 0.4, fill=None, line=AMBER, lw=1.25, radius=0.12, name="Disclaimer")
text(s, 0.9, 6.6, 11.6, 0.4, "Demonstration built from public pages. Not an official Thapar system; illustrative counts are marked.", size=15, color=WHITE, anchor="m")

# =====================================================================================  SLIDE 8
s = new_slide(8, "08  ·  RESULTS & IMPACT", "Results & impact", note_for(8))
pillars = [("🔒", "Reservation integrity"), ("⏳", "Waitlist automation"), ("🏛", "Organization-scoped access"), ("📊", "Usage analytics"), ("🧪", "Testing evidence")]
PW = 2.27
for i, (ic, t_) in enumerate(pillars):
    x = 0.7 + i * (PW + 0.15)
    hot = i == 4
    rect(s, x, 1.72, PW, 1.4, fill=CARD, line=AMBER if hot else LINE, lw=2 if hot else 1.0, radius=0.16, name=t_)
    glyph_circle(s, x + 0.2, 1.88, 0.54, ic, CARD2, WHITE, 18, font=EMO)
    text(s, x + 0.2, 2.5, PW - 0.35, 0.55, t_, size=16, bold=True, anchor="t")
text(s, 0.7, 3.3, 11.9, 0.3, "TESTING EVIDENCE  ·  SEPARATE CATEGORIES, NEVER ADDED TOGETHER", size=13, color=AMBER, bold=True, charsp=1.5)
tiles = [("310", "unit tests · 2 time zones", "0 failed · 0 skipped", MINT),
         ("549", "integration tests · 2 zones", "0 failed · 0 skipped", MINT),
         ("112/112", "browser JavaScript checks", "desktop and phone widths", SKY),
         ("Not run", "Docker · Testcontainers · CI", "not deployed to production", CORAL)]
TW = 2.85
for i, (num, lab, sub, col) in enumerate(tiles):
    x = 0.7 + i * (TW + 0.18)
    rect(s, x, 3.68, TW, 1.6, fill=CARD, line=LINE, radius=0.16, name=f"Test tile {i+1}")
    text(s, x + 0.2, 3.78, TW - 0.3, 0.62, num, size=34 if len(num) < 8 else 28, color=col, bold=True, anchor="m")
    text(s, x + 0.2, 4.42, TW - 0.3, 0.4, lab, size=15, bold=True)
    text(s, x + 0.2, 4.84, TW - 0.3, 0.3, sub, size=13, color=MUTE)
rect(s, 0.7, 5.55, 11.95, 1.35, fill=CARD2, line=AMBER, lw=1.5, radius=0.18, name="Closing band")
text(s, 1.05, 5.55, 8.4, 1.35, "SlotWise — Smarter access to shared resources.", size=25, bold=True, anchor="m")
text(s, 9.6, 5.55, 2.8, 1.35, [[("Thank you", {"size": 28, "bold": True, "color": AMBER})], [("Questions?", {"size": 20})]], align="r", anchor="m")

prs.core_properties.title = "SlotWise — Smart Resource Reservation & Queue Management Platform"
prs.core_properties.author = "Rohandeep Singh, Gulnaz Singh, Lalramdina Zadeng"
prs.core_properties.subject = "UCS553 Mini Project: 5-minute presentation"
prs.save(OUT)
print("saved", OUT, "slides:", len(prs.slides))
