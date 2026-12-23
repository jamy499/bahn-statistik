#!/usr/bin/env python3
"""Holt neue Monate von Hugging Face, bereinigt sie und schreibt die Dateien fuer die App.

  python daten.py AUSGABE_ORDNER        fehlende Monate laut einstellungen.json ergaenzen
Testlauf ueber Umgebungsvariablen: TEST_MONAT=2026-11 TEST_REGION=Bremen TEST_BUSSE=true
"""
import collections as C, datetime as D, gzip, hashlib, itertools, json, os, pathlib, re, shutil, statistics as S, sys, tempfile, urllib.request
import duckdb

HF = 'https://huggingface.co/%sdatasets/piebro/deutsche-bahn-data/%s/main/monthly_processed_data'
HIER = pathlib.Path(__file__).resolve().parent
V = json.load(open(HIER / 'bahnhoefe.json', encoding='utf-8'))
LAND, BF = V['laender'], V['bahnhoefe']
NAME = {v[0]: v for v in BF.values()}
MON = 'Januar Februar März April Mai Juni Juli August September Oktober November Dezember'.split()
AL = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz'[:61]
FERN = "'ICE','IC','EC','ECE','EN','NJ','RJ','RJX','TGV','FLX','THA','EST','ES','D','WB','DNZ'"


def pruefen(cfg):
    if not re.fullmatch(r'20\d\d-(0[1-9]|1[0-2])', cfg['ab']): sys.exit('"ab" muss wie 2026-01 aussehen')
    if cfg['region'] != 'alle' and cfg['region'] not in LAND: sys.exit('Unbekannte Region: %s. Erlaubt: alle, %s' % (cfg['region'], ', '.join(LAND)))
    if not isinstance(cfg['busse'], bool): sys.exit('"busse" muss true oder false sein')
    if not all(re.fullmatch(r'\d{1,5}', str(n)) for n in cfg['ice']): sys.exit('"ice" darf nur Zugnummern enthalten')
    return cfg


def monat(datei, ziel, mid, cfg):
    jahr, mo = map(int, mid.split('-')); tage = (D.date(jahr + mo // 12, mo % 12 + 1, 1) - D.timedelta(1)).day
    c = duckdb.connect(); c.execute('SET preserve_insertion_order=false')
    src = str(datei).replace("'", "''")
    # Bahnhoefe zuordnen (Name, sonst EVA-Nummer)
    zu, fehlt = {}, []
    for s, ev, n in c.execute(f"select station_name,list(distinct eva),count(*) from '{src}' where station_name is not null group by 1").fetchall():
        x = NAME.get(s) or next((BF[e] for e in sorted(ev) if e in BF), None)
        if x: zu[s] = [min(ev), s] + x[1:]
        else: fehlt.append((s, n))
    if fehlt: print('  ohne Zuordnung:', sorted(fehlt, key=lambda f: -f[1])[:10])
    if cfg['region'] != 'alle': zu = {s: x for s, x in zu.items() if x[2] == LAND.index(cfg['region'])}
    c.execute('create table ok(s varchar)'); c.executemany('insert into ok values(?)', [[s] for s in zu])
    wo = ' where true' + ('' if cfg['region'] == 'alle' else ' and station_name in (select s from ok)') + ('' if cfg['busse'] else " and train_type is distinct from 'Bus'")
    # Bereinigung: doppelte Halte weg, Status vor Verspaetung pruefen
    c.execute(f"""create table d as with x as(select id,station_name s,train_type t,train_number tn,coalesce(line_number,'') l,delay_in_min m,time,final_destination_station f,
      coalesce(departure_planned_time,arrival_planned_time) p,arrival_planned_time ap,departure_planned_time dp,arrival_is_canceled a,departure_is_canceled b,train_line_ride_id r,replaced_train_number rn
      from '{src}'{wo} qualify row_number() over(partition by id order by time desc)=1)
      select *,case when p is null and not a and not b then 'u' when (a and b) or (a and dp is null) or (b and ap is null) then 'x' when a or b then 'p' when m is null then 'u' else 'o' end st,
      case when t='S' then 'S' when t in({FERN}) then 'F' when t='Bus' or t is null then 'B' else 'R' end g from x""")
    c.execute("create table e as select distinct s,rn,cast(time as date) dt from d where rn is not null and st<>'x'")
    c.execute("""create table f as select d.*,(d.st='x' and e.rn is not null) er,hour(coalesce(p,time)) hh,isodow(coalesce(p,time))-1 wd,day(time) dy,least(greatest(coalesce(m,0),0),60) mb
      from d left join e on d.st='x' and e.s=d.s and e.rn=d.tn and e.dt=cast(d.time as date)""")

    def cube(dims):
        k, n, o = ','.join(dims), len(dims), {}
        for r in c.execute(f"select {k},count(*) filter(st='x'),count(*) filter(st='p'),count(*) filter(st='u'),count(*) filter(er),coalesce(sum(m) filter(st='o'),0) from f group by {k}").fetchall():
            o[r[:n]] = [int(v) for v in r[n:]] + [0] * 61
        for r in c.execute(f"select {k},mb,count(*) from f where st='o' group by {k},mb").fetchall(): o[r[:n]][5 + r[n]] = r[n + 1]
        for v in o.values():
            while len(v) > 5 and v[-1] == 0: v.pop()
        return o

    dat = []
    def schreib(p, zeilen):
        z = ziel / p; z.parent.mkdir(parents=True, exist_ok=True)
        b = gzip.compress(('[\n' + ',\n'.join(q if isinstance(q, str) else json.dumps(q, ensure_ascii=False, separators=(',', ':')) for q in zeilen) + '\n]').encode(), 9, mtime=0)
        z.write_bytes(b); dat.append([p, len(b)])

    out = []; dd, wh = cube(['g', 'dy']), cube(['g', 'wd', 'hh'])
    for g in 'FRSB':
        out.append({'typ': 'de', 'g': g, 'd': [[k[1]] + v for k, v in sorted(dd.items()) if k[0] == g], 'wh': [[k[1], k[2]] + v for k, v in sorted(wh.items()) if k[0] == g]})
    A = C.defaultdict(lambda: C.defaultdict(lambda: {'h': [], 'w': []}))
    for f, dim in (('h', 'hh'), ('w', 'wd')):
        for k, v in sorted((kv for kv in cube(['s', 'g', dim]).items() if kv[0][0] in zu)): A[k[0]][k[1]][f].append([k[2]] + v)
    byl = C.defaultdict(list)
    for s in sorted(zu): byl[zu[s][2]].append({'id': zu[s][0], **A[s]})
    for l, v in byl.items(): schreib(f'land-{l}.jz', v)
    # Zuege je Bahnhof, ein Zeichen je Tag
    q = c.execute(f"""with z as(select *,strftime(p,'%H:%M') hm,case st when 'x' then (case when er then '+' else '-' end) when 'p' then '~' when 'u' then '?' else substr('{AL}',mb+1,1) end ch,
      row_number() over(partition by s,t,tn,dy order by time) rk from f where s is not null and t is not null)
      select s,any_value(g),t,coalesce(tn,''),mode(l),mode(hm),mode(f),list(dy order by dy),list(ch order by dy) from z group by s,t,tn,rk""").fetchall()
    Z = C.defaultdict(list)
    for s, g, t, tn, l, hm, f, dy, ch in q:
        a = ['.'] * tage
        for i, v in zip(dy, ch): a[i - 1] = v
        Z[s].append([g, t, tn, l or '', hm or '', f or '', ''.join(a)])
    sh, cur, n, wohin = [], [], 0, {}
    for s in sorted((s for s in Z if s in zu), key=lambda s: (zu[s][2], s)):
        v = sorted(Z[s], key=lambda r: (r[4], r[1], r[2])); ds = sorted({r[5] for r in v}); di = {x: i for i, x in enumerate(ds)}
        t = json.dumps({'id': zu[s][0], 'ziel': ds, 'z': [r[:5] + [di[r[5]]] + r[6:] for r in v]}, ensure_ascii=False, separators=(',', ':'))
        if cur and n + len(t) > 1300000: sh.append(cur); cur, n = [], 0
        cur.append(t); n += len(t); wohin[s] = len(sh)
    if cur: sh.append(cur)
    for i, x in enumerate(sh): schreib(f'z/{i}.jz', x)
    # ICE-Verlaeufe
    for nr in cfg['ice']:
        runs = C.defaultdict(list)
        for i, r, s, m, st, er, p in c.execute("select id,r,s,m,st,er,coalesce(dp,ap) p from f where t='ICE' and tn=? order by p", [str(nr)]).fetchall():
            runs[(D.datetime.strptime(i.split('-')[-2], '%y%m%d%H%M'), r)].append((s, m, st, er, p))
        if not runs: continue
        hm = S.mode(k[0].strftime('%H:%M') for k in runs); sh6 = D.timedelta(hours=6 if hm < '03:00' else 0)
        rs = sorted(((k[0], v) for k, v in runs.items() if (k[0] + sh6).strftime('%Y-%m') == mid), key=lambda r: r[0]); pos = C.defaultdict(list)
        for r0, v in rs:
            for s, m, st, er, p in v:
                if p and s: pos[s].append((p - r0).total_seconds())
        stops = sorted((s for s in pos if len(pos[s]) >= len(rs) * .4), key=lambda s: S.median(pos[s])); R, da = [], set()
        for r0, v in rs:
            tag = (r0 + sh6).day
            if tag in da or not stops: continue
            da.add(tag); R.append([tag, r0.strftime('%H:%M'), [[stops.index(s) if s in stops else s, st if st in 'xpu' else m, int(bool(er))] for s, m, st, er, p in v if s]])
        if R: out.append({'typ': 'zug', 'n': str(nr), 'ab': hm, 'stops': stops, 'runs': R})
    top = [r[0] for r in c.execute("select s from f where s is not null group by 1 order by count(*) filter(g in('F','R')) desc").fetchall() if r[0] in zu][:30]
    out += [{'typ': 'land', 'namen': LAND}, {'typ': 'top', 's': [{'id': zu[s][0], **{g: {'h': [[0] + [sum(t) for t in itertools.zip_longest(*[r[1:] for r in v['h']], fillvalue=0)]]} for g, v in A[s].items()}} for s in top]}]
    out += [{'typ': 'i', 'x': [zu[s][0], s, zu[s][2], zu[s][3], wohin.get(s)] + zu[s][4:]} for s in sorted(zu)]
    schreib('daten.jz', out)
    n = c.execute('select count(*) from f').fetchall()[0][0]; c.close()
    return {'tage': tage, 'wtag': D.date(jahr, mo, 1).weekday(), 'halte': n, 'dateien': dat}


def main():
    ziel = pathlib.Path(sys.argv[1]); ziel.mkdir(parents=True, exist_ok=True)
    cfg = pruefen(json.load(open(HIER.parent / 'einstellungen.json', encoding='utf-8')))
    stand = hashlib.sha256((pathlib.Path(__file__).read_text(encoding='utf-8') + (HIER / 'bahnhoefe.json').read_text(encoding='utf-8') + json.dumps([cfg['region'], cfg['busse'], cfg['ice']])).encode()).hexdigest()[:12]
    lokal = os.environ.get('LOKAL')  # nur zum Testen: Ordner mit data-YYYY-MM.parquet
    if lokal: da = sorted(p.name[5:12] for p in pathlib.Path(lokal).glob('data-*.parquet'))
    else: da = sorted(x['path'][-15:-8] for x in json.load(urllib.request.urlopen(HF % ('api/', 'tree'), timeout=60)) if re.search(r'data-\d{4}-\d\d\.parquet$', x['path']))
    idx = ziel / 'monate.json'; alt = {m['id']: m for m in json.load(open(idx, encoding='utf-8'))['monate']} if idx.exists() else {}
    auftrag = [(m, m, cfg) for m in da if m >= cfg['ab']]
    behalten = []
    if os.environ.get('TEST_MONAT'):  # Testlauf: echte Monate unveraendert lassen
        auftrag, behalten = [], [m for i, m in alt.items() if i != 'test']
        t = pruefen({**cfg, 'ab': os.environ['TEST_MONAT'], 'region': os.environ.get('TEST_REGION') or 'alle', 'busse': os.environ.get('TEST_BUSSE', 'true') == 'true'})
        if t['ab'] not in da: sys.exit('Diesen Monat gibt es nicht: ' + t['ab'])
        auftrag.append(('test', t['ab'], t))
    neu, liste = False, behalten
    for id_, m, k in auftrag:
        a = alt.get(id_)
        if id_ != 'test' and a and a.get('stand') == stand and (ziel / id_ / 'daten.jz').exists(): liste.append(a); continue
        print('Berechne', id_, m, flush=True); shutil.rmtree(ziel / id_, ignore_errors=True)
        with tempfile.TemporaryDirectory() as tmp:
            if lokal: p = pathlib.Path(lokal) / f'data-{m}.parquet'
            else:
                p = pathlib.Path(tmp) / 'm.parquet'
                with urllib.request.urlopen(HF % ('', 'resolve') + f'/data-{m}.parquet', timeout=300) as r, open(p, 'wb') as f: shutil.copyfileobj(r, f)
            r = monat(p, ziel / id_, m, k)
        name = MON[int(m[5:]) - 1] + ' ' + m[:4]
        liste.append({'id': id_, 'monat': m, 'name': name if id_ != 'test' else f"Test: {name}, {k['region'] if k['region'] != 'alle' else 'Deutschland'}", 'stand': stand, **r}); neu = True
        print('  fertig,', r['halte'], 'Halte,', round(sum(d[1] for d in r['dateien']) / 1e6, 1), 'MB', flush=True)
    for weg in set(alt) - {l['id'] for l in liste}: shutil.rmtree(ziel / weg, ignore_errors=True); neu = True
    if not liste: sys.exit('Keine Monate gefunden')
    liste.sort(key=lambda l: (l['id'] == 'test', l['id']))
    json.dump({'app': int(os.environ.get('APP_VERSION', '1')), 'monate': liste}, open(idx, 'w', encoding='utf-8'), ensure_ascii=False, separators=(',', ':'))
    if os.environ.get('GITHUB_OUTPUT'): open(os.environ['GITHUB_OUTPUT'], 'a').write(f'neu={"ja" if neu else "nein"}\n')
    print('Neu' if neu else 'Nichts Neues')


main()
