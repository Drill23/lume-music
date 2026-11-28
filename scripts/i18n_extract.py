#!/usr/bin/env python3
"""Junta todas as chaves de tradução L("…") / N("…") do Swift (App/, Shared/, LumeWidget/) e do Kotlin (android/)
em i18n/strings.pt.json. Acusa erro se uma chave tiver interpolação (\\( no Swift ou $ no Kotlin): use {0}, {1}."""
import json, re, sys, pathlib
ROOT = pathlib.Path(__file__).resolve().parent.parent
PAT = re.compile(r'(?<![A-Za-z0-9_.])[LN]\(\s*"((?:[^"\\\n]|\\.)*)"')
def unescape(s: str, kotlin: bool) -> str:
    out, i = [], 0
    while i < len(s):
        c = s[i]
        if c != "\\": out.append(c); i += 1; continue
        n = s[i + 1] if i + 1 < len(s) else ""
        if n == "n": out.append("\n"); i += 2
        elif n == "t": out.append("\t"); i += 2
        elif n in "\"'\\$": out.append(n); i += 2
        elif n == "u" and not kotlin and s[i + 2:i + 3] == "{":
            j = s.index("}", i); out.append(chr(int(s[i + 3:j], 16))); i = j + 1
        elif n == "u" and kotlin:
            out.append(chr(int(s[i + 2:i + 6], 16))); i += 6
        else: out.append(c); i += 1
    return "".join(out)
keys, where, errors = [], {}, []
srcs = [(p, False) for d in ("App", "Shared", "LumeWidget") for p in (ROOT / d).rglob("*.swift")]
srcs += [(p, True) for p in (ROOT / "android").rglob("*.kt") if "/build/" not in str(p) and "/src/test/" not in str(p)]
for path, kotlin in sorted(srcs):
    text = path.read_text(encoding="utf-8")
    for m in PAT.finditer(text):
        raw = m.group(1)
        line = text.count("\n", 0, m.start()) + 1
        loc = f"{path.relative_to(ROOT)}:{line}"
        if (not kotlin and "\\(" in raw) or (kotlin and re.search(r'(?<!\\)\$[{A-Za-z_]', raw)):
            errors.append(f"interpolação dentro de L(): {loc}: {raw[:80]}"); continue
        k = unescape(raw, kotlin)
        if not k.strip(): continue
        if k not in where: keys.append(k); where[k] = loc
out = ROOT / "i18n" / "strings.pt.json"
out.write_text(json.dumps(sorted(keys), ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
print(f"{len(keys)} chaves → {out.relative_to(ROOT)}")
for e in errors: print("ERRO", e, file=sys.stderr)
sys.exit(1 if errors else 0)
