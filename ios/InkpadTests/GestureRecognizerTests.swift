// 砚 Inkpad · M1-1b 手势判定测试（XCTest）
// 验证前端文档 5.4 手势判定规则与阈值，与 Python 参考实现、Kotlin JUnit 保持一致。

import XCTest
@testable import Inkpad

final class GestureRecognizerTests: XCTestCase {

    private func touch(_ x: Double, _ y: Double, _ t: Double,
                       _ tt: TouchType = .finger) -> TouchPoint {
        TouchPoint(x: x, y: y, tMs: t, touchType: tt)
    }

    func testClassifyPalm() {
        XCTAssertEqual(GestureClassifier.classify(.finger, areaCm2: 1.5, hasPressure: false), .palm)
        XCTAssertEqual(GestureClassifier.classify(.finger, areaCm2: 1.0, hasPressure: false), .finger)
        XCTAssertEqual(GestureClassifier.classify(.finger, areaCm2: 1.5, hasPressure: true), .finger)
        XCTAssertEqual(GestureClassifier.classify(.pen), .pen)
    }

    func testDrawOnlyPen() {
        XCTAssertTrue(GestureClassifier.isDraw(.pen))
        XCTAssertFalse(GestureClassifier.isDraw(.finger))
    }

    func testZoomRatioThreshold() {
        XCTAssertFalse(GestureClassifier.isZoom(spanRatio: 1.0))
        XCTAssertFalse(GestureClassifier.isZoom(spanRatio: 1.02))
        XCTAssertTrue(GestureClassifier.isZoom(spanRatio: 1.05))
        XCTAssertTrue(GestureClassifier.isZoom(spanRatio: 0.96))
    }

    func testPanDistanceThreshold() {
        XCTAssertFalse(GestureClassifier.isPan(fingerCount: 1, centerDx: 20, centerDy: 0))
        XCTAssertFalse(GestureClassifier.isPan(fingerCount: 2, centerDx: 5, centerDy: 0))
        XCTAssertTrue(GestureClassifier.isPan(fingerCount: 2, centerDx: 9, centerDy: 0))
    }

    func testOverviewThreshold() {
        XCTAssertTrue(GestureClassifier.isOverview(scale: 0.5))
        XCTAssertFalse(GestureClassifier.isOverview(scale: 0.6))
        XCTAssertFalse(GestureClassifier.isOverview(scale: 1.0))
    }

    func testResetDoubleTap() {
        XCTAssertTrue(GestureClassifier.isResetDoubleTap(intervalMs: 200))
        XCTAssertFalse(GestureClassifier.isResetDoubleTap(intervalMs: 300))
        XCTAssertFalse(GestureClassifier.isResetDoubleTap(intervalMs: 500))
    }

    func testDrawLock() {
        let r = GestureRecognizer()
        XCTAssertEqual(r.begin(touch(10, 10, 0, .pen)), .draw)
        XCTAssertNil(r.update([touch(12, 12, 10), touch(20, 20, 10)]))
        XCTAssertEqual(r.gesture, .draw)
    }

    func testZoomThenOverview() {
        let r = GestureRecognizer()
        r.begin(touch(0, 0, 0))
        r.begin(touch(100, 0, 0))
        XCTAssertEqual(r.update([touch(0, 0, 10), touch(50, 0, 10)]), .zoom)
        XCTAssertEqual(r.end(touch(0, 0, 20), scale: 0.5), .overview)
    }

    func testPan() {
        let r = GestureRecognizer()
        r.begin(touch(0, 0, 0))
        r.begin(touch(100, 0, 0))
        XCTAssertEqual(r.update([touch(20, 0, 10), touch(120, 0, 10)]), .pan)
    }

    func testDoubleTapReset() {
        let r = GestureRecognizer()
        XCTAssertNil(r.tap(tMs: 1000))
        XCTAssertEqual(r.tap(tMs: 1200), .reset100)
    }

    func testTwoFingerHelpers() {
        let pts = [touch(0, 0, 0), touch(100, 0, 0)]
        let (cx, cy) = GestureClassifier.twoFingerCenter(pts)
        XCTAssertEqual(cx, 50.0, accuracy: 1e-9)
        XCTAssertEqual(cy, 0.0, accuracy: 1e-9)
        XCTAssertEqual(GestureClassifier.twoFingerSpan(pts), 100.0, accuracy: 1e-9)
    }
}
