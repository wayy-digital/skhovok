"""Draws the app's icons.  python3 tools/icons.py            writes them into the app
                         python3 tools/icons.py FOLDER     also puts them there as pictures (icon-NAME.png, 1024 px)   (needs shapely, rsvg-convert)
Every icon is the same wallet out of three flat sheets that fill the whole square: the lining, the inner pocket and the front with its clasp. Only the colours change."""
import pathlib, subprocess, sys
from shapely.geometry import Point, Polygon, box
RES = pathlib.Path(__file__).parent.parent / 'app/src/main/res'
SIDE, R = 512, 92; POCKET, FRONT = (118, 74), (232, 188); CLASP = (300, 282, 406); DOT = (366, 344, 25); FAR = 160          # the sheets go on beyond the square, for launchers that move them
#          lining     pocket     front      clasp      its button
ICONS = {
    'lime': ('#F0FFB8', '#B6F13C', '#14170E', '#B6F13C', '#14170E'), 'moss': ('#26400E', '#6C9C28', '#D9F27E', '#26400E', '#D9F27E'), 'milk': ('#FFFFFF', '#DAD4C6', '#38352D', '#F4F0E6', '#38352D'),
    'rose': ('#FFE4E2', '#FF97A3', '#5A1427', '#FF97A3', '#5A1427'), 'night': ('#77777D', '#3C3C41', '#101012', '#F2F2F2', '#101012'), 'glass': ('#F1FAFF', '#B5DBEB', '#27485A', '#B5DBEB', '#27485A'),
    'plum': ('#E7DEFF', '#9B7DFF', '#1C1036', '#9B7DFF', '#1C1036'), 'dawn': ('#FFD98A', '#FF7F6B', '#3B1238', '#FFD98A', '#3B1238'), 'plan': ('#2F74FF', '#1C5BEA', '#0C3DB8', '#0C3DB8', '#0C3DB8'),
}
def bezier(p, a, b, q, n=40): return [tuple((1 - t) ** 3 * p[i] + 3 * (1 - t) ** 2 * t * a[i] + 3 * (1 - t) * t * t * b[i] + t ** 3 * q[i] for i in (0, 1)) for t in (k / n for k in range(n + 1))]
def corners(l, r): m, k = (r - l) / (SIDE - 2 * R), .55; return ((0, l + R), (0, l + R * (1 - k)), (R * (1 - k), l - m * R * k), (R, l)), ((SIDE - R, r), (SIDE - R * (1 - k), r + m * R * k), (SIDE, r + R * (1 - k)), (SIDE, r + R))
class Pen:
    """Path data of a 512 square laid at (x, y) with the side s."""
    def __init__(s, x, y, side): s.x, s.y, s.k = x, y, side / SIDE
    def p(s, a): return f'{s.x + a[0] * s.k:.2f},{s.y + a[1] * s.k:.2f}'
    def sheet(s, y):
        a, b = corners(*y); return f'M{s.p((-FAR, SIDE + FAR))}L{s.p((-FAR, a[0][1]))}L{s.p(a[0])}C{s.p(a[1])} {s.p(a[2])} {s.p(a[3])}L{s.p(b[0])}C{s.p(b[1])} {s.p(b[2])} {s.p(b[3])}L{s.p((SIDE + FAR, b[3][1]))}L{s.p((SIDE + FAR, SIDE + FAR))}Z'
    def clasp(s): x, t, b = CLASP; r = (b - t) / 2; return f'M{s.p((SIDE + FAR, t))}L{s.p((x + r, t))}A{r * s.k:.2f},{r * s.k:.2f} 0 0 0 {s.p((x + r, b))}L{s.p((SIDE + FAR, b))}Z'
    def dot(s): x, y, r = DOT; q = r * s.k; return f'M{s.p((x - r, y))}a{q:.2f},{q:.2f} 0 1 0 {2 * q:.2f},0a{q:.2f},{q:.2f} 0 1 0 {-2 * q:.2f},0Z'
    def box(s, r): a = r * s.k; return f'M{s.p((r, 0))}L{s.p((SIDE - r, 0))}A{a:.2f},{a:.2f} 0 0 1 {s.p((SIDE, r))}L{s.p((SIDE, SIDE - r))}A{a:.2f},{a:.2f} 0 0 1 {s.p((SIDE - r, SIDE))}L{s.p((r, SIDE))}A{a:.2f},{a:.2f} 0 0 1 {s.p((0, SIDE - r))}L{s.p((0, r))}A{a:.2f},{a:.2f} 0 0 1 {s.p((r, 0))}Z'
def mark(x, y, side, round_=150, gap=26):
    """The wallet in one colour: the sheets are told apart by the gaps between them."""
    def area(v): a, b = corners(*v); return Polygon([(-FAR, SIDE + FAR), (-FAR, a[0][1])] + bezier(*a) + bezier(*b) + [(SIDE + FAR, b[3][1]), (SIDE + FAR, SIDE + FAR)])
    c = box(round_, round_, SIDE - round_, SIDE - round_).buffer(round_, 48); f, m = area(FRONT), area(POCKET); l, t, b = CLASP; r = (b - t) / 2; k = Point(l + r, (t + b) / 2).buffer(r, 48).union(box(l + r, t, SIDE + FAR, b)); s = side / SIDE; o = ''
    whole = c.difference(m.buffer(gap)).union(c.intersection(m).difference(f.buffer(gap))).union(c.intersection(f).difference(k)).union(Point(*DOT[:2]).buffer(DOT[2] * 1.12, 48))
    for g in sorted(whole.geoms, key=lambda g: g.centroid.y):
        if g.area < 400: continue
        g = g.simplify(.35)
        for ring in [g.exterior, *g.interiors]: o += 'M' + 'L'.join(f'{x + a * s:.2f},{y + b * s:.2f}' for a, b in ring.coords[:-1]) + 'Z'
    return o
def vector(body, view, size): return f'<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="{size}dp" android:height="{size}dp" android:viewportWidth="{view}" android:viewportHeight="{view}">\n{body}</vector>\n'
def path(d, c): return f'  <path android:fillColor="{c}" android:pathData="{d}"/>\n'
def line(d, w=.7): return f'  <path android:strokeColor="#FFFFFFFF" android:strokeWidth="{w}" android:pathData="{d}"/>\n'
GRID = ''.join(f'M{v},0V108M0,{v}H108' for v in range(6, 108, 8))
def parts(n):
    a, b, f, k, d = ICONS[n]; p = Pen(18, 18, 72); back = [(p.sheet(POCKET), b)]; front = [(p.sheet(FRONT), f), (p.clasp(), k), (p.dot(), d)]; return a, back, front
def app():
    d, m, old = RES / 'drawable', RES / 'mipmap-anydpi-v26', RES / 'drawable-nodpi'
    for f in [*m.glob('ic_*.xml'), *old.glob('ic_*_?g.webp'), d / 'acorn.xml']: f.unlink(missing_ok=True)
    for n in ICONS:
        a, back, front = parts(n); plan = n == 'plan'; own = lambda l: ''.join(path(*x) + (line(x[0]) if plan else '') for x in l)
        (d / f'ic_{n}_bg.xml').write_text(vector(path('M0,0H108V108H0Z', a) + (f'  <path android:strokeColor="#38FFFFFF" android:strokeWidth=".35" android:pathData="{GRID}"/>\n' if plan else '') + own(back), 108, 108)); (d / f'ic_{n}_fg.xml').write_text(vector(own(front), 108, 108))
        (m / f'ic_{n}.xml').write_text(f'<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n  <background android:drawable="@drawable/ic_{n}_bg"/>\n  <foreground android:drawable="@drawable/ic_{n}_fg"/>\n  <monochrome android:drawable="@drawable/ic_mono"/>\n</adaptive-icon>\n')
    (d / 'ic_mono.xml').write_text(vector(path(mark(32, 32, 44), '#FF000000'), 108, 108)); (d / 'mark.xml').write_text(vector(path(mark(4, 4, 40), '#FF000000'), 48, 48)); (d / 'ic_notice.xml').write_text(vector(path(mark(2, 2, 20, gap=34), '#FFFFFFFF'), 24, 24))
    p = Pen(27, 27, 54); (RES / 'drawable-night' / 'ic_splash.xml').unlink(missing_ok=True)      # the colours have their own night
    (d / 'ic_splash.xml').write_text(vector(f'  <group>\n  <clip-path android:pathData="{p.box(150)}"/>\n' + ''.join(path(x, f'@color/splash_{c}') for x, c in (('M20,20H88V88H20Z', 'back'), (p.sheet(POCKET), 'mid'), (p.sheet(FRONT), 'front'), (p.clasp(), 'clasp'), (p.dot(), 'front'))) + '  </group>\n', 108, 108))
def svg(n):
    a, back, front = parts(n); plan = n == 'plan'; ln = ' stroke="#fff" stroke-width=".7"' if plan else ''; grid = f'<path d="{GRID}" stroke="#fff" stroke-opacity=".22" stroke-width=".35"/>' if plan else ''
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="18 18 72 72"><path d="M0,0H108V108H0Z" fill="{a}"/>{grid}' + ''.join(f'<path d="{d}" fill="{c}"{ln}/>' for d, c in back + front) + '</svg>'
if __name__ == '__main__':
    app()
    if len(sys.argv) > 1:
        o = pathlib.Path(sys.argv[1]); o.mkdir(parents=True, exist_ok=True)
        for n in ICONS: (o / f'icon-{n}.svg').write_text(svg(n)); subprocess.run(['rsvg-convert', '-w', '1024', '-h', '1024', str(o / f'icon-{n}.svg'), '-o', str(o / f'icon-{n}.png')], check=True)
        for n, v in (('mark', mark(0, 0, 512)), ('notice', mark(0, 0, 512, gap=34))): (o / f'{n}.svg').write_text(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512"><path d="{v}" fill="#111"/></svg>'); subprocess.run(['rsvg-convert', '-w', '512', str(o / f'{n}.svg'), '-o', str(o / f'{n}.png')], check=True)
