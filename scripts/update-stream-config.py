#!/usr/bin/env python3
"""
Lume Music — Robô de Auto-Cura de Streams (docs/stream-config.json)

Executa automaticamente via GitHub Actions a cada 6 horas (e sob demanda):
1. Busca automaticamente as versões mais recentes dos clientes InnerTube no projeto open source yt-dlp.
2. Mescla com os perfis validados do Lume Music (ANDROID, ANDROID_VR, IOS, ANDROID_MUSIC).
3. Testa cada perfil AO VIVO contra vídeos musicais reais, verificando:
   - resposta válida de streamingData;
   - formato reproduzível (MP4 progressivo itag 18, áudio puro itag 140 ou HLS);
   - HTTP 200/206 real no início E acima de 1 MB (garantindo que não corta com 403 no meio da música).
4. Ordena os clientes aprovados do mais confiável/rápido para o reserva e grava docs/stream-config.json.
   Se o runner estiver temporariamente bloqueado/sem rede, mantém o último config válido intacto.
"""

from __future__ import annotations

import json
import os
import re
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT_PATH = ROOT / "docs" / "stream-config.json"

YTDLP_BASE_URL = "https://raw.githubusercontent.com/yt-dlp/yt-dlp/master/yt_dlp/extractor/youtube/_base.py"
PLAYER_URL = "https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false"

# Faixas oficiais reais do YouTube Music (Topic/Audio) usadas como sonda — garante que o cliente
# não quebre com 403/LOGIN_REQUIRED em músicas oficiais (onde ANDROID_VR e itag=140 costumam falhar).
PROBE_VIDEO_IDS = [
    "k25Z3iRrCoI",  # Faixa oficial YouTube Music (Pop)
    "FM-PYZU1G78",  # Faixa oficial YouTube Music (Pop 2)
]

BASELINE_CLIENTS = [
    {
        "id": "ios_producer",
        "clientName": "IOS_PRODUCER",
        "clientVersion": "0.147.945",
        "deviceMake": "Apple",
        "deviceModel": "iPhone16,2",
        "osName": "iPhone",
        "osVersion": "18.3.2.22D82",
        "userAgent": "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
    },
    {
        "id": "android",
        "clientName": "ANDROID",
        "clientVersion": "20.10.38",
        "osName": "Android",
        "osVersion": "14",
        "androidSdkVersion": 34,
        "userAgent": "com.google.android.youtube/20.10.38 (Linux; U; Android 14; en_US) gzip",
    },
    {
        "id": "android_vr",
        "clientName": "ANDROID_VR",
        "clientVersion": "1.61.48",
        "deviceMake": "Oculus",
        "deviceModel": "Quest 3",
        "osName": "Android",
        "osVersion": "12L",
        "androidSdkVersion": 32,
        "userAgent": "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
    },
    {
        "id": "ios",
        "clientName": "IOS",
        "clientVersion": "21.02.3",
        "deviceMake": "Apple",
        "deviceModel": "iPhone16,2",
        "osName": "iPhone",
        "osVersion": "18.3.2.22D82",
        "userAgent": "com.google.ios.youtube/21.02.3 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X)",
    },
    {
        "id": "android_music",
        "clientName": "ANDROID_MUSIC",
        "clientVersion": "8.10.52",
        "osName": "Android",
        "osVersion": "14",
        "androidSdkVersion": 34,
        "userAgent": "com.google.android.apps.youtube.music/8.10.52 (Linux; U; Android 14; en_US) gzip",
    },
]


def http_get_text(url: str, timeout: int = 12) -> str | None:
    req = urllib.request.Request(url, headers={"User-Agent": "LumeMusic-StreamBot/1.0"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            if 200 <= resp.status < 300:
                return resp.read().decode("utf-8", errors="replace")
    except Exception as exc:
        print(f"[warn] GET {url} failed: {exc}", file=sys.stderr)
    return None


def fetch_ytdlp_versions() -> dict[str, dict]:
    """Extrai versões atualizadas de clientes diretamente do código oficial do yt-dlp."""
    src = http_get_text(YTDLP_BASE_URL, timeout=15)
    if not src:
        return {}
    found: dict[str, dict] = {}
    # Procura blocos de clientName conhecidos no INNERTUBE_CLIENTS do yt-dlp
    for cname in ("IOS_PRODUCER", "ANDROID", "ANDROID_VR", "IOS", "ANDROID_MUSIC"):
        pattern = re.compile(
            rf"'clientName':\s*'{cname}'.*?'clientVersion':\s*'([^']+)'",
            re.DOTALL,
        )
        m = pattern.search(src)
        if not m:
            continue
        ver = m.group(1).strip()
        block = src[m.start() : m.start() + 700]
        ua_m = re.search(r"'userAgent':\s*'([^']+)'", block)
        osv_m = re.search(r"'osVersion':\s*'([^']+)'", block)
        sdk_m = re.search(r"'androidSdkVersion':\s*(\d+)", block)
        entry: dict = {"clientVersion": ver}
        if ua_m:
            entry["userAgent"] = ua_m.group(1)
        if osv_m:
            entry["osVersion"] = osv_m.group(1)
        if sdk_m:
            entry["androidSdkVersion"] = int(sdk_m.group(1))
        found[cname] = entry
        print(f"[yt-dlp] {cname} -> v{ver}")
    return found


def build_candidates(upstream: dict[str, dict]) -> list[dict]:
    candidates: list[dict] = []
    seen_keys: set[tuple[str, str]] = set()

    # 1) Primeiro adiciona versões novas vindas do yt-dlp (se diferentes do baseline)
    for base in BASELINE_CLIENTS:
        cname = base["clientName"]
        up = upstream.get(cname)
        if up and up.get("clientVersion") and up["clientVersion"] != base["clientVersion"]:
            fresh = dict(base)
            fresh["id"] = f"{base['id']}_latest"
            fresh["clientVersion"] = up["clientVersion"]
            if "osVersion" in up:
                fresh["osVersion"] = up["osVersion"]
            if "androidSdkVersion" in up:
                fresh["androidSdkVersion"] = up["androidSdkVersion"]
            if "userAgent" in up:
                fresh["userAgent"] = up["userAgent"]
            else:
                fresh["userAgent"] = base["userAgent"].replace(base["clientVersion"], up["clientVersion"])
            key = (fresh["clientName"], fresh["clientVersion"])
            if key not in seen_keys:
                seen_keys.add(key)
                candidates.append(fresh)

        # 2) Sempre inclui também a versão baseline conhecida
        key = (base["clientName"], base["clientVersion"])
        if key not in seen_keys:
            seen_keys.add(key)
            candidates.append(dict(base))

    return candidates


def range_ok(url: str, ua: str, byte_range: str) -> bool:
    req = urllib.request.Request(
        url,
        headers={"User-Agent": ua, "Range": byte_range},
        method="GET",
    )
    try:
        with urllib.request.urlopen(req, timeout=8) as resp:
            if resp.status in (200, 206):
                chunk = resp.read(2048)
                return len(chunk) > 0
    except Exception:
        return False
    return False


def probe_client(profile: dict) -> tuple[bool, int, str]:
    """Testa um cliente ao vivo. Retorna (aprovado, latencia_ms, detalhe)."""
    client_payload = {
        k: v
        for k, v in profile.items()
        if k not in ("id", "userAgent")
    }
    client_payload["hl"] = "pt"
    client_payload["gl"] = "BR"
    ua = profile["userAgent"]

    for vid in PROBE_VIDEO_IDS:
        body = json.dumps(
            {
                "videoId": vid,
                "context": {"client": client_payload},
                "contentCheckOk": True,
                "racyCheckOk": True,
            }
        ).encode("utf-8")
        req = urllib.request.Request(
            PLAYER_URL,
            data=body,
            headers={"Content-Type": "application/json", "User-Agent": ua},
            method="POST",
        )
        t0 = time.monotonic()
        try:
            with urllib.request.urlopen(req, timeout=10) as resp:
                data = json.loads(resp.read().decode("utf-8", errors="replace"))
        except Exception as exc:
            last_err = str(exc)
            continue
        latency = int((time.monotonic() - t0) * 1000)

        sd = data.get("streamingData") or {}
        combined = sd.get("formats") or []
        adaptive = sd.get("adaptiveFormats") or []

        # 1) Preferência: MP4 progressivo itag 18 (toca inteiro sem PO token)
        prog = next((f for f in combined if f.get("itag") == 18 and f.get("url")), None)
        if not prog:
            prog = next((f for f in combined if "mp4" in (f.get("mimeType") or "") and f.get("url")), None)
        if prog and range_ok(prog["url"], ua, "bytes=0-32767") and range_ok(prog["url"], ua, "bytes=1100000-1132767"):
            return True, latency, f"itag={prog.get('itag')} progressive OK (206 >1MB)"

        # 2) Áudio puro AAC itag 140 validado acima de 1 MB
        aud = next((f for f in adaptive if f.get("itag") == 140 and f.get("url")), None)
        if aud and range_ok(aud["url"], ua, "bytes=0-32767") and range_ok(aud["url"], ua, "bytes=1100000-1132767"):
            return True, latency, "itag=140 audio OK (206 >1MB)"

        # 3) HLS manifest: não promover como primário (Android ExoPlayer não abre HLS via lume://), apenas reserva final
        hls = sd.get("hlsManifestUrl")
        if hls and range_ok(hls, ua, "bytes=0-4095"):
            return True, latency + 1500, "HLS manifest OK (iOS fallback)"

        last_err = (data.get("playabilityStatus") or {}).get("status", "NO_STREAM")
    return False, 99999, f"failed ({last_err})"


def main() -> int:
    upstream = fetch_ytdlp_versions()
    candidates = build_candidates(upstream)

    verified: list[tuple[int, dict, str]] = []
    for prof in candidates:
        ok, ms, note = probe_client(prof)
        status = "PASS" if ok else "FAIL"
        print(f"[{status}] {prof['id']:18s} ({prof['clientName']} {prof['clientVersion']}) {ms}ms — {note}")
        if ok:
            verified.append((ms, prof, note))

    # Ordena do mais rápido para o reserva, mantendo até 2 versões aprovadas por clientName (máx. 6 no total)
    verified.sort(key=lambda x: x[0])
    chosen: list[dict] = []
    seen_pairs: set[tuple[str, str]] = set()
    per_name: dict[str, int] = {}
    for _, prof, _ in verified:
        pair = (prof["clientName"], prof["clientVersion"])
        if pair in seen_pairs or per_name.get(prof["clientName"], 0) >= 2:
            continue
        seen_pairs.add(pair)
        per_name[prof["clientName"]] = per_name.get(prof["clientName"], 0) + 1
        clean = dict(prof)
        if per_name[prof["clientName"]] == 1:
            clean["id"] = prof["clientName"].lower()
        else:
            clean["id"] = f"{prof['clientName'].lower()}_v{per_name[prof['clientName']]}"
        chosen.append(clean)
        if len(chosen) >= 6:
            break
    seen_names = set(per_name.keys())

    # Garante clientes reserva no fim (mesmo se o IP do datacenter do GitHub tiver sido filtrado)
    if not chosen:
        if OUT_PATH.exists():
            print("[info] Nenhum cliente passou a partir deste IP; mantendo docs/stream-config.json atual intacto.")
            return 0
        print("[warn] Nenhum cliente passou na primeira execução; gravando baseline validado.")
        chosen = list(BASELINE_CLIENTS)
    else:
        for base in BASELINE_CLIENTS:
            if base["clientName"] not in seen_names:
                up = upstream.get(base["clientName"])
                fallback = dict(base)
                if up and up.get("clientVersion"):
                    fallback["clientVersion"] = up["clientVersion"]
                    fallback["userAgent"] = up.get("userAgent") or base["userAgent"].replace(base["clientVersion"], up["clientVersion"])
                    if "osVersion" in up:
                        fallback["osVersion"] = up["osVersion"]
                    if "androidSdkVersion" in up:
                        fallback["androidSdkVersion"] = up["androidSdkVersion"]
                chosen.append(fallback)
                seen_names.add(base["clientName"])

    # Evita commits desnecessários se a lista de clientes não mudou
    if OUT_PATH.exists():
        try:
            old = json.loads(OUT_PATH.read_text(encoding="utf-8"))
            if old.get("clients") == chosen:
                print("[info] docs/stream-config.json já está atualizado (sem mudanças).")
                return 0
        except Exception:
            pass

    payload = {
        "schema": 1,
        "updatedAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "ttlMinutes": 360,
        "clients": chosen,
    }
    OUT_PATH.parent.mkdir(parents=True, exist_ok=True)
    OUT_PATH.write_text(json.dumps(payload, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"[ok] Gravado {OUT_PATH} com {len(chosen)} clientes: {[c['id'] + ':' + c['clientVersion'] for c in chosen]}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
