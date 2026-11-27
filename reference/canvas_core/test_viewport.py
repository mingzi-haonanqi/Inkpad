"""视口变换与无限画布单元测试（M1-1）。

验证：
  1. 屏幕坐标 ↔ 页面坐标换算往返一致（无漂移）
  2. 平移/缩放后坐标稳定（定点舍入，无累积漂移）
  3. 内容包围盒动态增长正确
  4. 导出裁切边界不含空白
  5. 物理尺寸 mm → 定点坐标换算正确

运行：python -m reference.canvas_core.test_viewport
"""
from __future__ import annotations

from .point import COORD_MAX, clamp_coord
from .viewport import PageMetrics, Viewport, SCALE_MAX
from .bounds import ContentBounds, export_crop, should_expand, EDGE_EXPAND_RATIO


def _check(name: str, cond: bool, detail: str = "") -> None:
    status = "PASS" if cond else "FAIL"
    print(f"  {status}  {name}" + (f" -> {detail}" if detail and not cond else ""))
    if not cond:
        raise AssertionError(f"{name}: {detail}")


def _run():
    passed = 0

    print("=== 1. 屏幕↔页面坐标往返一致 ===")
    vp = Viewport(scale=2.0, offset_x=1000, offset_y=2000)
    for sx, sy in [(100.0, 150.0), (0.0, 0.0), (512.5, 900.25)]:
        px, py = vp.screen_to_page(sx, sy)
        sx2, sy2 = vp.page_to_screen(px, py)
        # 往返后屏幕坐标应在 1/scale 定点误差内
        err = max(abs(sx2 - sx), abs(sy2 - sy))
        _check(f"往返({sx},{sy})->({px},{py})->({sx2:.2f},{sy2:.2f})", err <= 1.0 / vp.scale + 1e-9,
               f"误差 {err}")
        passed += 1

    print("\n=== 2. 平移缩放坐标稳定（无漂移）===")
    vp = Viewport(scale=1.0, offset_x=0, offset_y=0)
    # 连续平移 100 次后回到原点
    for _ in range(100):
        vp = vp.translate(10.0, 0.0)
    for _ in range(100):
        vp = vp.translate(-10.0, 0.0)
    _check("100 次往返平移后 offset 归零", vp.offset_x == 0 and vp.offset_y == 0,
           f"offset=({vp.offset_x},{vp.offset_y})")
    passed += 1

    # 以锚点缩放，锚点页面坐标不变
    vp = Viewport(scale=1.0, offset_x=0, offset_y=0)
    anchor = (300.0, 400.0)
    px0, py0 = vp.screen_to_page(anchor[0], anchor[1])
    vp2 = vp.zoom_at(2.0, anchor[0], anchor[1])
    px1, py1 = vp2.screen_to_page(anchor[0], anchor[1])
    _check("缩放后锚点页面坐标不变", px0 == px1 and py0 == py1,
           f"缩放前({px0},{py0}) 缩放后({px1},{py1})")
    passed += 1

    # 缩放钳制
    vp3 = vp2.zoom_at(100.0, 0, 0)
    _check(f"缩放钳制到上限 {SCALE_MAX}", vp3.scale == SCALE_MAX, f"scale={vp3.scale}")
    passed += 1

    print("\n=== 3. 内容包围盒动态增长 ===")
    cb = ContentBounds()
    _check("初始无内容", not cb.has_content and cb.width() == 0 and cb.height() == 0)
    passed += 1
    cb.include(1000, 1000)
    _check("首个点", cb.min_x == 1000 and cb.max_x == 1000)
    passed += 1
    cb.include_points([(500, 2000), (3000, 800), (2000, 3000)])
    _check("包围盒范围", cb.min_x == 500 and cb.min_y == 800 and cb.max_x == 3000 and cb.max_y == 3000,
           f"({cb.min_x},{cb.min_y})-({cb.max_x},{cb.max_y})")
    passed += 1
    _check("包围盒尺寸", cb.width() == 2501 and cb.height() == 2201,
           f"w={cb.width()} h={cb.height()}")
    passed += 1

    print("\n=== 4. 扩写触发与导出裁切 ===")
    vp = Viewport(scale=1.0, offset_x=0, offset_y=0)
    sw, sh = 1000.0, 2000.0
    # 靠近左边缘的点触发扩写
    _check("左边缘点触发扩写", should_expand(50, 1000, vp, sw, sh))
    passed += 1
    # 中心点不触发
    _check("中心点不触发扩写", not should_expand(500, 1000, vp, sw, sh))
    passed += 1

    crop = export_crop(cb, margin_px=16)
    assert crop is not None
    _check("导出裁切", crop == (484, 784, 2533, 2233), f"crop={crop}")
    passed += 1
    _check("空内容导出返回 None", export_crop(ContentBounds()) is None)
    passed += 1

    print("\n=== 5. 物理尺寸 mm → 定点坐标 ===")
    a4 = PageMetrics(width_mm=210.0, height_mm=297.0)
    _check("A4 宽定点坐标", a4.width_points == 2480, f"{a4.width_points}")  # 210*11.811=2480.3→2480
    _check("A4 高定点坐标", a4.height_points == 3508, f"{a4.height_points}")  # 297*11.811=3507.9→3508
    passed += 1
    _check("坐标在量程内", 0 <= a4.width_points <= COORD_MAX and 0 <= a4.height_points <= COORD_MAX)
    passed += 1

    print(f"\n结果：{passed} 项检查全部通过")


if __name__ == "__main__":
    _run()
