"""Where the largest coins live, kept inside the app so that the market page does not have to ask.  python3 tools/places.py
A line is a CoinGecko id and its contracts on the networks the app exchanges on. A line without contracts: none of them."""
import json, pathlib, time, urllib.request
NETS = {'base': 8453, 'arbitrum-one': 42161, 'binance-smart-chain': 56, 'optimistic-ethereum': 10, 'polygon-pos': 137, 'avalanche': 43114, 'ethereum': 1}
def get(u):
    for n in range(6):
        try: return json.load(urllib.request.urlopen(urllib.request.Request(u, headers={'User-Agent': 'Mozilla/5.0'}), timeout=60))
        except Exception as e: err = e; time.sleep(20 * (n + 1))
    raise err
CG = 'https://api.coingecko.com/api/v3/coins/'
top = [];
for p in range(1, 5): top += get(f'{CG}markets?vs_currency=usd&order=market_cap_desc&per_page=250&page={p}'); time.sleep(8)
where = {c['id']: c['platforms'] for c in get(CG + 'list?include_platform=true')}
ok = {n: {t['address'].lower() for t in get(f'https://li.quest/v1/tokens?chains={c}')['tokens'][str(c)] if t.get('verificationStatus') == 'verified'} for n, c in NETS.items()}
out = []; n = 0
for c in top:
    got = [f'{k}:{where[c["id"]][k].lower()}' for k in NETS if (where.get(c['id'], {}).get(k) or '').lower() in ok[k]]; n += bool(got); out.append(' '.join([c['id']] + got))
f = pathlib.Path(__file__).parent.parent / 'app/src/main/resources/places.txt'; f.parent.mkdir(exist_ok=True); f.write_text('\n'.join(out) + '\n'); print(len(out), 'coins,', n, 'with contracts,', f.stat().st_size, 'bytes')
