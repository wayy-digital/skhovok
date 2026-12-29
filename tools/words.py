"""Puts the translations into the app.  python3 tools/words.py
tools/words/en.txt has every English text of the code, tools/words/<language>.txt its translations in the same order; every 50 lines start with "## number".
Spaces at the ends of a text are taken from the English one. Writes app/src/main/resources/words and the widgets' strings.xml."""
import pathlib, re, sys
ROOT = pathlib.Path(__file__).parent.parent; SRC, OUT, RES = ROOT / 'tools/words', ROOT / 'app/src/main/resources/words', ROOT / 'app/src/main/res'
en = (SRC / 'en.txt').read_text().split('\n')[:-1]; OUT.mkdir(parents=True, exist_ok=True); bad = 0
def slots(t): return sorted(re.findall(r'\{\d\}', t))
def read(f):
    global bad; out = []
    for l in f.read_text().split('\n'):
        if l.startswith('## '):
            if int(l[3:]) != len(out): print(f.name, 'line count is off before', l, 'have', len(out)); bad += 1; out = out[:int(l[3:])] + ['?'] * (int(l[3:]) - len(out))
        elif l.strip(): out.append(l.strip())
    return out
STRINGS = {'app_name': 'Skhovok', 'w_balance': 'Balance', 'w_balance_about': "The wallet total, the day's change and buttons to send, receive and scan", 'w_card': 'My card', 'w_card_about': 'A QR code for others to send you money', 'w_goal': 'Goal', 'w_goal_about': 'How much is saved for the nearest goal', 'w_prices': 'Prices', 'w_prices_about': 'Your own and starred coins'}
(OUT / 'en.txt').write_text('\n'.join(en) + '\n')
for f in sorted(SRC.glob('*.txt')):
    if f.stem == 'en': continue
    w = read(f)
    if len(w) != len(en): print(f.name, len(w), 'lines instead of', len(en)); bad += 1; continue
    for i, (e, t) in enumerate(zip(en, w)):
        if slots(e) != slots(t): print(f.name, i, 'slots differ:', e, '|', t); bad += 1
        if e.startswith('\\n\\n') != t.startswith('\\n\\n'): print(f.name, i, 'line breaks:', t); bad += 1
    w = [e[:len(e) - len(e.lstrip(' '))] + t + e[len(e.rstrip(' ')):] for e, t in zip(en, w)]; (OUT / f.name).write_text('\n'.join(w) + '\n'); by = dict(zip(en, w))
    d = RES / f'values-{"in" if f.stem == "id" else f.stem}'; d.mkdir(exist_ok=True); esc = lambda t: t.replace('&', '&amp;').replace("'", "\\'").replace('"', '\\"')
    (d / 'values.xml').write_text('<resources>' + ''.join(f'<string name="{k}">{esc(by[v])}</string>' for k, v in STRINGS.items()) + '</resources>\n')
# Every English text of the code has to be in en.txt, or other languages would show it in English.
def lit(s, i):
    i += 1; b = ''
    while s[i] != '"':
        if s[i] == '$' and re.match(r'[A-Za-z_{]', s[i + 1]): raise ValueError('$ inside a text')
        n = 2 if s[i] == '\\' else 1; b += s[i:i + n]; i += n
    return b, i + 1
known = set(en)
for f in sorted(f for d in ('main', 'site', 'play') for f in (ROOT / 'app/src' / d / 'java').rglob('*.kt')):
    s = f.read_text()
    for m in re.finditer(r'(?<!fun )\btr\(\s*(?=")', s):
        try: _, j = lit(s, m.end()); j += re.match(r'\s*,\s*', s[j:]).end(); t = lit(s, j)[0]
        except Exception as x: print(f.name, 'cannot read', s[m.start():m.start() + 90].split('\n')[0], x); bad += 1; continue
        t = t.replace('\\"', '"').replace('\\u00A0', '\u00a0').replace('\\$', '$')
        if t not in known: print(f.name, 'not in en.txt:', t); bad += 1
    for m in re.finditer(r'(?<!fun )\bplural\(.*?"(\w+)"\)', s):
        if '#' + m[1] not in known: print(f.name, 'no plural', m[1]); bad += 1
sys.exit(1 if bad else print('all good', len(en)))
