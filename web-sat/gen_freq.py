#!/usr/bin/env python3
"""SatNOGS transmitters -> 精简频率库（供 /sat/ 页面补充未被 FREQ_DB 收录的卫星）"""
import json
import sys
import time

sn_path, tle_csv, out_path = sys.argv[1], sys.argv[2], sys.argv[3]

names = {}
for p in tle_csv.split(','):
    try:
        with open(p, encoding='utf-8', errors='ignore') as f:
            lines = [ln.rstrip('\r\n') for ln in f]
    except OSError:
        continue
    for i in range(0, len(lines) - 2):
        if lines[i].startswith('1 ') and lines[i + 1].startswith('2 '):
            norad = lines[i][2:7].strip().lstrip('0')
            if i > 0 and lines[i - 1] and not lines[i - 1].startswith('1 '):
                names[norad] = lines[i - 1].strip()

with open(sn_path, encoding='utf-8') as f:
    raw = json.load(f)


def mhz(hz):
    if not hz:
        return None
    s = '%.4f' % (hz / 1e6)
    return s.rstrip('0').rstrip('.')


by = {}
for t in raw:
    if not t.get('alive') or t.get('unconfirmed'):
        continue
    norad = t.get('norad_cat_id')
    if not norad:
        continue
    down, up = t.get('downlink_low'), t.get('uplink_low')
    if not down and not up:
        continue
    k = str(norad)
    ent = by.setdefault(k, {
        'name': names.get(k, ''), 'rows': [], 'modes': [],
        'downHz': None, 'upHz': None
    })
    mode = (t.get('mode') or '').upper().strip() or 'TX'
    desc = (t.get('description') or '').strip()[:26]
    label = mode if (not desc or desc.upper() == mode) else (mode + ' · ' + desc)
    tone = t.get('ctcss_tone')
    try:
        tone_s = ('%.1f Hz' % (float(tone) / 10.0)) if tone else '—'
    except (TypeError, ValueError):
        tone_s = '—'
    if len(ent['rows']) < 4:
        ent['rows'].append({
            'label': label,
            'down': mhz(down) or '—',
            'up': mhz(up) or '—',
            'tone': tone_s
        })
    if mode not in ent['modes']:
        ent['modes'].append(mode)
    if down and not ent['downHz']:
        ent['downHz'] = down
    if up and not ent['upHz']:
        ent['upHz'] = up

items = {}
for k, v in by.items():
    if not v['rows']:
        continue
    items[k] = {
        'name': v['name'],
        'mode': ' / '.join(v['modes'][:3]),
        'modes': v['modes'][:4],
        'rows': v['rows'],
        'downHz': v['downHz'],
        'upHz': v['upHz']
    }

out = {
    'updatedAt': time.strftime('%Y-%m-%dT%H:%M:%S%z'),
    'source': 'SatNOGS',
    'count': len(items),
    'items': items
}
with open(out_path, 'w', encoding='utf-8') as f:
    json.dump(out, f, ensure_ascii=False, separators=(',', ':'))
print(len(items))
