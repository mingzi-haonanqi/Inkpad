// 砚 Inkpad · 双形态适配（M4-2 界面体验纯计算部分）。
//
// 断点：短边 < 600pt → 手机竖屏；≥ 600pt → 平板/横屏。
// iPad Split View 下视口缩小自动降级，坐标体系不变；旋转不重排。

package com.inkpad.canvas

object Adapt {
    const val BREAKPOINT_PT = 600.0
    const val PANEL_HEIGHT_PHONE = 0.40
    const val PANEL_HEIGHT_TABLET = 0.22
    const val DRAWER_WIDTH_MAX_PT = 360.0

    enum class FormFactor { PHONE, TABLET }
    enum class ToolbarDock { BOTTOM, FLOATING }
    enum class DrawerStyle { FULLSCREEN, SIDEBAR }

    data class AdaptSpec(
        val form: FormFactor,
        val toolbarDock: ToolbarDock,
        val drawer: DrawerStyle,
        val thumbnailStrip: Boolean,
        val panelHeightRatio: Double,
        val drawerWidthMax: Double,
        val singleHand: Boolean,
    )

    /** 按视口短边判定形态。 */
    fun detectForm(widthPt: Double, heightPt: Double): FormFactor =
        if (minOf(widthPt, heightPt) < BREAKPOINT_PT) FormFactor.PHONE else FormFactor.TABLET

    /** iPad Split View 降级判定。 */
    fun isSplitViewDegraded(widthPt: Double, heightPt: Double): Boolean =
        minOf(widthPt, heightPt) < BREAKPOINT_PT

    /** 完整双形态决策。 */
    fun adaptSpec(widthPt: Double, heightPt: Double): AdaptSpec {
        val form = detectForm(widthPt, heightPt)
        return if (form == FormFactor.PHONE) {
            AdaptSpec(
                form = FormFactor.PHONE,
                toolbarDock = ToolbarDock.BOTTOM,
                drawer = DrawerStyle.FULLSCREEN,
                thumbnailStrip = false,
                panelHeightRatio = PANEL_HEIGHT_PHONE,
                drawerWidthMax = widthPt,
                singleHand = true,
            )
        } else {
            AdaptSpec(
                form = FormFactor.TABLET,
                toolbarDock = ToolbarDock.FLOATING,
                drawer = DrawerStyle.SIDEBAR,
                thumbnailStrip = true,
                panelHeightRatio = PANEL_HEIGHT_TABLET,
                drawerWidthMax = DRAWER_WIDTH_MAX_PT,
                singleHand = false,
            )
        }
    }

    /** 面板高度上限（pt）。 */
    fun panelHeightLimit(heightPt: Double, form: FormFactor): Double {
        val ratio = if (form == FormFactor.PHONE) PANEL_HEIGHT_PHONE else PANEL_HEIGHT_TABLET
        return heightPt * ratio
    }

    /** 库抽屉宽度（pt）。 */
    fun drawerWidthLimit(form: FormFactor, widthPt: Double): Double =
        if (form == FormFactor.PHONE) widthPt else minOf(widthPt, DRAWER_WIDTH_MAX_PT)

    /** 单手可达热区（下半部 40%）。 */
    fun isSingleHandReachable(yPt: Double, heightPt: Double): Boolean =
        yPt >= heightPt * (1.0 - PANEL_HEIGHT_PHONE)
}
