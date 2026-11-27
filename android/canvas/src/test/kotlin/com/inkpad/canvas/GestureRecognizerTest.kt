// 砚 Inkpad · M1-1b 手势判定测试（JUnit）
// 验证前端文档 5.4 手势判定规则与阈值，与 Python 参考实现、Swift 保持一致。

package com.inkpad.canvas

import com.inkpad.render.Gesture
import com.inkpad.render.GestureClassifier
import com.inkpad.render.GestureRecognizer
import com.inkpad.render.TouchPoint
import com.inkpad.render.TouchType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureRecognizerTest {

    private fun touch(x: Double, y: Double, t: Double, tt: TouchType = TouchType.FINGER) =
        TouchPoint(x, y, t, tt)

    @Test
    fun classifyPalm() {
        assertEquals(TouchType.PALM, GestureClassifier.classify(TouchType.FINGER, areaCm2 = 1.5, hasPressure = false))
        assertEquals(TouchType.FINGER, GestureClassifier.classify(TouchType.FINGER, areaCm2 = 1.0, hasPressure = false))
        assertEquals(TouchType.FINGER, GestureClassifier.classify(TouchType.FINGER, areaCm2 = 1.5, hasPressure = true))
        assertEquals(TouchType.PEN, GestureClassifier.classify(TouchType.PEN))
    }

    @Test
    fun drawOnlyPen() {
        assertTrue(GestureClassifier.isDraw(TouchType.PEN))
        assertFalse(GestureClassifier.isDraw(TouchType.FINGER))
    }

    @Test
    fun zoomRatioThreshold() {
        assertFalse(GestureClassifier.isZoom(1.0))
        assertFalse(GestureClassifier.isZoom(1.02))
        assertTrue(GestureClassifier.isZoom(1.05))
        assertTrue(GestureClassifier.isZoom(0.96))
    }

    @Test
    fun panDistanceThreshold() {
        assertFalse(GestureClassifier.isPan(1, 20.0, 0.0))
        assertFalse(GestureClassifier.isPan(2, 5.0, 0.0))
        assertTrue(GestureClassifier.isPan(2, 9.0, 0.0))
    }

    @Test
    fun overviewThreshold() {
        assertTrue(GestureClassifier.isOverview(0.5))
        assertFalse(GestureClassifier.isOverview(0.6))
        assertFalse(GestureClassifier.isOverview(1.0))
    }

    @Test
    fun resetDoubleTap() {
        assertTrue(GestureClassifier.isResetDoubleTap(200.0))
        assertFalse(GestureClassifier.isResetDoubleTap(300.0))
        assertFalse(GestureClassifier.isResetDoubleTap(500.0))
    }

    @Test
    fun drawLock() {
        val r = GestureRecognizer()
        assertEquals(Gesture.DRAW, r.begin(touch(10.0, 10.0, 0.0, TouchType.PEN)))
        assertNull(r.update(listOf(touch(12.0, 12.0, 10.0), touch(20.0, 20.0, 10.0))))
        assertEquals(Gesture.DRAW, r.gesture)
    }

    @Test
    fun zoomThenOverview() {
        val r = GestureRecognizer()
        r.begin(touch(0.0, 0.0, 0.0))
        r.begin(touch(100.0, 0.0, 0.0))
        assertEquals(Gesture.ZOOM, r.update(listOf(touch(0.0, 0.0, 10.0), touch(50.0, 0.0, 10.0))))
        assertEquals(Gesture.OVERVIEW, r.end(touch(0.0, 0.0, 20.0), scale = 0.5))
    }

    @Test
    fun pan() {
        val r = GestureRecognizer()
        r.begin(touch(0.0, 0.0, 0.0))
        r.begin(touch(100.0, 0.0, 0.0))
        assertEquals(Gesture.PAN, r.update(listOf(touch(20.0, 0.0, 10.0), touch(120.0, 0.0, 10.0))))
    }

    @Test
    fun doubleTapReset() {
        val r = GestureRecognizer()
        assertNull(r.tap(1000.0))
        assertEquals(Gesture.RESET_100, r.tap(1200.0))
    }

    @Test
    fun twoFingerHelpers() {
        val pts = listOf(touch(0.0, 0.0, 0.0), touch(100.0, 0.0, 0.0))
        assertEquals(50.0, GestureClassifier.twoFingerCenter(pts).first, 1e-9)
        assertEquals(0.0, GestureClassifier.twoFingerCenter(pts).second, 1e-9)
        assertEquals(100.0, GestureClassifier.twoFingerSpan(pts), 1e-9)
    }
}
