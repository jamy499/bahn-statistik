#!/usr/bin/env python3
"""Entscheidet, was ein Lauf tun soll, und uebernimmt Einstellungen aus der App.
Alle Werte kommen ueber Umgebungsvariablen und werden gegen feste Listen geprueft."""
import datetime as D, json, os, pathlib, re, sys

H = pathlib.Path(__file__).resolve().parent
P = H.parent / 'einstellungen.json'
LAND = json.load(open(H / 'bahnhoefe.json', encoding='utf-8'))['laender']
e = lambda n: os.environ.get(n, '').strip()
cfg = json.load(open(P, encoding='utf-8')); aktion = e('AKTION') or 'normal'; geaendert = False


def wahl(name, wert, erlaubt):
    if wert not in erlaubt: sys.exit(f'Ungültiger Wert für {name}')
    return wert


def monat(name, wert):
    if not re.fullmatch(r'20\d\d-(0[1-9]|1[0-2])', wert): sys.exit(f'Ungültiger Wert für {name}, erwartet wie 2026-01')
    return wert


wahl('aktion', aktion, ['normal', 'speichern', 'speichern_und_rechnen', 'test'])
rechnen = e('EREIGNIS') != 'push'  # beim Hochladen nur die APK bauen
if e('EREIGNIS') == 'schedule':
    if not cfg.get('automatik', True): rechnen = False
    if cfg.get('rhythmus') == 'monat' and D.date.today().day > 7: rechnen = False
elif aktion.startswith('speichern'):
    neu = {**cfg, 'automatik': wahl('automatik', e('AUTOMATIK'), ['true', 'false']) == 'true', 'rhythmus': wahl('rhythmus', e('RHYTHMUS'), ['woche', 'monat']),
           'ab': monat('ab', e('AB')), 'region': wahl('region', e('REGION'), ['alle'] + LAND), 'busse': wahl('busse', e('BUSSE'), ['true', 'false']) == 'true'}
    geaendert = neu != cfg; rechnen = aktion == 'speichern_und_rechnen'
    if geaendert:
        t = json.dumps(neu, ensure_ascii=False, indent=2); t = re.sub(r'\[\s+([^\]]*?)\s+\]', lambda m: '[' + re.sub(r'\s*\n\s*', ' ', m[1]) + ']', t)
        P.write_text(t + '\n', encoding='utf-8')
with open(os.environ.get('GITHUB_OUTPUT', '/dev/stdout'), 'a') as f:
    f.write(f"rechnen={'ja' if rechnen else 'nein'}\ngeaendert={'ja' if geaendert else 'nein'}\n")
    if aktion == 'test' and e('EREIGNIS') != 'schedule':
        f.write(f"test_monat={monat('ab', e('AB'))}\ntest_region={wahl('region', e('REGION'), ['alle'] + LAND)}\ntest_busse={wahl('busse', e('BUSSE'), ['true', 'false'])}\n")
