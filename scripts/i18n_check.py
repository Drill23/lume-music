#!/usr/bin/env python3
"""Confere i18n/<código>.json contra i18n/strings.pt.json: chaves faltando/sobrando e marcadores {0} {1}."""
import json, re, sys, pathlib
ROOT = pathlib.Path(__file__).resolve().parent.parent / "i18n"
keys = json.loads((ROOT / "strings.pt.json").read_text(encoding="utf-8"))
langs = [l["code"] for l in json.loads((ROOT / "languages.json").read_text(encoding="utf-8")) if l["code"] != "pt-BR"]
ph = lambda s: sorted(re.findall(r"\{\d+\}", s))
bad = 0
for code in langs:
    f = ROOT / f"{code}.json"
    if not f.exists(): print(f"{code}: FALTA O ARQUIVO"); bad += 1; continue
    try: d = json.loads(f.read_text(encoding="utf-8"))
    except Exception as e: print(f"{code}: JSON inválido: {e}"); bad += 1; continue
    missing = [k for k in keys if not isinstance(d.get(k), str) or not d[k].strip()]
    wrongph = [k for k in keys if isinstance(d.get(k), str) and ph(d[k]) != ph(k)]
    extra = [k for k in d if k not in set(keys)]
    status = "ok" if not missing and not wrongph else "PROBLEMA"
    if status != "ok": bad += 1
    print(f"{code}: {len(keys)-len(missing)}/{len(keys)} traduzidas, {len(wrongph)} marcadores errados, {len(extra)} sobrando — {status}")
    for k in (missing[:3] + wrongph[:3]): print("   ·", k[:90].replace("\n", "⏎"))
sys.exit(1 if bad else 0)
