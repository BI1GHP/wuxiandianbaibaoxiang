#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
蛤蟆HAM宝典 · HF 电波传播预测微服务
=====================================
DVOACAP 1.0.2（Digital VOACAP，VOACAP / ITU-R P.533 模型谱系的 Python 移植）
的 HTTP 封装，供网页 /propagation/ 与 APP WebView 调用。

接口：
  GET  /api/health   健康检查
  GET  /api/weather  最新空间天气（SFI/F10.7、SSN、Kp、A），后台每 3 小时刷新
  POST /api/predict  路径 × 频段 × 24 小时预测
  GET  /api/meta     波段定义、模型参数与默认值

部署（Ubuntu，见 deploy.sh）：
  python3 -m venv /opt/propagation/venv
  /opt/propagation/venv/bin/pip install dvoacap requests
  systemd 单元 propagation.service，监听 127.0.0.1:8792，nginx 反代 /prop-api/
"""

from __future__ import annotations

import contextlib
import io
import json
import math
import os
import threading
import time
import traceback
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import numpy as np

from dvoacap.path_geometry import GeoPoint
from dvoacap.prediction_engine import PredictionEngine
from dvoacap.space_weather_sources import MultiSourceSpaceWeatherFetcher

# --------------------------------------------------------------------------- #
# 常量
# --------------------------------------------------------------------------- #

BASE_DIR = Path(__file__).resolve().parent
DATA_DIR = BASE_DIR / "data"
DATA_DIR.mkdir(parents=True, exist_ok=True)
WEATHER_FILE = DATA_DIR / "weather.json"

# 业余无线电常用波段中心频率（MHz）
BANDS: list[tuple[str, float]] = [
    ("160m", 1.850),
    ("80m", 3.650),
    ("40m", 7.100),
    ("30m", 10.125),
    ("20m", 14.150),
    ("17m", 18.118),
    ("15m", 21.200),
    ("12m", 24.940),
    ("10m", 28.400),
]
BAND_FREQS = [f for _, f in BANDS]
FREQ_TO_BAND = {round(f, 3): name for name, f in BANDS}

MODEL_INFO = {
    "engine": "DVOACAP",
    "version": "1.0.2",
    "basis": "VOACAP / ITU-R P.533 (CCIR/URSI 电离层系数)",
    "note": "基于月平滑太阳黑子数的长期中位数预测，结果为统计估算，仅供参考。",
}

WEATHER_TTL_SEC = 3 * 3600
WEATHER_REFRESH_SEC = 3 * 3600
DEFAULT_SSN = 100.0

_lock = threading.RLock()
_weather: dict | None = None
_weather_lock = threading.Lock()


# --------------------------------------------------------------------------- #
# 空间天气
# --------------------------------------------------------------------------- #

def _load_weather_cache() -> dict | None:
    try:
        if WEATHER_FILE.exists():
            with WEATHER_FILE.open("r", encoding="utf-8") as fh:
                data = json.load(fh)
            if isinstance(data, dict) and data.get("ssn") is not None:
                return data
    except Exception:
        pass
    return None


def _save_weather_cache(data: dict) -> None:
    tmp = WEATHER_FILE.with_suffix(".json.tmp")
    with tmp.open("w", encoding="utf-8") as fh:
        json.dump(data, fh, ensure_ascii=False, indent=2)
    os.replace(tmp, WEATHER_FILE)


def fetch_weather() -> dict:
    """从多数据源抓取 SFI/SSN/Kp/A；库内部有调试打印，重定向吞掉。"""
    with contextlib.redirect_stdout(io.StringIO()), \
            contextlib.redirect_stderr(io.StringIO()):
        raw = MultiSourceSpaceWeatherFetcher(timeout=12, verbose=False) \
            .fetch_all_legacy_format()

    def num(key: str) -> float | None:
        try:
            v = raw.get(key)
            return round(float(v), 1) if v is not None else None
        except (TypeError, ValueError):
            return None

    data = {
        "sfi": num("sfi"),
        "ssn": num("ssn"),
        "kp": num("kp"),
        "a_index": num("a_index"),
        "source": raw.get("source") or "unknown",
        "sources_detail": raw.get("sources_detail") or {},
        "errors": raw.get("errors") or [],
        "fetched_at": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "stale": False,
    }
    # 至少要有 SSN 才算有效
    if data["ssn"] is None:
        raise RuntimeError("space weather fetch missing SSN")
    _save_weather_cache(data)
    return data


def weather_loop() -> None:
    global _weather
    # 启动时先用缓存
    cached = _load_weather_cache()
    with _weather_lock:
        _weather = cached
    while True:
        try:
            fresh = fetch_weather()
            with _weather_lock:
                _weather = fresh
            print(f"[weather] ok sfi={fresh['sfi']} ssn={fresh['ssn']} "
                  f"kp={fresh['kp']} source={fresh['source']}", flush=True)
        except Exception as exc:  # 保留旧数据，标记过期
            print(f"[weather] fetch failed: {exc!r}", flush=True)
            with _weather_lock:
                cur = dict(_weather) if _weather else None
            if cur is not None:
                cur["stale"] = True
                with _weather_lock:
                    _weather = cur
        time.sleep(WEATHER_REFRESH_SEC)


def current_weather() -> dict:
    with _weather_lock:
        if _weather is not None:
            return dict(_weather)
    cached = _load_weather_cache()
    if cached:
        cached["stale"] = True
        return cached
    return {
        "sfi": None, "ssn": DEFAULT_SSN, "kp": None, "a_index": None,
        "source": "default", "sources_detail": {}, "errors": [],
        "fetched_at": None, "stale": True,
    }


# --------------------------------------------------------------------------- #
# 预测引擎（单例 + 锁，引擎本身有状态）
# --------------------------------------------------------------------------- #

class EngineHolder:
    def __init__(self) -> None:
        self.engine = PredictionEngine()
        self.lock = threading.RLock()


holder = EngineHolder()


# --------------------------------------------------------------------------- #
# 工具函数
# --------------------------------------------------------------------------- #

def _r1(v: float) -> float:
    return round(float(v), 1)


def _r2(v: float) -> float:
    return round(float(v), 2)


def _r3(v: float) -> float:
    return round(float(v), 3)


def _clamp(v: float, lo: float, hi: float) -> float:
    return max(lo, min(hi, v))


def _num(obj: dict, key: str, lo: float, hi: float, default: float) -> float:
    if key not in obj or obj[key] is None:
        return default
    try:
        v = float(obj[key])
    except (TypeError, ValueError):
        raise ValueError(f"参数 {key} 必须是数字")
    if not (math.isfinite(v) and lo <= v <= hi):
        raise ValueError(f"参数 {key} 超出范围 [{lo}, {hi}]")
    return v


def _band_name(freq: float) -> str:
    best = min(BANDS, key=lambda b: abs(b[1] - freq))
    if abs(best[1] - freq) <= 0.06:
        return best[0]
    return "自定义"


def _midpoint(lat1: float, lon1: float, lat2: float, lon2: float) -> tuple[float, float]:
    phi1, lam1 = math.radians(lat1), math.radians(lon1)
    phi2, lam2 = math.radians(lat2), math.radians(lon2)
    dlam = lam2 - lam1
    bx = math.cos(phi2) * math.cos(dlam)
    by = math.cos(phi2) * math.sin(dlam)
    denom = math.cos(phi1) + bx
    phi_m = math.atan2(math.sin(phi1) + math.sin(phi2),
                       math.sqrt(by * by + denom * denom))
    lam_m = lam1 + math.atan2(by, denom)
    return math.degrees(phi_m), (math.degrees(lam_m) + 540) % 360 - 180


def _classify(rel: float, snr: float) -> str:
    if rel >= 0.70 and snr >= 10:
        return "良好"
    if rel >= 0.70:
        return "较好"
    if rel >= 0.40:
        return "可用"
    if rel >= 0.10:
        return "微弱"
    return "关闭"


# --------------------------------------------------------------------------- #
# 核心预测
# --------------------------------------------------------------------------- #

def run_predict(req: dict) -> dict:
    if not isinstance(req, dict):
        raise ValueError("请求体必须是 JSON 对象")

    tx = req.get("tx") or {}
    rx = req.get("rx") or {}
    if not isinstance(tx, dict) or not isinstance(rx, dict):
        raise ValueError("tx / rx 必须是坐标对象")

    lat1 = _num(tx, "lat", -90, 90, float("nan"))
    lon1 = _num(tx, "lon", -180, 180, float("nan"))
    lat2 = _num(rx, "lat", -90, 90, float("nan"))
    lon2 = _num(rx, "lon", -180, 180, float("nan"))
    if any(math.isnan(v) for v in (lat1, lon1, lat2, lon2)):
        raise ValueError("tx.lat / tx.lon / rx.lat / rx.lon 必填")
    if abs(lat1 - lat2) < 1e-9 and abs(lon1 - lon2) < 1e-9:
        raise ValueError("发射点与接收点不能相同")

    month = int(_num(req, "month", 1, 12, datetime.now(timezone.utc).month))
    weather = current_weather()
    ssn_default = float(weather.get("ssn") or DEFAULT_SSN)
    ssn = _num(req, "ssn", 0, 250, ssn_default)

    power_w = _num(req, "power_w", 1, 1_000_000, 100.0)
    snr_req = _num(req, "snr_req", -20, 60, 10.0)
    rel_req = _num(req, "rel_req", 0.1, 0.99, 0.9)
    min_angle = _num(req, "min_angle_deg", 0, 30, 3.0)
    long_path = bool(req.get("long_path", False))

    # 小时集合
    raw_hours = req.get("hours")
    if raw_hours is None:
        hours = list(range(24))
    else:
        if not isinstance(raw_hours, list) or not raw_hours:
            raise ValueError("hours 必须是非空整数数组（0-23）")
        hours = sorted({int(h) for h in raw_hours})
        if any(not (0 <= h <= 23) for h in hours) or len(hours) > 24:
            raise ValueError("hours 只能包含 0-23，最多 24 个")

    # 频率集合
    raw_freqs = req.get("freqs")
    if raw_freqs is None:
        freqs = list(BAND_FREQS)
    else:
        if not isinstance(raw_freqs, list) or not raw_freqs:
            raise ValueError("freqs 必须是非空数字数组")
        freqs = [_num({"f": f}, "f", 1.0, 60.0, 0.0) for f in raw_freqs]
        if len(freqs) > 12:
            raise ValueError("freqs 最多 12 个频率")

    tx_point = GeoPoint.from_degrees(lat1, lon1)
    rx_point = GeoPoint.from_degrees(lat2, lon2)

    with holder.lock:
        eng = holder.engine
        p = eng.params
        p.ssn = ssn
        p.month = month
        p.tx_power = power_w
        p.tx_location = tx_point
        p.min_angle = math.radians(min_angle)
        p.required_snr = snr_req
        p.required_reliability = rel_req
        p.long_path = long_path

        hourly: list[dict] = []
        for h in hours:
            eng.predict(rx_point, h / 24.0, freqs)
            cm = eng.circuit_muf
            muf_info: dict = {}
            if cm is not None:
                for layer, info in (cm.muf_info or {}).items():
                    try:
                        muf_info[layer] = {
                            "muf": _r2(info.muf),
                            "fot": _r2(info.fot),
                            "hpf": _r2(info.hpf),
                            "hops": int(info.hop_count),
                        }
                    except Exception:
                        continue

            rows = []
            best_idx = -1
            best_key = (-1.0, -1e9)
            luf = None
            for i, freq in enumerate(freqs):
                if i >= len(eng.predictions):
                    continue
                pred = eng.predictions[i]
                sig = pred.signal
                rel = _clamp(float(sig.reliability or 0.0), 0.0, 1.0)
                snr = float(sig.snr_db or 0.0)
                if rel >= 0.50 and (luf is None or freq < luf):
                    luf = freq
                key = (rel, snr)
                if key > best_key:
                    best_key = key
                    best_idx = i
                muf_prob = _clamp(float(sig.muf_day or 0.0), 0.0, 1.0) * 100.0
                muf_now = float(cm.muf) if cm and cm.muf else None
                rows.append({
                    "freq": _r3(freq),
                    "band": _band_name(freq),
                    "reliability": _r1(rel * 100.0),
                    "snr_db": _r1(snr),
                    "snr10_db": _r1(sig.snr10),
                    "snr90_db": _r1(sig.snr90),
                    "muf_prob": _r1(muf_prob),
                    "muf_usage_pct": _r1(freq / muf_now * 100.0) if muf_now else None,
                    "mode": pred.get_mode_name(eng.path.dist),
                    "hops": int(pred.hop_count or 0),
                    "elevation_deg": _r1(math.degrees(float(pred.tx_elevation or 0.0))),
                    "power_dbw": _r1(sig.power_dbw),
                    "noise_dbw": _r1(getattr(pred, "noise_dbw", 0.0) or 0.0),
                    "service_prob": _r1(_clamp(float(getattr(pred, "service_prob", 0.0) or 0.0), 0, 1) * 100),
                    "status": _classify(rel, snr),
                })

            best = rows[best_idx] if best_idx >= 0 else None
            hourly.append({
                "hour": h,
                "utc": f"{h:02d}:00",
                "muf": _r2(cm.muf) if cm else None,
                "fot": _r2(cm.fot) if cm else None,
                "hpf": _r2(cm.hpf) if cm else None,
                "layer": getattr(cm, "layer", None) if cm else None,
                "takeoff_angle_deg": _r1(math.degrees(cm.angle)) if cm and cm.angle else None,
                "muf_layers": muf_info,
                "luf_mhz": _r2(luf) if luf else None,
                "best_band": best["band"] if best else None,
                "best_freq": best["freq"] if best else None,
                "best_reliability": best["reliability"] if best else None,
                "bands": rows,
            })

        dist_km = _r1(eng.path.dist * 6370.0)
        az_tr = _r1(math.degrees(eng.path.azim_tr))
        az_rt = None
        if getattr(eng.path, "azim_rt", None) is not None:
            az_rt = _r1(math.degrees(eng.path.azim_rt))

    mid_lat, mid_lon = _midpoint(lat1, lon1, lat2, lon2)
    return {
        "generated": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "model": MODEL_INFO,
        "inputs": {
            "tx": {"lat": lat1, "lon": lon1, "name": tx.get("name") or ""},
            "rx": {"lat": lat2, "lon": lon2, "name": rx.get("name") or ""},
            "month": month,
            "ssn": _r1(ssn),
            "power_w": power_w,
            "snr_req_db": snr_req,
            "rel_req": rel_req,
            "min_angle_deg": min_angle,
            "long_path": long_path,
            "hours": hours,
            "freqs": freqs,
        },
        "weather": {
            "sfi": weather.get("sfi"),
            "ssn": weather.get("ssn"),
            "kp": weather.get("kp"),
            "a_index": weather.get("a_index"),
            "source": weather.get("source"),
            "fetched_at": weather.get("fetched_at"),
            "stale": weather.get("stale", False),
        },
        "path": {
            "distance_km": dist_km,
            "azimuth_tx_deg": az_tr,
            "azimuth_rx_deg": az_rt,
            "midpoint": {"lat": _r3(mid_lat), "lon": _r3(mid_lon)},
            "long_path": long_path or dist_km > 7000,
        },
        "hours_data": hourly,
    }


# --------------------------------------------------------------------------- #
# HTTP
# --------------------------------------------------------------------------- #

class Handler(BaseHTTPRequestHandler):
    server_version = "HamaProp/1.0"

    def log_message(self, fmt: str, *args) -> None:  # 精简访问日志
        sys_stderr = __import__("sys").stderr
        print(f"[http] {self.address_string()} {fmt % args}", file=sys_stderr, flush=True)

    def _send_json(self, code: int, payload: dict) -> None:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Methods", "GET,POST,OPTIONS")
        self.send_header("Access-Control-Allow-Headers", "Content-Type")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_OPTIONS(self) -> None:
        self.send_response(204)
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Methods", "GET,POST,OPTIONS")
        self.send_header("Access-Control-Allow-Headers", "Content-Type")
        self.end_headers()

    def do_GET(self) -> None:
        path = self.path.split("?", 1)[0]
        try:
            if path in ("/api/health", "/health"):
                self._send_json(200, {"ok": True, "service": "propagation",
                                      "time": datetime.now(timezone.utc).isoformat()})
            elif path in ("/api/weather", "/weather"):
                self._send_json(200, {"ok": True, "weather": current_weather()})
            elif path in ("/api/meta", "/meta"):
                self._send_json(200, {
                    "ok": True,
                    "bands": [{"band": name, "freq_mhz": freq} for name, freq in BANDS],
                    "model": MODEL_INFO,
                    "defaults": {
                        "power_w": 100, "snr_req_db": 10, "rel_req": 0.9,
                        "min_angle_deg": 3, "ssn": DEFAULT_SSN,
                        "month": datetime.now(timezone.utc).month,
                    },
                })
            else:
                self._send_json(404, {"ok": False, "error": "not found"})
        except Exception as exc:
            traceback.print_exc()
            self._send_json(500, {"ok": False, "error": str(exc)})

    def do_POST(self) -> None:
        path = self.path.split("?", 1)[0]
        if path not in ("/api/predict", "/predict"):
            self._send_json(404, {"ok": False, "error": "not found"})
            return
        try:
            length = int(self.headers.get("Content-Length") or 0)
            if length <= 0 or length > 131072:
                raise ValueError("请求体长度非法")
            raw = self.rfile.read(length)
            req = json.loads(raw.decode("utf-8"))
            data = run_predict(req)
            self._send_json(200, {"ok": True, "data": data})
        except (ValueError, json.JSONDecodeError) as exc:
            self._send_json(400, {"ok": False, "error": str(exc)})
        except Exception as exc:
            traceback.print_exc()
            self._send_json(500, {"ok": False, "error": f"引擎错误: {exc!r}"})


def main() -> None:
    host = os.environ.get("PROP_HOST", "127.0.0.1")
    port = int(os.environ.get("PROP_PORT", "8792"))
    threading.Thread(target=weather_loop, daemon=True).start()
    httpd = ThreadingHTTPServer((host, port), Handler)
    print(f"[propagation] listening on http://{host}:{port} "
          f"({MODEL_INFO['engine']} {MODEL_INFO['version']})", flush=True)
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
