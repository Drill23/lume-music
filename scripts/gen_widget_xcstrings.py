#!/usr/bin/env python3
"""Gera LumeWidget/Localizable.xcstrings a partir de i18n/<código>.json (somente leitura desses arquivos).

Os textos que o widget mostra na galeria (nome/descrição) NÃO podem vir do app; por isso ficam num catálogo do próprio widget.
Chave = texto em português. Rode de novo depois que o i18n for traduzido: python3 scripts/gen_widget_xcstrings.py
"""
import json, os, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
KEYS = [
    "Tocando agora",
    "A música atual do Lume Music, com os controles.",
    "Vinil",
    "A capa no selo de um disco de vinil, com os controles.",
    "Fita K7",
    "Uma fita K7 com a música atual e os controles.",
    "Tocar ou pausar",
    "Toca ou pausa a música do Lume Music.",
    "Próxima música",
    "Pula para a próxima música do Lume Music.",
    "Música anterior",
    "Volta para a música anterior do Lume Music.",
]

langs = json.load(open(os.path.join(ROOT, "i18n", "languages.json"), encoding="utf-8"))
out = {"sourceLanguage": "pt-BR", "strings": {}, "version": "1.0"}
missing = {}
for k in KEYS:
    locs = {"pt-BR": {"stringUnit": {"state": "translated", "value": k}}}
    out["strings"][k] = {"extractionState": "manual", "localizations": locs}
for l in langs:
    code = l["code"]
    if code == "pt-BR":
        continue
    path = os.path.join(ROOT, "i18n", code + ".json")
    if not os.path.exists(path):
        continue
    d = json.load(open(path, encoding="utf-8"))
    for k in KEYS:
        v = d.get(k)
        if v:
            out["strings"][k]["localizations"][code] = {"stringUnit": {"state": "translated", "value": v}}
        else:
            missing.setdefault(code, []).append(k)
dest = os.path.join(ROOT, "LumeWidget", "Localizable.xcstrings")
with open(dest, "w", encoding="utf-8") as f:
    json.dump(out, f, ensure_ascii=False, indent=2)
    f.write("\n")
n_missing = sum(len(v) for v in missing.values())
print(f"escrito {dest}: {len(KEYS)} chaves, {n_missing} traduções ainda faltando (usam o português)")
