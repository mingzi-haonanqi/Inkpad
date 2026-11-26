"""设备参数表（前端 6.7）。

随包内置 JSON，按机型标识匹配，未命中时用默认档。
字段：smoothing / predictionFrames / widthScale / eraserRadiusScale / palmAreaThreshold。

predictionFrames：60Hz 屏取 1，120Hz 屏取 1–2（M0-2）。
"""
from __future__ import annotations

import json
import os
from dataclasses import dataclass
from typing import Dict, Optional

# 内置设备参数表 JSON 的相对路径（相对本文件）
_DEFAULTS_PATH = os.path.join(
    os.path.dirname(__file__), "..", "..", "contract-cases", "device_params.json"
)


@dataclass(frozen=True)
class DeviceParams:
    smoothing: tuple          # (minCutoff, beta, dCutoff)
    prediction_frames: int    # 预测帧数（1 或 2）
    width_scale: float
    eraser_radius_scale: float
    palm_area_threshold: float  # cm²

    @staticmethod
    def default() -> "DeviceParams":
        return DeviceParams(
            smoothing=(1.0, 0.007, 1.0),
            prediction_frames=1,
            width_scale=1.0,
            eraser_radius_scale=1.0,
            palm_area_threshold=1.2,
        )


class DeviceParamsTable:
    """按机型标识匹配设备参数；未命中回落到默认档。"""

    def __init__(self, data: Optional[Dict] = None) -> None:
        self._data = data if data is not None else _load_builtin()
        self._default = _parse_entry(self._data.get("_default", {}))

    def match(self, device_id: str) -> DeviceParams:
        """按机型标识匹配。支持精确 key 与通配（前缀匹配）。"""
        entries = self._data.get("devices", {})
        # 精确匹配优先
        if device_id in entries:
            return _parse_entry(entries[device_id], fallback=self._default)
        # 前缀匹配（如 "iPhone14,2" 命中 "iPhone14" 通配）
        for key, val in entries.items():
            if key.endswith("*") and device_id.startswith(key[:-1]):
                return _parse_entry(val, fallback=self._default)
        return self._default


def _parse_entry(entry: Dict, fallback: Optional[DeviceParams] = None) -> DeviceParams:
    fb = fallback or DeviceParams.default()
    smoothing = entry.get("smoothing", {})
    return DeviceParams(
        smoothing=(
            smoothing.get("minCutoff", fb.smoothing[0]),
            smoothing.get("beta", fb.smoothing[1]),
            smoothing.get("dCutoff", fb.smoothing[2]),
        ),
        prediction_frames=entry.get("predictionFrames", fb.prediction_frames),
        width_scale=entry.get("widthScale", fb.width_scale),
        eraser_radius_scale=entry.get("eraserRadiusScale", fb.eraser_radius_scale),
        palm_area_threshold=entry.get("palmAreaThreshold", fb.palm_area_threshold),
    )


def _load_builtin() -> Dict:
    with open(_DEFAULTS_PATH, encoding="utf-8") as f:
        return json.load(f)
