import Foundation

/// 库与笔记本管理（前端 7.x，三级结构）。
///
/// 「库 → 笔记本 → 分区 → 页面」三级结构骨架（层级上限三级）。
/// 库为覆盖抽屉形态（60% 高），不设常驻侧栏，书写面积优先。
///
/// 本模块定义库结构的纯计算逻辑：排序重算、软删除窗口、缩略图防抖、拖动排序阈值，
/// 供三端与契约层参照；不含 UI 绘制与数据库。
public enum Library {
    /// 库抽屉高度比例（覆盖抽屉 60% 高）。
    public static let libraryDrawerRatio = 0.6

    /// 缩略图条高度（pt，前端 7.4）。
    public static let thumbnailHeightPt = 88.0

    /// 缩略图生成防抖（页面内容变更后 2s）。
    public static let thumbnailDebounceMs = 2000.0

    /// 拖动排序长按阈值（300ms，伴随轻震）。
    public static let dragLongPressMs = 300.0

    /// 软删除物理清理窗口（30 天）。
    public static let softDeleteDays = 30

    /// 拖动排序后重算 sortIndex：按完整顺序 0,1,2,... 递增。
    public static func reorderSortIndex(_ orderedIds: [String]) -> [Int] {
        Array(0..<orderedIds.count)
    }

    /// 空标题回落「未命名笔记本」。
    public static func fallbackTitle(_ title: String) -> String {
        let t = title.trimmingCharacters(in: .whitespacesAndNewlines)
        return t.isEmpty ? "未命名笔记本" : t
    }

    /// 软删除是否仍在可恢复窗口内（30 天）。
    public static func withinSoftDelete(_ daysSinceDelete: Double,
                                        windowDays: Int = softDeleteDays) -> Bool {
        daysSinceDelete >= 0.0 && daysSinceDelete <= Double(windowDays)
    }

    /// 缩略图生成时机：内容变更后 2s 防抖到期才生成。
    public static func shouldGenerateThumbnail(_ dirtyElapsedMs: Double,
                                               debounceMs: Double = thumbnailDebounceMs) -> Bool {
        dirtyElapsedMs >= debounceMs
    }

    /// 拖动排序触发：长按 300ms 进入拖动态。
    public static func isDragSort(_ longPressMs: Double,
                                  thresholdMs: Double = dragLongPressMs) -> Bool {
        longPressMs >= thresholdMs
    }
}
