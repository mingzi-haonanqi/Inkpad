"""CanvasCore 算法层单元测试（自测脚本）。

跑通 contract-cases/canvas_core_cases.json 定义的用例，
并做额外的属性断言。运行：python -m reference.canvas_core.test_core
"""
from __future__ import annotations

import json
import os
import sys

from .point import Point, pack, unpack
from .sampling import predict_next
from .smoothing import smooth
from .simplify import simplify
from .width import width_at, widths_for_stroke, stroke_width_mm, transform_width, simulated_pressure_from_velocity
from .merger import InputSampler
from .device import DeviceParamsTable
from .viewport import PageMetrics, Viewport
from .bounds import ContentBounds, export_crop
from .brush import (
    Tool, brush_spec, blend_mode_for, is_light_color,
    stroke_widths, is_ink, fade_out_ms, laser_alpha,
)
from .eraser import (
    eraser_radius_pt, clamp_radius_pt, StrokeIndex,
    hit_single, hit_region, hit_all, Stroke,
)
from .undo import (
    OpKind, UndoRedoCluster, PageUndoManager,
    is_undo_tap, is_redo_tap, MAX_OPS_PER_PAGE,
)
from .palm import (
    PalmMode, PalmRejector, RawTouch,
    is_palm_area, suspicious_timing,
    PALM_AREA_CM2, PEN_PRECEDE_MS, LONG_PRESS_MS, MIS_CLEAN_WINDOW_MS,
)
from .paper import (
    PaperTemplate, paper_spec, has_lines, is_dotted, is_grid,
)
from .pdfbg import (
    render_resolution, needs_hi_res, hi_res_region,
    align_page_origin, BackgroundCache,
)
from .insert import (
    font_size_to_points, text_block_rect, screen_to_page_anchor, is_background_kind,
)
from .library import (
    reorder_sort_index, fallback_title, within_soft_delete,
    should_generate_thumbnail, is_drag_sort,
)
from .storage import (
    chunk_count as storage_chunk_count,
    transfer_chunk_count as storage_transfer_chunk_count,
    base_etag as storage_base_etag,
    encode_stroke, decode_stroke, sha256_hex, chunk_strokes,
)
from .backup import (
    decide_restore, ConflictPolicy, check_format_version, check_sha256,
    check_content_count, check_space,
)
from .search import (
    recognized_score, below_threshold, is_low_confidence,
)
from .export import (
    mm_to_points, export_pixel_size, share_pixel_size,
)
from .layout import (
    layout_selection, layout_undo_target, _cluster_lines,
)
from .convert import (
    ConvertScope, StrokeRecognition, decide_convert,
    is_low_confidence as convert_is_low_confidence,
    should_participate, classify_scope,
)
from .graph import (
    parse_expression, evaluate, sample_function,
    detect_only, detect_and_generate,
)
from .shape import (
    ShapeKind, classify_shape, generate_shape,
)
from .toolbar import (
    toolbar_icon_size, continuous_scale, reset_toolbar, step_toolbar,
    ToolbarPhase, ToolbarState,
)
from .adapt import (
    detect_form, is_split_view_degraded, adapt_spec, panel_height_limit,
    FormFactor, ToolbarDock, DrawerStyle,
)
from .designsystem import (
    contrast_ratio, ink_contrast_ok, tool_contrast_ok, accent_contrast_ok,
    paper_area_ok, DEFAULT_PALETTE, FULL_PALETTE,
)
from .settings import (
    StatusKind, status_message, is_modal, new_undo_bar, undo_bar_active,
)

_CASES_PATH = os.path.join(
    os.path.dirname(__file__), "..", "..", "contract-cases", "canvas_core_cases.json"
)


def _load_cases():
    with open(_CASES_PATH, encoding="utf-8") as f:
        return json.load(f)


def _pts(specs):
    return [Point(s["x"], s["y"], s.get("pressure", 100), s.get("dt_ms", 8)) for s in specs]


def _strokes(specs):
    """从用例 JSON 构造 Stroke 列表（橡皮擦用例用）。"""
    strokes = []
    for s in specs:
        pts = _pts(s["points"])
        st = Stroke(
            id=s["id"],
            tool="pen",
            color="#000000FF",
            base_width_mm=s["base_width_mm"],
            points=pts,
        )
        strokes.append(st)
    return strokes


def _strokes_from_storage(specs):
    """从 storage 用例 JSON 构造 Stroke 列表（保留 tool/color/created_at）。"""
    from .stroke import Stroke as _Stroke
    strokes = []
    for s in specs:
        pts = _pts(s["points"])
        st = _Stroke(
            id=s["id"],
            tool=s.get("tool", "pen"),
            color=s.get("color", "#000000FF"),
            base_width_mm=s.get("base_width_mm", 1.0),
            points=pts,
            created_at=s.get("created_at", 0),
        )
        strokes.append(st)
    return strokes


def _run():
    data = _load_cases()
    cases = data["cases"]
    passed = 0
    failed = 0

    for c in cases:
        alg = c["algorithm"]
        try:
            if alg == "sampling.predict_next":
                pts = _pts(c["input_points"])
                out = predict_next(pts, c.get("frames", 1))
                assert out is not None
                tol = c.get("tolerance", 0)
                assert abs(out.x - c["expected"]["x"]) <= tol, f"x={out.x} 期望 {c['expected']['x']}"
                assert abs(out.y - c["expected"]["y"]) <= tol, f"y={out.y} 期望 {c['expected']['y']}"
            elif alg == "simplify.simplify":
                pts = _pts(c["input_points"])
                out = simplify(pts, c["epsilon"])
                kept = [pts.index(p) for p in out]
                assert kept == c["expected_kept_indices"], f"kept={kept}"
            elif alg == "width.width_at":
                for wc in c["cases"]:
                    w = width_at(c["base"], wc["pressure"])
                    assert abs(w - wc["expected"]) < 1e-9, f"width={w} 期望 {wc['expected']}"
            elif alg == "smoothing.smooth":
                pts = _pts(c["input_points"])
                out = smooth(pts)
                assert out[0].x == c["expected_first"]["x"]
                assert out[0].y == c["expected_first"]["y"]
                assert out[-1].x == c["expected_last"]["x"]
                assert out[-1].y == c["expected_last"]["y"]
            elif alg == "merger.flush":
                pts = _pts(c["input_points"])
                sampler = InputSampler()
                for p in pts:
                    sampler.collect(p)
                out = sampler.flush()
                assert len(out) == c["expected_count"], f"count={len(out)}"
                assert out[0].x == c["expected_first"]["x"]
                assert out[-1].x == c["expected_last"]["x"]
            elif alg == "device.match":
                table = DeviceParamsTable()
                for dc in c["cases"]:
                    p = table.match(dc["device"])
                    assert p.prediction_frames == dc["expected_prediction_frames"], \
                        f"{dc['device']} frames={p.prediction_frames} 期望 {dc['expected_prediction_frames']}"
            elif alg == "smoothing.smooth_full":
                # 一致性基线：完整输出序列逐点比对，坐标偏差 ≤ tolerance
                pts = _pts(c["input_points"])
                out = smooth(pts)
                exp = c["expected_points"]
                tol = c.get("tolerance", 1)
                assert len(out) == len(exp), f"点数 {len(out)} != {len(exp)}"
                for i, (o, e) in enumerate(zip(out, exp)):
                    assert abs(o.x - e["x"]) <= tol, f"点[{i}] x={o.x} 期望 {e['x']} 偏差超 {tol}"
                    assert abs(o.y - e["y"]) <= tol, f"点[{i}] y={o.y} 期望 {e['y']} 偏差超 {tol}"
            elif alg == "width.widths_for_stroke":
                pts = _pts(c["input_points"])
                out = widths_for_stroke(c["base"], pts)
                exp = c["expected_widths"]
                tol_pct = c.get("tolerance_pct", 2.0)
                assert len(out) == len(exp), f"点数 {len(out)} != {len(exp)}"
                for i, (o, e) in enumerate(zip(out, exp)):
                    # 偏差按 base 归一化，百分比阈值
                    dev = abs(o - e) / c["base"] * 100.0
                    assert dev <= tol_pct, f"点[{i}] 宽={o:.6f} 期望 {e} 偏差 {dev:.2f}% 超 {tol_pct}%"
            elif alg == "viewport.roundtrip":
                vp = Viewport(scale=c["scale"], offset_x=c["offset_x"], offset_y=c["offset_y"])
                for sp in c["screen_points"]:
                    px, py = vp.screen_to_page(sp["sx"], sp["sy"])
                    sx2, sy2 = vp.page_to_screen(px, py)
                    err = max(abs(sx2 - sp["sx"]), abs(sy2 - sp["sy"]))
                    assert err <= 1.0 / vp.scale + 1e-9, f"往返误差 {err} 超阈值"
            elif alg == "viewport.zoom_anchor":
                vp = Viewport(scale=c["scale"], offset_x=c["offset_x"], offset_y=c["offset_y"])
                ax, ay = c["anchor"]["sx"], c["anchor"]["sy"]
                px0, py0 = vp.screen_to_page(ax, ay)
                vp2 = vp.zoom_at(c["factor"], ax, ay)
                px1, py1 = vp2.screen_to_page(ax, ay)
                assert px0 == px1 and py0 == py1, f"锚点漂移 ({px0},{py0})->({px1},{py1})"
            elif alg == "viewport.translate_roundtrip":
                vp = Viewport(scale=c["scale"], offset_x=0, offset_y=0)
                for _ in range(c["times"]):
                    vp = vp.translate(c["dx"], c["dy"])
                for _ in range(c["times"]):
                    vp = vp.translate(-c["dx"], -c["dy"])
                assert vp.offset_x == 0 and vp.offset_y == 0, f"offset 漂移 ({vp.offset_x},{vp.offset_y})"
            elif alg == "bounds.growth":
                cb = ContentBounds()
                for p in c["points"]:
                    cb.include(p["x"], p["y"])
                e = c["expected"]
                assert cb.min_x == e["min_x"] and cb.min_y == e["min_y"], "包围盒 min 不符"
                assert cb.max_x == e["max_x"] and cb.max_y == e["max_y"], "包围盒 max 不符"
                assert cb.width() == e["width"] and cb.height() == e["height"], "包围盒尺寸不符"
            elif alg == "bounds.export_crop":
                b = c["bounds"]
                cb = ContentBounds()
                cb.include(b["min_x"], b["min_y"])
                cb.include(b["max_x"], b["max_y"])
                crop = export_crop(cb, margin_px=c["margin"])
                assert crop is not None
                e = c["expected"]
                assert crop == (e["x"], e["y"], e["w"], e["h"]), f"crop={crop} 期望 {e}"
            elif alg == "metrics.mm_to_points":
                m = PageMetrics(width_mm=c["width_mm"], height_mm=c["height_mm"])
                e = c["expected"]
                assert m.width_points == e["width_points"], f"宽 {m.width_points} != {e['width_points']}"
                assert m.height_points == e["height_points"], f"高 {m.height_points} != {e['height_points']}"
            elif alg == "brush.spec":
                spec = brush_spec(Tool(c["tool"]))
                e = c["expected"]
                assert spec.pressure_sensitive == e["pressure_sensitive"], "pressure_sensitive 不符"
                assert spec.fixed_width == e["fixed_width"], "fixed_width 不符"
                assert spec.edge.value == e["edge"], f"edge={spec.edge.value} 期望 {e['edge']}"
                assert spec.blend.value == e["blend"], f"blend={spec.blend.value} 期望 {e['blend']}"
                if "grain_alpha" in e:
                    assert abs(spec.grain_alpha - e["grain_alpha"]) < 1e-9, "grain_alpha 不符"
                if "glow_radius" in e:
                    assert abs(spec.glow_radius - e["glow_radius"]) < 1e-9, "glow_radius 不符"
                if "wide_band" in e:
                    assert abs(spec.wide_band - e["wide_band"]) < 1e-9, "wide_band 不符"
                assert spec.inks == e["inks"], "inks 不符"
                if "fade_out_ms" in e:
                    assert spec.fade_out_ms == e["fade_out_ms"], "fade_out_ms 不符"
            elif alg == "brush.blend_mode":
                out = blend_mode_for(Tool(c["tool"]), c["color"])
                assert out.value == c["expected"], f"blend={out.value} 期望 {c['expected']}"
            elif alg == "brush.is_light":
                for lc in c["cases"]:
                    r = is_light_color(lc["color"])
                    assert r == lc["expected"], f"{lc['color']} is_light={r} 期望 {lc['expected']}"
            elif alg == "brush.stroke_widths":
                pts = _pts(c["input_points"])
                out = stroke_widths(Tool(c["tool"]), c["base"], pts)
                exp = c["expected_widths"]
                assert len(out) == len(exp), f"点数 {len(out)} != {len(exp)}"
                for i, (o, e) in enumerate(zip(out, exp)):
                    assert abs(o - e) < 1e-9, f"点[{i}] 宽={o} 期望 {e}"
            elif alg == "brush.laser_alpha":
                for lc in c["cases"]:
                    a = laser_alpha(lc["elapsed_ms"])
                    assert abs(a - lc["expected"]) < 1e-9, f"elapsed={lc['elapsed_ms']} alpha={a} 期望 {lc['expected']}"
            elif alg == "eraser.radius":
                for rc in c["cases"]:
                    r = eraser_radius_pt(rc["level"], rc.get("scale", 1.0))
                    assert abs(r - rc["expected"]) < 1e-9, f"level={rc['level']} r={r} 期望 {rc['expected']}"
            elif alg == "eraser.radius_clamp":
                for rc in c["cases"]:
                    r = clamp_radius_pt(rc["radius"])
                    assert abs(r - rc["expected"]) < 1e-9, f"radius={rc['radius']} r={r} 期望 {rc['expected']}"
            elif alg == "eraser.hit_single":
                strokes = _strokes(c["strokes"])
                out = hit_single(c["x"], c["y"], strokes, c["radius_pt"])
                if c["expected"] is None:
                    assert out is None, f"应无命中，实际 {out.id if out else None}"
                else:
                    assert out is not None, "应命中但返回 None"
                    assert out.id == c["expected"], f"命中 {out.id} 期望 {c['expected']}"
            elif alg == "eraser.hit_region":
                strokes = _strokes(c["strokes"])
                region = tuple(c["region"])
                out = hit_region(region, strokes)
                got = sorted(s.id for s in out)
                assert got == sorted(c["expected_ids"]), f"命中 {got} 期望 {c['expected_ids']}"
            elif alg == "eraser.hit_all":
                strokes = _strokes(c["strokes"])
                out = hit_all(strokes)
                got = sorted(s.id for s in out)
                assert got == sorted(c["expected_ids"]), f"命中 {got} 期望 {c['expected_ids']}"
            elif alg == "eraser.index":
                strokes = _strokes(c["strokes"])
                idx = StrokeIndex()
                idx.build(strokes)
                out = idx.candidates(c["x"], c["y"], c["radius_pt"])
                got = sorted(s.id for s in out)
                assert got == sorted(c["expected_contains"]), f"候选 {got} 期望 {c['expected_contains']}"
            elif alg == "width.stroke_width_mm":
                for wc in c["cases"]:
                    w = stroke_width_mm(wc["level"], wc.get("scale", 1.0))
                    assert abs(w - wc["expected"]) < 1e-9, f"level={wc['level']} w={w} 期望 {wc['expected']}"
            elif alg == "width.transform_width":
                for wc in c["cases"]:
                    w = transform_width(wc["width"], wc["scale_ratio"])
                    assert abs(w - wc["expected"]) < 1e-9, f"width={wc['width']} ratio={wc['scale_ratio']} w={w} 期望 {wc['expected']}"
            elif alg == "width.simulated_pressure":
                for wc in c["cases"]:
                    p = simulated_pressure_from_velocity(wc["dt_ms"])
                    assert abs(p - wc["expected"]) < 1e-9, f"dt={wc['dt_ms']} p={p} 期望 {wc['expected']}"
            elif alg == "undo.stack":
                cluster = UndoRedoCluster()
                for op in c["ops"]:
                    cluster.record(OpKind(op["kind"]), op["label"],
                                   op.get("before"), op.get("after"))
                e = c["expected"]
                assert cluster.can_undo == e["can_undo_after"], "can_undo 不符"
                op = cluster.undo()
                assert op is not None and op.label == e["undo_top_label"], f"undo 栈顶 {op.label if op else None} 期望 {e['undo_top_label']}"
                assert cluster.can_redo == e["can_redo_after_undo"], "can_redo 不符"
                op2 = cluster.redo()
                assert op2 is not None and op2.label == e["redo_top_label"], f"redo 栈顶 {op2.label if op2 else None} 期望 {e['redo_top_label']}"
            elif alg == "undo.depth":
                cluster = UndoRedoCluster()
                for i in range(c["n"]):
                    cluster.record(OpKind.ADD, f"op{i}")
                e = c["expected"]
                assert cluster.depth == e["depth_after"], f"深度 {cluster.depth} 期望 {e['depth_after']}"
                assert cluster.can_undo == e["can_undo"], "can_undo 不符"
                assert cluster.depth == MAX_OPS_PER_PAGE, "超限后应保持 200 条"
            elif alg == "undo.clear_redo":
                cluster = UndoRedoCluster()
                cluster.record(OpKind.ADD, "a")
                cluster.undo()
                assert cluster.can_redo is True, "undo 后应可 redo"
                cluster.record(OpKind.ADD, "b")  # 新操作清空 redo
                assert cluster.can_redo == c["expected"]["can_redo_after_newop"], "新操作后 redo 应清空"
            elif alg == "undo.gesture":
                for gc in c["cases"]:
                    u = is_undo_tap(gc["finger_count"], gc["interval_ms"], gc["distance_pt"])
                    r = is_redo_tap(gc["finger_count"], gc["interval_ms"], gc["distance_pt"])
                    if gc["expected"] == "undo":
                        assert u and not r, f"应判 undo，实际 undo={u} redo={r}"
                    elif gc["expected"] == "redo":
                        assert r and not u, f"应判 redo，实际 undo={u} redo={r}"
                    else:
                        assert not u and not r, f"应判 none，实际 undo={u} redo={r}"
            elif alg == "palm.is_palm_area":
                for pc in c["cases"]:
                    r = is_palm_area(pc["area_cm2"], pc["has_pressure"])
                    assert r == pc["expected"], f"area={pc['area_cm2']} has_pressure={pc['has_pressure']} 期望 {pc['expected']}"
            elif alg == "palm.suspicious_timing":
                for pc in c["cases"]:
                    r = suspicious_timing(pc["finger_t_ms"], pc["pen_down_t_ms"])
                    assert r == pc["expected"], f"finger={pc['finger_t_ms']} pen={pc['pen_down_t_ms']} 期望 {pc['expected']}"
            elif alg == "palm.hardware":
                for pc in c["cases"]:
                    rej = PalmRejector(PalmMode.ON)
                    if pc["pen_active"]:
                        rej.pen_down(100.0)
                    got = rej.accepts_finger_while_pen_active()
                    assert got == pc["expected_accept_finger"], f"pen_active={pc['pen_active']} 期望 {pc['expected_accept_finger']}"
            elif alg == "palm.classify":
                for pc in c["cases"]:
                    rej = PalmRejector(PalmMode.ON)
                    if pc["pen_active"]:
                        rej.pen_down(100.0)
                    t = RawTouch(0.0, 0.0, 0.0, pc["touch_type"],
                                 area_cm2=pc.get("area_cm2", 0.0),
                                 has_pressure=pc.get("has_pressure", False))
                    got = rej.classify(t)
                    assert got == pc["expected"], f"type={pc['touch_type']} 期望 {pc['expected']} 实际 {got}"
            elif alg == "palm.mode_off":
                for pc in c["cases"]:
                    mode = PalmMode.OFF if pc["mode"] == "off" else PalmMode.ON
                    rej = PalmRejector(mode)
                    rej.pen_down(pc["pen_down_t_ms"])
                    t = RawTouch(0.0, 0.0, pc["finger_t_ms"], "finger")
                    got = rej.is_suspicious_timing(t)
                    assert got == pc["expected_suspicious"], f"mode={pc['mode']} 期望 {pc['expected_suspicious']} 实际 {got}"
            elif alg == "palm.long_press":
                for pc in c["cases"]:
                    rej = PalmRejector(PalmMode.ON)
                    rej.single_finger_down(pc["down_t_ms"])
                    got = rej.should_clean_mistouches(pc["now_t_ms"])
                    assert got == pc["expected"], f"down={pc['down_t_ms']} now={pc['now_t_ms']} 期望 {pc['expected']}"
            elif alg == "paper.parse":
                for pc in c["cases"]:
                    t = PaperTemplate.parse(pc["value"])
                    assert t.name == pc["expected"], f"value={pc['value']} 期望 {pc['expected']} 实际 {t.name}"
            elif alg == "paper.spec":
                for pc in c["cases"]:
                    t = PaperTemplate.parse(pc["template"])
                    assert is_grid(t) == pc["expected_draw_vertical"], f"{pc['template']} 竖线"
                    assert is_dotted(t) == pc["expected_dotted"], f"{pc['template']} 点阵"
                    assert has_lines(t) == pc["expected_has_lines"], f"{pc['template']} 有线条"
            elif alg == "paper.spacing":
                for pc in c["cases"]:
                    t = PaperTemplate.parse(pc["template"])
                    assert abs(paper_spec(t).spacing_mm - pc["expected_spacing"]) < 1e-9, f"{pc['template']} 间距"
            elif alg == "pdfbg.resolution":
                for pc in c["cases"]:
                    w, h = render_resolution(pc["w_pt"], pc["h_pt"])
                    assert w == pc["expected_w"] and h == pc["expected_h"], \
                        f"{pc['w_pt']}x{pc['h_pt']} 期望 {pc['expected_w']}x{pc['expected_h']} 实际 {w}x{h}"
            elif alg == "pdfbg.needs_hi_res":
                for pc in c["cases"]:
                    assert needs_hi_res(pc["scale"]) == pc["expected"], f"scale={pc['scale']}"
            elif alg == "pdfbg.align":
                for pc in c["cases"]:
                    nx, ny = align_page_origin(pc["pdf_x"], pc["pdf_y"], pc["w"], pc["h"])
                    assert abs(nx - pc["expected_x"]) < 1e-9, f"x {nx} 期望 {pc['expected_x']}"
                    assert abs(ny - pc["expected_y"]) < 1e-9, f"y {ny} 期望 {pc['expected_y']}"
            elif alg == "pdfbg.hi_res_region":
                for pc in c["cases"]:
                    r = hi_res_region(pc["scale"], pc["page_w"], pc["page_h"],
                                      pc["vp_x"], pc["vp_y"], pc["screen_w"], pc["screen_h"])
                    if pc.get("expected") == "region":
                        assert r is not None, f"scale={pc['scale']} 应返回区域"
                        assert r.w == pc["expected_w"] and r.h == pc["expected_h"], \
                            f"区域 {r.w}x{r.h} 期望 {pc['expected_w']}x{pc['expected_h']}"
                    else:
                        assert r is None, f"scale={pc['scale']} 应返回 None，实际 {r}"
            elif alg == "pdfbg.cache_window":
                for pc in c["cases"]:
                    cache = BackgroundCache(current_page=pc["current"])
                    got = cache.window_pages(pc["total"])
                    assert got == pc["expected"], f"current={pc['current']} total={pc['total']} 期望 {pc['expected']} 实际 {got}"
            elif alg == "insert.font_size":
                for pc in c["cases"]:
                    got = font_size_to_points(pc["font_size_mm"])
                    assert got == pc["expected"], f"{pc['font_size_mm']}mm 期望 {pc['expected']} 实际 {got}"
            elif alg == "insert.text_block_rect":
                for pc in c["cases"]:
                    r = text_block_rect(pc["x"], pc["y"], pc["text"], pc["font_size_mm"])
                    assert r.w == pc["expected_w"], f"宽 {r.w} 期望 {pc['expected_w']}"
                    assert r.h == pc["expected_h"], f"高 {r.h} 期望 {pc['expected_h']}"
            elif alg == "insert.screen_to_page_anchor":
                for pc in c["cases"]:
                    px, py = screen_to_page_anchor(pc["sx"], pc["sy"], pc["scale"], pc["offset_x"], pc["offset_y"])
                    assert [px, py] == pc["expected"], f"锚点 [{px},{py}] 期望 {pc['expected']}"
            elif alg == "insert.is_background_kind":
                for pc in c["cases"]:
                    assert is_background_kind(pc["kind"]) == pc["expected"], f"kind={pc['kind']}"
            elif alg == "library.reorder":
                for pc in c["cases"]:
                    got = reorder_sort_index(pc["ordered_ids"])
                    assert got == pc["expected"], f"重排 {pc['ordered_ids']} 期望 {pc['expected']} 实际 {got}"
            elif alg == "library.fallback_title":
                for pc in c["cases"]:
                    assert fallback_title(pc["title"]) == pc["expected"], f"title={pc['title']!r}"
            elif alg == "library.soft_delete":
                for pc in c["cases"]:
                    assert within_soft_delete(pc["days"]) == pc["expected"], f"days={pc['days']}"
            elif alg == "library.thumbnail":
                for pc in c["cases"]:
                    assert should_generate_thumbnail(pc["elapsed_ms"]) == pc["expected"], f"elapsed={pc['elapsed_ms']}"
            elif alg == "library.drag":
                for pc in c["cases"]:
                    assert is_drag_sort(pc["long_press_ms"]) == pc["expected"], f"long_press={pc['long_press_ms']}"
            elif alg == "storage.chunk_count":
                for pc in c["cases"]:
                    got = storage_chunk_count(pc["stroke_count"])
                    assert got == pc["expected"], f"stroke_count={pc['stroke_count']} 期望 {pc['expected']} 实际 {got}"
            elif alg == "storage.transfer_chunk_count":
                for pc in c["cases"]:
                    got = storage_transfer_chunk_count(pc["stroke_count"])
                    assert got == pc["expected"], f"stroke_count={pc['stroke_count']} 期望 {pc['expected']} 实际 {got}"
            elif alg == "storage.base_etag":
                got = storage_base_etag(c["etags"])
                assert got == c["expected"], f"base_etag={got} 期望 {c['expected']}"
            elif alg == "storage.etag_anchor":
                strokes = _strokes_from_storage(c["strokes"])
                data = b"".join(encode_stroke(s) for s in strokes)
                got = sha256_hex(data)
                assert got == c["expected_etag"], f"etag={got} 期望 {c['expected_etag']}"
                # 往返一致性：编码后再解码应还原笔迹
                for s in strokes:
                    rt = decode_stroke(encode_stroke(s))
                    assert rt.id == s.id and rt.points == s.points, f"笔迹 {s.id} 往返不一致"
            elif alg == "backup.decide_restore":
                for pc in c["cases"]:
                    d = decide_restore(pc["local_etag"], pc["incoming_etag"],
                                       ConflictPolicy(pc["policy"]))
                    assert d.action == pc["expected_action"], f"action={d.action} 期望 {pc['expected_action']}"
                    assert d.title_suffix == pc["expected_suffix"], f"suffix={d.title_suffix}"
            elif alg == "backup.check_format_version":
                for pc in c["cases"]:
                    r = check_format_version(pc["incoming"], pc["supported"])
                    assert r.ok == pc["expected_ok"], f"incoming={pc['incoming']} ok={r.ok}"
                    if not pc["expected_ok"]:
                        assert r.error == pc["expected_error"], f"error={r.error}"
            elif alg == "backup.check_sha256":
                for pc in c["cases"]:
                    r = check_sha256(pc["actual"], pc["expected"])
                    assert r.ok == pc["expected_ok"], f"actual={pc['actual']} ok={r.ok}"
                    if not pc["expected_ok"]:
                        assert r.error == pc["expected_error"], f"error={r.error}"
            elif alg == "backup.check_content_count":
                for pc in c["cases"]:
                    r = check_content_count(pc["mp"], pc["ap"], pc["mc"], pc["ac"])
                    assert r.ok == pc["expected_ok"], f"ok={r.ok} 期望 {pc['expected_ok']}"
            elif alg == "backup.check_space":
                for pc in c["cases"]:
                    r = check_space(pc["estimated"], pc["available"])
                    assert r.ok == pc["expected_ok"], f"ok={r.ok} 期望 {pc['expected_ok']}"
            elif alg == "search.recognized_score":
                hi = recognized_score(c["cases"][0]["bm25"], c["cases"][0]["confidence"])
                lo = recognized_score(c["cases"][1]["bm25"], c["cases"][1]["confidence"])
                assert hi > lo, "高置信度评分应大于低置信度"
            elif alg == "search.below_threshold":
                for pc in c["cases"]:
                    assert below_threshold(pc["confidence"]) == pc["expected"], f"conf={pc['confidence']}"
            elif alg == "search.is_low_confidence":
                for pc in c["cases"]:
                    assert is_low_confidence(pc["confidence"]) == pc["expected"], f"conf={pc['confidence']}"
            elif alg == "export.mm_to_points":
                for pc in c["cases"]:
                    got = mm_to_points(pc["mm"])
                    assert abs(got - pc["expected"]) < 1e-9, f"mm={pc['mm']} got={got}"
            elif alg == "export.pixel_size":
                for pc in c["cases"]:
                    w, h = export_pixel_size(pc["width_mm"], pc["height_mm"], pc["dpi"])
                    assert w == pc["expected_w"], f"宽 {w} 期望 {pc['expected_w']}"
                    assert h == pc["expected_h"], f"高 {h} 期望 {pc['expected_h']}"
            elif alg == "export.share_size":
                for pc in c["cases"]:
                    w, h = share_pixel_size(pc["screen_w"], pc["screen_h"], pc["scale"])
                    assert w == pc["expected_w"], f"宽 {w} 期望 {pc['expected_w']}"
                    assert h == pc["expected_h"], f"高 {h} 期望 {pc['expected_h']}"
            elif alg == "layout.cluster":
                strokes = _strokes_from_storage(c["strokes"])
                pts = [p for s in strokes for p in s.points]
                lines = _cluster_lines(pts, c["band"])
                assert len(lines) == c["expected_line_count"], \
                    f"行数 {len(lines)} 期望 {c['expected_line_count']}"
            elif alg == "layout.reorder":
                strokes = _strokes_from_storage(c["strokes"])
                r = layout_selection(strokes, band=c["band"], indent_first=c["indent_first"])
                exp = c["expected"]
                assert set(r.mapping.keys()) == set(exp.keys()), "笔迹 id 集合不符"
                for sid, epts in exp.items():
                    got = [(p.x, p.y) for p in r.mapping[sid]]
                    assert got == [tuple(e) for e in epts], f"{sid} 重排 {got} 期望 {epts}"
            elif alg == "layout.undo":
                strokes = _strokes_from_storage(c["strokes"])
                undo = layout_undo_target(strokes)
                assert sorted(undo.keys()) == sorted(c["expected_ids"]), "还原映射 id 不符"
                # 还原映射应为原始坐标
                for s in strokes:
                    assert undo[s.id] == s.points, f"{s.id} 还原映射非原坐标"
            elif alg == "convert.low_confidence":
                for pc in c["cases"]:
                    assert convert_is_low_confidence(pc["confidence"]) == pc["expected"], \
                        f"conf={pc['confidence']}"
            elif alg == "convert.scope":
                for pc in c["cases"]:
                    rec = StrokeRecognition(
                        stroke_id="x",
                        scope=classify_scope(pc["scope"]),
                        confidence=pc["confidence"],
                    )
                    assert should_participate(rec) == pc["expected_participate"], \
                        f"scope={pc['scope']} conf={pc['confidence']}"
            elif alg == "convert.decide":
                for pc in c["cases"]:
                    recs = [StrokeRecognition(
                        stroke_id=r["id"],
                        scope=classify_scope(r["scope"]),
                        confidence=r["confidence"],
                    ) for r in pc["recognitions"]]
                    d = decide_convert(recs)
                    assert d.convertible == pc["expected_convertible"], \
                        f"convertible={d.convertible} 期望 {pc['expected_convertible']}"
                    assert d.hint == pc["expected_hint"], f"hint={d.hint} 期望 {pc['expected_hint']}"
            elif alg == "graph.evaluate":
                for pc in c["cases"]:
                    r = parse_expression(pc["expression"])
                    assert r.ok, f"解析失败: {r.error}"
                    got = evaluate(r.root, pc["x"])
                    assert abs(got - pc["expected"]) < 1e-9, \
                        f"{pc['expression']} @ {pc['x']} = {got} 期望 {pc['expected']}"
            elif alg == "graph.sample":
                r = parse_expression(c["expression"])
                assert r.ok, f"解析失败: {r.error}"
                g = sample_function(r.root, c["x_min"], c["x_max"], c["samples"])
                exp = c["expected_ys"]
                assert len(g.ys) == len(exp), f"采样点 {len(g.ys)} != {len(exp)}"
                for i, (o, e) in enumerate(zip(g.ys, exp)):
                    assert abs(o - e) < 1e-9, f"ys[{i}]={o} 期望 {e}"
            elif alg == "graph.detect":
                for pc in c["cases"]:
                    cand = detect_only(pc["confidence"])
                    assert cand.is_function == pc["expected_is_function"], \
                        f"conf={pc['confidence']} is_function={cand.is_function}"
            elif alg == "graph.generate":
                for pc in c["cases"]:
                    g = detect_and_generate(pc["expression"], pc["confidence"])
                    assert g.ok == pc["expected_ok"], \
                        f"expr={pc['expression']} conf={pc['confidence']} ok={g.ok}"
                    if pc["expected_ok"]:
                        assert len(g.xs) == pc["expected_samples"], \
                            f"采样数 {len(g.xs)} 期望 {pc['expected_samples']}"
            elif alg == "shape.classify":
                if c["points"] is not None:
                    pts = [Point(p["x"], p["y"], 255, 8) for p in c["points"]]
                elif "circle_spec" in c:
                    import math as _m
                    sp = c["circle_spec"]
                    pts = [Point(
                        int(sp["cx"] + sp["r"] * _m.cos(t * 2 * _m.pi / sp["n"])),
                        int(sp["cy"] + sp["r"] * _m.sin(t * 2 * _m.pi / sp["n"])),
                        255, 8) for t in range(sp["n"] + 1)]
                elif "parabola_spec" in c:
                    sp = c["parabola_spec"]
                    pts = [Point(int(x), int(sp["a"] * x * x), 255, 8)
                           for x in range(sp["x_min"], sp["x_max"] + 1)]
                else:
                    pts = []
                r = classify_shape(pts)
                assert r.ok, f"应识别成功，实际失败"
                assert r.params.kind.value == c["expected_kind"], \
                    f"kind={r.params.kind.value} 期望 {c['expected_kind']}"
            elif alg == "shape.generate":
                pts = [Point(0, 0, 255, 8), Point(10, 10, 255, 8), Point(20, 0, 255, 8)]
                r = generate_shape(pts, c["confidence"])
                assert r.ok == c["expected_ok"], f"ok={r.ok} 期望 {c['expected_ok']}"
            elif alg == "toolbar.icon_size":
                for pc in c["cases"]:
                    assert toolbar_icon_size(pc["size"]) == pc["expected"], \
                        f"size={pc['size']} -> {toolbar_icon_size(pc['size'])}"
            elif alg == "toolbar.continuous_scale":
                for pc in c["cases"]:
                    got = continuous_scale(pc["scale"])
                    assert abs(got - pc["expected"]) < 1e-9, \
                        f"scale={pc['scale']} -> {got} 期望 {pc['expected']}"
            elif alg == "toolbar.autohide":
                for tc in c["cases"]:
                    s = reset_toolbar()
                    for step in tc["steps"]:
                        s = step_toolbar(s, step["dt"], panel_open=step.get("panel", False),
                                         pen_down=step.get("pen", False))
                    if "expected_phase" in tc["steps"][-1]:
                        assert s.phase.value == tc["steps"][-1]["expected_phase"], \
                            f"phase={s.phase.value}"
            elif alg == "toolbar.autohide_edge":
                for pc in c["cases"]:
                    s = reset_toolbar()
                    s = step_toolbar(s, 8000, panel_open=pc["panel"],
                                     pen_down=False,
                                     auto_hide=pc.get("auto_hide", True))
                    assert s.phase.value == pc["expected_phase"], f"phase={s.phase.value}"
                    assert abs(s.opacity - pc["expected_opacity"]) < 1e-9, f"opacity={s.opacity}"
            elif alg == "adapt.detect":
                for pc in c["cases"]:
                    assert detect_form(pc["w"], pc["h"]).value == pc["expected"], \
                        f"w={pc['w']},h={pc['h']}"
            elif alg == "adapt.split_view":
                for pc in c["cases"]:
                    assert is_split_view_degraded(pc["w"], pc["h"]) == pc["expected"], \
                        f"w={pc['w']},h={pc['h']}"
            elif alg == "adapt.spec":
                for pc in c["cases"]:
                    sp = adapt_spec(pc["w"], pc["h"])
                    assert sp.toolbar_dock.value == pc["expected_dock"], f"dock={sp.toolbar_dock}"
                    assert sp.drawer.value == pc["expected_drawer"], f"drawer={sp.drawer}"
                    assert sp.thumbnail_strip == pc["expected_strip"], f"strip={sp.thumbnail_strip}"
                    assert abs(sp.panel_height_ratio - pc["expected_ratio"]) < 1e-9, \
                        f"ratio={sp.panel_height_ratio}"
            elif alg == "adapt.panel_height":
                for pc in c["cases"]:
                    form = FormFactor(pc["form"])
                    got = panel_height_limit(pc["h"], form)
                    assert abs(got - pc["expected"]) < 1e-9, f"{got} 期望 {pc['expected']}"
            elif alg == "designsystem.contrast":
                for pc in c["cases"]:
                    check = pc["check"]
                    if check == "ink":
                        got = ink_contrast_ok(pc["fg"], pc["bg"])
                    elif check == "tool":
                        got = tool_contrast_ok(pc["fg"], pc["bg"])
                    else:
                        got = accent_contrast_ok(pc["fg"], pc["bg"])
                    assert got == pc["expected"], f"{pc['fg']}/{pc['bg']} {check}"
            elif alg == "designsystem.contrast_value":
                for pc in c["cases"]:
                    got = contrast_ratio(pc["fg"], pc["bg"])
                    assert abs(got - pc["expected"]) < 0.001, \
                        f"{pc['fg']}/{pc['bg']} = {got:.3f} 期望 {pc['expected']}"
            elif alg == "designsystem.palette":
                for pc in c["cases"]:
                    assert len(DEFAULT_PALETTE) == pc["expected_default"]
                    assert len(FULL_PALETTE) == pc["expected_full"]
            elif alg == "settings.status":
                for pc in c["cases"]:
                    kind = StatusKind(pc["kind"])
                    m = status_message(kind, pending_pages=pc.get("pending", 0),
                                       days_ago=pc.get("days", 0))
                    assert m.text == pc["expected_text"], f"{m.text!r} 期望 {pc['expected_text']!r}"
            elif alg == "settings.modal":
                for pc in c["cases"]:
                    assert is_modal(StatusKind(pc["kind"])) == pc["expected"], \
                        f"kind={pc['kind']}"
            elif alg == "settings.undo_bar":
                for pc in c["cases"]:
                    b = new_undo_bar().tick(pc["dt"])
                    assert b.remaining_ms == pc["expected_remaining"], f"remaining={b.remaining_ms}"
                    assert undo_bar_active(b) == pc["expected_active"], f"active={b.active}"
            else:
                raise AssertionError(f"未知算法 {alg}")
            passed += 1
            print(f"  PASS  [{c['id']}] {c['name']}")
        except AssertionError as e:
            failed += 1
            print(f"  FAIL  [{c['id']}] {c['name']} -> {e}")

    # 额外属性断言
    print("\n--- 额外属性断言 ---")
    # PointBuffer 往返
    orig = [Point(100, 200, 255, 8), Point(101, 201, 0, 9)]
    buf = pack(orig)
    rt = unpack(buf)
    assert rt == orig, "PointBuffer 往返不一致"
    assert len(buf) == 16, "每点 8 字节"
    print("  PASS  PointBuffer 8 字节对齐往返一致")

    # 笔宽收笔衰减
    pts = [Point(0, 0, 255, 8)] * 5
    w = widths_for_stroke(2.0, pts)
    assert w[-1] == pytest_approx(0.30 * 2.0), f"收笔末点应衰减至 30%，实际 {w[-1]}"
    assert w[0] == pytest_approx(0.5 * 2.0), f"起笔首点应从 50% 渐入，实际 {w[0]}"
    print("  PASS  笔宽起笔 50% 渐入 / 收笔 30% 衰减")

    print(f"\n结果：{passed} 通过，{failed} 失败（不含额外断言）")
    if failed:
        sys.exit(1)


def pytest_approx(v):
    """兼容无 pytest 环境的近似比较包装。"""
    return _Approx(v)


class _Approx:
    def __init__(self, v):
        self.v = v
        self.tol = 1e-6

    def __eq__(self, other):
        return abs(other - self.v) < self.tol


if __name__ == "__main__":
    _run()
