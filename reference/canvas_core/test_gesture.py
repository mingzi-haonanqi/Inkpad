"""手势判定状态机单元测试（M1-1b）。

验证前端文档 5.4 的手势判定规则与阈值，以及与防误触（5.3）的联动。
"""
from .gesture import (
    Gesture, GestureRecognizer, TouchPoint, TouchType,
    classify_touch, is_draw, is_pan, is_zoom, is_overview,
    is_reset_double_tap, two_finger_center, two_finger_span,
    PAN_DISTANCE_PT, ZOOM_RATIO_CHANGE, DOUBLE_TAP_MS, OVERVIEW_SCALE,
)


def _touch(x, y, t, tt=TouchType.FINGER):
    return TouchPoint(x, y, t, tt)


def test_classify_palm():
    """手掌：面积>1.2cm² 且无压感 → PALM（丢弃）。"""
    assert classify_touch(TouchType.FINGER, area_cm2=1.5, has_pressure=False) == TouchType.PALM
    assert classify_touch(TouchType.FINGER, area_cm2=1.0, has_pressure=False) == TouchType.FINGER
    assert classify_touch(TouchType.FINGER, area_cm2=1.5, has_pressure=True) == TouchType.FINGER
    assert classify_touch(TouchType.PEN) == TouchType.PEN


def test_draw_only_pen():
    """单指：笔→书写，手指→非书写非导航。"""
    assert is_draw(TouchType.PEN) is True
    assert is_draw(TouchType.FINGER) is False


def test_zoom_ratio_threshold():
    """缩放：间距比例变化 > 3% 触发。"""
    assert is_zoom(1.0) is False
    assert is_zoom(1.02) is False          # 2% 未超 3%
    assert is_zoom(1.05) is True           # 5% 超 3%
    assert is_zoom(0.96) is True           # 缩小 4% 超 3%


def test_pan_distance_threshold():
    """平移：双指中心位移 > 8pt 触发。"""
    assert is_pan(1, 20.0, 0.0) is False   # 单指不触发
    assert is_pan(2, 5.0, 0.0) is False    # 5pt 未超 8pt
    assert is_pan(2, 9.0, 0.0) is True     # 9pt 超 8pt


def test_overview_threshold():
    """总览：松手时 scale < 0.6。"""
    assert is_overview(0.5) is True
    assert is_overview(0.6) is False
    assert is_overview(1.0) is False


def test_reset_double_tap():
    """双击复位：间隔 < 300ms。"""
    assert is_reset_double_tap(200.0) is True
    assert is_reset_double_tap(300.0) is False
    assert is_reset_double_tap(500.0) is False


def test_recognizer_draw_lock():
    """书写与手势互斥：笔落下后锁死为书写，手指不再触发导航。"""
    r = GestureRecognizer()
    g1 = r.begin(_touch(10, 10, 0, TouchType.PEN))
    assert g1 == Gesture.DRAW
    # 后续手指移动不改判
    g2 = r.update([_touch(12, 12, 10, TouchType.FINGER),
                   _touch(20, 20, 10, TouchType.FINGER)])
    assert g2 is None
    assert r.gesture == Gesture.DRAW


def test_recognizer_zoom_then_overview():
    """双指捏合 → 缩放；松手时 scale<0.6 → 总览。"""
    r = GestureRecognizer()
    r.begin(_touch(0, 0, 0))
    r.begin(_touch(100, 0, 0))
    # 间距从 100 变到 50，比例 0.5，变化 50% > 3% → 缩放
    g = r.update([_touch(0, 0, 10), _touch(50, 0, 10)])
    assert g == Gesture.ZOOM
    # 松手，scale 0.5 < 0.6 → 总览
    g2 = r.end(_touch(0, 0, 20), scale=0.5)
    assert g2 == Gesture.OVERVIEW


def test_recognizer_pan():
    """双指同向移动中心 > 8pt → 平移。"""
    r = GestureRecognizer()
    r.begin(_touch(0, 0, 0))
    r.begin(_touch(100, 0, 0))
    # 双指整体右移 20pt（间距不变），中心位移 20pt > 8pt → 平移
    g = r.update([_touch(20, 0, 10), _touch(120, 0, 10)])
    assert g == Gesture.PAN


def test_recognizer_double_tap_reset():
    """双击间隔 < 300ms → 复位 100%。"""
    r = GestureRecognizer()
    assert r.tap(1000.0) is None
    assert r.tap(1200.0) == Gesture.RESET_100   # 200ms < 300ms


def test_two_finger_helpers():
    """双指中心与间距计算。"""
    pts = [_touch(0, 0, 0), _touch(100, 0, 0)]
    assert two_finger_center(pts) == (50.0, 0.0)
    assert two_finger_span(pts) == 100.0


if __name__ == "__main__":
    tests = [v for k, v in sorted(globals().items()) if k.startswith("test_")]
    passed = 0
    for t in tests:
        t()
        print(f"  PASS  {t.__name__}")
        passed += 1
    print(f"\n结果：{passed} 通过，0 失败")
