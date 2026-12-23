// Laeuft als Worker auf dem Handy: liest einen Monat direkt von Hugging Face und berechnet alle Auswertungen lokal.
import { parquetMetadataAsync, parquetRead } from 'hyparquet'
import { decompress } from 'fzstd'

const FERN = new Set('ICE,IC,EC,ECE,EN,NJ,RJ,RJX,TGV,FLX,THA,EST,ES,D,WB,DNZ'.split(','))
const AL = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz'.slice(0, 61) + '-+~?', X = 61, XE = 62, PT = 63, UN = 64, G = 'FRSB'
const SPALTEN = ['station_name', 'train_number', 'line_number', 'final_destination_station', 'delay_in_min', 'time', 'arrival_is_canceled', 'departure_is_canceled', 'train_type', 'replaced_train_number', 'arrival_planned_time', 'departure_planned_time']
const compressors = { ZSTD: (i, n) => decompress(i, new Uint8Array(n)) }
const min = n => Number(n / 60000000000n)
const parsers = { timestampFromNanoseconds: min, timestampFromMicroseconds: n => Number(n / 60000000n), timestampFromMilliseconds: n => Number(n / 60000n) }
const W = 65 // 0-3: x p u er, 4-64: Minuten

export async function rechne({ hole, groesse, monat, orte, laender, ice, melde, schreib }) {
  const [J, Mo] = monat.split('-').map(Number), tage = new Date(Date.UTC(J, Mo, 0)).getUTCDate(), t0 = Date.UTC(J, Mo - 1, 1) / 60000, wtag = (new Date(Date.UTC(J, Mo - 1, 1)).getUTCDay() + 6) % 7
  const metadata = await parquetMetadataAsync({ byteLength: groesse, slice: (a, b) => hole(a, b ?? groesse) }, { parsers })
  // Bereiche je Zeilengruppe: nahe Spalten zusammen holen
  const plan = metadata.row_groups.map(rg => {
    const r = rg.columns.map(c => c.meta_data).filter(m => SPALTEN.includes(m.path_in_schema[0])).map(m => { const s = Number(m.dictionary_page_offset ?? m.data_page_offset), s2 = Math.min(s, Number(m.data_page_offset)); return [s2, s2 + Number(m.total_compressed_size)] }).sort((a, b) => a[0] - b[0]), o = []
    for (const [a, b] of r) { const l = o.at(-1); if (l && a - l[1] < 20000) l[1] = Math.max(l[1], b); else o.push([a, b]) }
    return o
  })
  const gesamt = plan.flat().reduce((s, [a, b]) => s + b - a, 0); let geladen = 0
  const lade = i => Promise.all(plan[i].map(async ([a, b]) => { const buf = await hole(a, b); geladen += b - a; return [a, b, buf] }))

  // Bahnhoefe und Texte
  const S = new Map(), sn = []; const fehlt = new Map()
  const st = s => { let i = S.get(s); if (i === undefined) { i = orte[s] ? sn.push(s) - 1 : -1; S.set(s, i) } return i }
  const T = new Map(), tx = []; const text = s => { s ??= ''; let i = T.get(s); if (i === undefined) { i = tx.push(s) - 1; T.set(s, i) } return i }
  // wachsende Tabellen
  const wachse = (a, n) => { if (n <= a.length) return a; const b = new a.constructor(Math.ceil(a.length * 1.6 / 1000 + 1) * 1000 + n); b.set(a); return b }
  let ZN = 0, zTage = new Uint8Array(31 * 200000).fill(255), zG = new Uint8Array(200000), zT = new Int32Array(200000), zN = new Int32Array(200000), zL = new Int32Array(200000), zLc = new Int16Array(200000), zH = new Int16Array(200000), zHc = new Int16Array(200000), zD = new Int32Array(200000), zDc = new Int16Array(200000)
  const zug = [] // je Bahnhof Map(Schluessel -> Nummer)
  const neuZ = (g, t, n, l, h, d) => {
    if (ZN >= zG.length) { const n2 = ZN + 1; const alt = zTage.length; zG = wachse(zG, n2); const k = zG.length;[zT, zN, zL, zLc, zH, zHc, zD, zDc] = [zT, zN, zL, zLc, zH, zHc, zD, zDc].map(a => { const b = new a.constructor(k); b.set(a); return b }); const b = new Uint8Array(31 * k).fill(255); b.set(zTage); zTage = b }
    zG[ZN] = g; zT[ZN] = t; zN[ZN] = n; zL[ZN] = l; zH[ZN] = h; zD[ZN] = d; return ZN++
  }
  let CN = 0, cW = new Uint16Array(W * 20000), cS = new Int32Array(20000); const cell = []
  const zelle = (s, k) => { const m = cell[s] ??= new Map(); let c = m.get(k); if (c === undefined) { c = CN++; cS = wachse(cS, CN); cW = wachse(cW, CN * W); m.set(k, c) } return c }
  const dW = new Int32Array(4 * 32 * W), dS = new Float64Array(4 * 32), hW = new Int32Array(4 * 7 * 24 * W), hS = new Float64Array(4 * 7 * 24)
  const ausf = [], ersatz = new Set(), iceZ = new Map(ice.map(n => [String(n), []])); let halte = 0, ohne = 0, ohneName = new Map()

  const warten = []; const N = metadata.row_groups.length; let zeile = 0
  for (let i = 0; i < N; i++) {
    for (let k = i; k < Math.min(N, i + 3); k++) if (!warten[k]) { warten[k] = lade(k); warten[k].catch(() => { }) }
    const bufs = await warten[i]; warten[i] = 1
    const n = Number(metadata.row_groups[i].num_rows), c = {}
    await parquetRead({
      file: { byteLength: groesse, slice: (a, b) => { const t = bufs.find(t => a >= t[0] && b <= t[1]); return t ? t[2].slice(a - t[0], b - t[0]) : hole(a, b) } },
      metadata, columns: SPALTEN, rowStart: zeile, rowEnd: zeile + n, compressors, parsers,
      onChunk: ({ columnName, columnData, rowStart }) => { if (columnData.length == n) c[columnName] = columnData; else { const z = c[columnName] ??= new Array(n), o = Number(rowStart) - zeile; for (let q = 0; q < columnData.length; q++) z[o + q] = columnData[q] } }
    })
    zeile += n
    const cs = c.station_name, cn = c.train_number, cl = c.line_number, cf = c.final_destination_station, cm = c.delay_in_min, ct = c.time, ca = c.arrival_is_canceled, cb = c.departure_is_canceled, cy = c.train_type, cr = c.replaced_train_number, ap = c.arrival_planned_time, dp = c.departure_planned_time
    for (let r = 0; r < n; r++) {
      halte++
      const a = ca[r], b = cb[r], A = ap[r], Dp = dp[r], p = Dp ?? A, m = cm[r], typ = cy[r]
      let ch = p == null && !a && !b ? UN : (a && b) || (a && Dp == null) || (b && A == null) ? X : a || b ? PT : m == null ? UN : m < 0 ? 0 : m > 60 ? 60 : m
      const g = typ == 'S' ? 2 : FERN.has(typ) ? 0 : typ == 'Bus' || typ == null ? 3 : 1
      const tm = ct[r] - t0, tag = Math.floor(tm / 1440), q = p == null ? tm : p - t0, qd = Math.floor(q / 1440), hh = Math.floor((q - qd * 1440) / 60), wd = ((wtag + qd) % 7 + 7) % 7
      if (tag < 0 || tag >= tage) continue
      const f = ch == X ? 0 : ch == PT ? 1 : ch == UN ? 2 : 4 + ch, ok = ch < 61, i1 = g * 32 + tag, i2 = (g * 7 + wd) * 24 + hh
      dW[i1 * W + f]++; hW[i2 * W + f]++; if (ok) { dS[i1] += m; hS[i2] += m }
      const name = cs[r]; if (name == null) continue
      const s = st(name); if (s < 0) { ohne++; ohneName.set(name, (ohneName.get(name) || 0) + 1); continue }
      const c1 = zelle(s, g * 100 + hh), c2 = zelle(s, g * 100 + 50 + wd); cW[c1 * W + f]++; cW[c2 * W + f]++; if (ok) { cS[c1] += m; cS[c2] += m }
      const nr = cn[r] ?? '', rn = cr[r]; if (rn != null && ch != X) ersatz.add(s + '|' + rn + '|' + tag)
      let z = -1
      if (typ != null) {
        const mp = zug[s] ??= new Map(), l = text(cl[r]), h = p == null ? -1 : q - qd * 1440, d = text(cf[r]); let key = typ + '|' + nr
        for (; ;) { z = mp.get(key); if (z === undefined) { z = neuZ(g, text(typ), text(nr), l, h, d); mp.set(key, z) } if (zTage[z * 31 + tag] == 255) break; key += '#' }
        zTage[z * 31 + tag] = ch
        if (zLc[z] == 0) { zL[z] = l; zLc[z] = 1 } else zLc[z] += zL[z] == l ? 1 : -1
        if (zHc[z] == 0) { zH[z] = h; zHc[z] = 1 } else zHc[z] += zH[z] == h ? 1 : -1
        if (zDc[z] == 0) { zD[z] = d; zDc[z] = 1 } else zDc[z] += zD[z] == d ? 1 : -1
        if (typ == 'ICE' && iceZ.has(nr) && p != null) iceZ.get(nr).push([q, s, ch == X ? 'x' : ch == PT ? 'p' : ch == UN ? 'u' : m, tag])
      }
      if (ch == X) ausf.push(s, text(nr), tag, z, i1, i2, c1, c2)
    }
    melde({ schritt: 'laden', geladen, gesamt, teil: (i + 1) / N })
  }
  melde({ schritt: 'rechnen', geladen, gesamt, teil: 1 })
  for (let i = 0; i < ausf.length; i += 8) if (ersatz.has(ausf[i] + '|' + tx[ausf[i + 1]] + '|' + ausf[i + 2])) { if (ausf[i + 3] >= 0) zTage[ausf[i + 3] * 31 + ausf[i + 2]] = XE; dW[ausf[i + 4] * W + 3]++; hW[ausf[i + 5] * W + 3]++; cW[ausf[i + 6] * W + 3]++; cW[ausf[i + 7] * W + 3]++ }

  const vek = (w, o, sum) => { let e = W; while (e > 4 && !w[o + e - 1]) e--; const v = [w[o], w[o + 1], w[o + 2], w[o + 3], sum]; for (let i = 4; i < e; i++) v.push(w[o + i]); return v }
  const leer = (w, o) => { for (let i = 0; i < W; i++) if (w[o + i]) return false; return true }
  const dateien = []; const raus = async (p, zeilen) => { const n = await schreib(p, '[\n' + zeilen.map(z => typeof z == 'string' ? z : JSON.stringify(z)).join(',\n') + '\n]'); dateien.push([p, n]) }
  const vgl = (a, b) => a < b ? -1 : a > b ? 1 : 0, reihe = sn.map((s, i) => i).sort((a, b) => orte[sn[a]][1] - orte[sn[b]][1] || vgl(sn[a], sn[b]))
  const tot = new Map(), byl = new Map()
  for (const s of reihe) {
    const o = orte[sn[s]], e = { id: o[0] }, t = {}; let fr = 0
    for (const [k, c] of [...(cell[s] || [])].sort((a, b) => a[0] - b[0])) {
      const g = G[Math.floor(k / 100)], x = k % 100, v = vek(cW, c * W, cS[c]); e[g] ??= { h: [], w: [] }
      if (x >= 50) e[g].w.push([x - 50, ...v]); else { e[g].h.push([x, ...v]); const y = t[g] ??= []; v.forEach((n, i) => y[i] = (y[i] || 0) + n); if (g == 'F' || g == 'R') fr += v.reduce((a, n, i) => i == 3 || i == 4 ? a : a + n, 0) }
    }
    if (!byl.has(o[1])) byl.set(o[1], []); byl.get(o[1]).push(e); tot.set(s, [fr, { id: o[0], ...Object.fromEntries(Object.entries(t).map(([g, v]) => [g, { h: [[0, ...v]] }])) }])
  }
  for (const [l, v] of byl) await raus(`land-${l}.jz`, v)
  let cur = [], len = 0, nr = 0; const wohin = {}, zwei = n => String(n).padStart(2, '0')
  for (const s of reihe) {
    if (!zug[s]) continue
    const v = [...zug[s].values()].map(z => { let d = ''; for (let i = 0; i < tage; i++) { const c = zTage[z * 31 + i]; d += c == 255 ? '.' : AL[c] } return [G[zG[z]], tx[zT[z]], tx[zN[z]], tx[zL[z]], zH[z] < 0 ? '' : zwei(Math.floor(zH[z] / 60)) + ':' + zwei(zH[z] % 60), tx[zD[z]], d] }).sort((a, b) => vgl(a[4], b[4]) || vgl(a[1], b[1]) || vgl(a[2], b[2]))
    const ziel = [...new Set(v.map(z => z[5]))].sort(vgl), zi = new Map(ziel.map((x, i) => [x, i])); for (const z of v) z[5] = zi.get(z[5])
    const t = JSON.stringify({ id: orte[sn[s]][0], ziel, z: v }); zug[s] = null
    if (len && len + t.length > 1300000) { await raus(`z/${nr++}.jz`, cur); cur = []; len = 0 }
    cur.push(t); len += t.length; wohin[s] = nr
  }
  if (cur.length) await raus(`z/${nr}.jz`, cur)
  const out = []
  for (let g = 0; g < 4; g++) { const d = [], wh = []; for (let i = 0; i < tage; i++) { const k = g * 32 + i; if (!leer(dW, k * W)) d.push([i + 1, ...vek(dW, k * W, dS[k])]) } for (let w = 0; w < 7; w++) for (let h = 0; h < 24; h++) { const k = (g * 7 + w) * 24 + h; if (!leer(hW, k * W)) wh.push([w, h, ...vek(hW, k * W, hS[k])]) } out.push({ typ: 'de', g: G[g], d, wh }) }
  const haeufig = a => { const m = new Map(); a.forEach(x => m.set(x, (m.get(x) || 0) + 1)); return [...m].sort((a, b) => b[1] - a[1])[0]?.[0] }, median = a => { a = [...a].sort((x, y) => x - y); const n = a.length >> 1; return a.length % 2 ? a[n] : (a[n - 1] + a[n]) / 2 }
  for (const [n, h] of iceZ) {
    // Fahrten an Pausen von mehr als 4 Stunden trennen
    h.sort((a, b) => a[0] - b[0]); const f = []; for (const x of h) { const l = f.at(-1); if (l && x[0] - l.at(-1)[0] <= 240) l.push(x); else f.push([x]) } if (!f.length) continue
    const start = haeufig(f.map(l => ((l[0][0] % 1440) + 1440) % 1440)), sh = start < 180 ? 360 : 0, tg = l => Math.floor((l[0][0] + sh) / 1440) + 1, gut = f.filter(l => tg(l) >= 1 && tg(l) <= tage), pos = new Map()
    for (const l of gut) for (const x of l) { if (!pos.has(x[1])) pos.set(x[1], []); pos.get(x[1]).push(x[0] - l[0][0]) }
    const stops = [...pos].filter(([, v]) => v.length >= gut.length * .4).map(([s, v]) => [s, median(v)]).sort((a, b) => a[1] - b[1]).map(x => x[0]), da = new Set(), runs = []
    for (const l of gut) { const d = tg(l); if (da.has(d)) continue; da.add(d); const m = ((l[0][0] % 1440) + 1440) % 1440; runs.push([d, zwei(Math.floor(m / 60)) + ':' + zwei(m % 60), l.map(([, s, v, t]) => [stops.includes(s) ? stops.indexOf(s) : sn[s], v, v == 'x' && ersatz.has(s + '|' + n + '|' + t) ? 1 : 0])]) }
    if (stops.length && runs.length) out.push({ typ: 'zug', n, ab: zwei(Math.floor(start / 60)) + ':' + zwei(start % 60), stops: stops.map(s => sn[s]), runs })
  }
  out.push({ typ: 'land', namen: laender }, { typ: 'top', s: [...tot.values()].sort((a, b) => b[0] - a[0]).slice(0, 30).map(x => x[1]) })
  for (const s of [...reihe].sort((a, b) => vgl(sn[a], sn[b]))) { const o = orte[sn[s]]; out.push({ typ: 'i', x: [o[0], sn[s], o[1], o[2], wohin[s] ?? null, o[3], o[4], o[5]] }) }
  await raus('daten.jz', out)
  return { tage, wtag, halte, dateien, ohne, ohneName: [...ohneName].slice(0, 10), mb: gesamt }
}

if (typeof WorkerGlobalScope != 'undefined') self.onmessage = async e => {
  const { monat, schluessel, orteUrl, ice } = e.data
  try {
    const Q = `https://huggingface.co/datasets/piebro/deutsche-bahn-data/resolve/main/monthly_processed_data/data-${monat}.parquet`
    let url = Q, groesse
    const holeRoh = async (a, b) => {
      for (let v = 0; ; v++) try {
        const r = await fetch(url, { headers: { Range: `bytes=${a}-${b - 1}` } })
        if (r.status != 206) throw new Error('HTTP ' + r.status)
        const x = await r.arrayBuffer(); if (x.byteLength != b - a) throw new Error('Unvollständig')
        if (url == Q && r.url) url = r.url
        return x
      } catch (f) { if (v >= 5) throw f; url = Q; await new Promise(k => setTimeout(k, 800 * 2 ** v)) }
    }
    const p = await (await fetch(`https://huggingface.co/api/datasets/piebro/deutsche-bahn-data/tree/main/monthly_processed_data`)).json(); groesse = p.find(x => x.path.endsWith(`data-${monat}.parquet`)).size
    const o = await (await fetch(orteUrl)).json(), c = await caches.open('bahn-daten')
    const schreib = async (n, t) => { const b = await new Response(new Blob([t]).stream().pipeThrough(new CompressionStream('gzip'))).blob(); await c.put(schluessel + n, new Response(b)); return b.size }
    const r = await rechne({ hole: holeRoh, groesse, monat, orte: o.orte, laender: o.laender, ice, melde: m => postMessage(m), schreib })
    postMessage({ schritt: 'fertig', ...r })
  } catch (f) { postMessage({ schritt: 'fehler', text: String(f?.message || f) }) }
}
