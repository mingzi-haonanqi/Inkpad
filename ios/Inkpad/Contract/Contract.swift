// 砚 Inkpad · 契约模块（Swift）
// 对应《前后端接口契约》3.1、4.2 中与 M0-1 渲染管线直接相关的 DTO 与协议。
//
// 约束（契约 1.1、D1/D3）：
//   - 本模块只含协议与 DTO，不含实现代码
//   - 不依赖 UI、数据库、protobuf、zstd、文件系统 API
//   - 主键 String（ULID 26 位），时间 Int64 epoch 毫秒 UTC
//   - 笔迹坐标 Int（0–32767 归一化定点）

import Foundation

// MARK: - 坐标与包围盒

/// 整数包围盒（归一化坐标），对应契约 RectI。
public struct RectI: Equatable, Sendable {
    public var x: Int
    public var y: Int
    public var w: Int
    public var h: Int

    public init(x: Int, y: Int, w: Int, h: Int) {
        self.x = x
        self.y = y
        self.w = w
        self.h = h
    }
}

// MARK: - 工具枚举

/// 笔型（契约 3.1 StrokeDTO.tool）。
public enum StrokeTool: String, Sendable, CaseIterable {
    case pen
    case pencil
    case highlighter
    case laser
    case eraser
}

// MARK: - 紧凑点缓冲

/// 紧凑点数组，按 8 字节对齐打包（契约 3.1 PointBuffer）。
/// 单点：x Int16 + y Int16 + pressure UInt8 + dtMs UInt8 + 2 字节对齐填充。
public struct PointBuffer: Equatable, Sendable {
    /// 已打包的字节流（每点 8 字节）。
    public var bytes: Data

    public init(bytes: Data) {
        self.bytes = bytes
    }

    /// 点数量。
    public var count: Int { bytes.count / 8 }
}

// MARK: - 笔迹 DTO

/// 单条笔迹（契约 3.1 StrokeDTO）。
public struct StrokeDTO: Equatable, Sendable {
    public var id: String
    public var tool: StrokeTool
    public var color: String          // #RRGGBBAA
    public var baseWidthMm: Double
    public var bbox: RectI
    public var points: PointBuffer
    public var createdAt: Int64       // epoch 毫秒 UTC

    public init(
        id: String,
        tool: StrokeTool,
        color: String,
        baseWidthMm: Double,
        bbox: RectI,
        points: PointBuffer,
        createdAt: Int64
    ) {
        self.id = id
        self.tool = tool
        self.color = color
        self.baseWidthMm = baseWidthMm
        self.bbox = bbox
        self.points = points
        self.createdAt = createdAt
    }
}

// MARK: - 保存结果

/// saveStrokes 返回（契约 4.2）。
public struct SaveResult: Equatable, Sendable {
    public var revision: Int
    public var affectedChunks: [Int]

    public init(revision: Int, affectedChunks: [Int]) {
        self.revision = revision
        self.affectedChunks = affectedChunks
    }
}

// MARK: - 分页结构

/// 分页返回（契约 2.3）。
public struct PageOf<T>: Sendable {
    public var items: [T]
    public var nextCursor: String?

    public init(items: [T], nextCursor: String?) {
        self.items = items
        self.nextCursor = nextCursor
    }
}

// MARK: - PageRepository 协议（M0-1 依赖面）

/// 页面仓储协议。前端渲染层只依赖本协议，不感知业务实现。
/// 落库走 saveStrokes，≤64 笔/批（契约 2.5）。
public protocol PageRepository: Sendable {
    func listPages(notebookId: String, cursor: String?, limit: Int) async throws -> PageOf<PageMetaDTO>
    func loadStrokes(pageId: String, chunkIndex: Int) async throws -> [StrokeDTO]
    func saveStrokes(pageId: String, strokes: [StrokeDTO], expectedRevision: Int) async throws -> SaveResult
    func deleteStrokes(pageId: String, strokeIds: [String], expectedRevision: Int) async throws -> SaveResult
    func updatePageMeta(pageId: String, patch: PageMetaPatch) async throws -> PageMetaDTO
    func backgroundUrl(pageId: String) async throws -> String?
    func loadPage(pageId: String) async throws -> PageContentDTO
    func listTextBlocks(pageId: String) async throws -> [TextBlockDTO]
    func upsertTextBlock(pageId: String, block: TextBlockDTO) async throws -> TextBlockDTO
    func deleteTextBlock(pageId: String, blockId: String) async throws
}

// MARK: - 历史（撤销/重做）契约（契约 4.4）

/// 操作类型（契约 HistoryEntryDTO.kind）。
public enum HistoryOpKind: String, Sendable {
    case add
    case erase
    case transform
    case pageOp
}

/// 历史条目（契约 HistoryEntryDTO）。
public struct HistoryEntryDTO: Equatable, Sendable {
    public var id: String
    public var pageId: String
    public var kind: HistoryOpKind
    public var label: String
    public var createdAt: Int64

    public init(id: String, pageId: String, kind: HistoryOpKind, label: String, createdAt: Int64) {
        self.id = id
        self.pageId = pageId
        self.kind = kind
        self.label = label
        self.createdAt = createdAt
    }
}

/// 撤销/重做返回（契约 4.4 HistoryResult）。
public struct HistoryResult: Equatable, Sendable {
    public var affectedChunks: [Int]

    public init(affectedChunks: [Int]) {
        self.affectedChunks = affectedChunks
    }
}

/// 快照（契约 SnapshotDTO）。
public struct SnapshotDTO: Equatable, Sendable {
    public var id: String
    public var scope: String
    public var targetId: String?
    public var sizeBytes: Int64
    public var createdAt: Int64

    public init(id: String, scope: String, targetId: String?, sizeBytes: Int64, createdAt: Int64) {
        self.id = id
        self.scope = scope
        self.targetId = targetId
        self.sizeBytes = sizeBytes
        self.createdAt = createdAt
    }
}

/// 快照恢复报告（契约 RestoreReport）。
public struct RestoreReport: Equatable, Sendable {
    public var restored: Int
    public var warnings: [String]

    public init(restored: Int, warnings: [String]) {
        self.restored = restored
        self.warnings = warnings
    }
}

/// 历史仓储契约。前端通过 canUndo/undo/redo 操作，与持久化栈一致（契约 4.4）。
public protocol HistoryRepository: Sendable {
    func canUndo(pageId: String) async throws -> Bool
    func undo(pageId: String) async throws -> HistoryResult
    func redo(pageId: String) async throws -> HistoryResult
    func listSnapshots(scope: String, targetId: String?) async throws -> [SnapshotDTO]
    func restoreSnapshot(id: String) async throws -> RestoreReport
}

// MARK: - 纸张模板（契约 3.2 PaperTemplate）

public enum PaperTemplate: String, Sendable, CaseIterable {
    case blank
    case lined
    case grid
    case draft
    case dots

    public static func parse(_ value: String) -> PaperTemplate {
        PaperTemplate(rawValue: value.lowercased()) ?? .blank
    }
}

// MARK: - 背景资源（契约 3.1 BackgroundDTO）

public struct BackgroundDTO: Equatable, Sendable {
    public var kind: String              // none / pdf / image
    public var assetUrl: String?
    public var sourcePageIndex: Int?

    public init(kind: String, assetUrl: String? = nil, sourcePageIndex: Int? = nil) {
        self.kind = kind
        self.assetUrl = assetUrl
        self.sourcePageIndex = sourcePageIndex
    }
}

// MARK: - 页面布局（契约 3.1 PageLayoutDTO）

public struct PageLayoutDTO: Equatable, Sendable {
    public var widthMm: Double
    public var heightMm: Double
    public var template: PaperTemplate
    public var background: BackgroundDTO

    public init(widthMm: Double, heightMm: Double, template: PaperTemplate, background: BackgroundDTO) {
        self.widthMm = widthMm
        self.heightMm = heightMm
        self.template = template
        self.background = background
    }
}

// MARK: - 页面元数据 DTO

public struct PageMetaDTO: Equatable, Sendable {
    public var id: String
    public var notebookId: String
    public var title: String
    public var revision: Int
    public var layout: PageLayoutDTO

    public init(
        id: String,
        notebookId: String,
        title: String,
        revision: Int,
        layout: PageLayoutDTO = PageLayoutDTO(
            widthMm: 210.0, heightMm: 297.0,
            template: .blank, background: BackgroundDTO(kind: "none")
        )
    ) {
        self.id = id
        self.notebookId = notebookId
        self.title = title
        self.revision = revision
        self.layout = layout
    }
}

// MARK: - 笔记本（契约 3.1 NotebookDTO）

public struct NotebookDTO: Equatable, Sendable {
    public var id: String
    public var title: String
    public var coverColor: String?       // #RRGGBB
    public var pageCount: Int
    public var sortIndex: Int
    public var updatedAt: Int64          // epoch 毫秒 UTC
    public var coverPageId: String?

    public init(id: String, title: String, coverColor: String? = nil,
                pageCount: Int = 0, sortIndex: Int = 0,
                updatedAt: Int64 = 0, coverPageId: String? = nil) {
        self.id = id
        self.title = title
        self.coverColor = coverColor
        self.pageCount = pageCount
        self.sortIndex = sortIndex
        self.updatedAt = updatedAt
        self.coverPageId = coverPageId
    }
}

/// 分区（三级结构中间层，小屏默认折叠）。
public struct SectionDTO: Equatable, Sendable {
    public var id: String
    public var notebookId: String
    public var title: String
    public var sortIndex: Int

    public init(id: String, notebookId: String, title: String, sortIndex: Int = 0) {
        self.id = id
        self.notebookId = notebookId
        self.title = title
        self.sortIndex = sortIndex
    }
}

// MARK: - 笔记本仓储契约（契约 4.1）

public protocol NotebookRepository: Sendable {
    func observeNotebooks() -> [NotebookDTO]
    func listNotebooks() async throws -> [NotebookDTO]
    func createNotebook(title: String) async throws -> NotebookDTO
    func renameNotebook(id: String, title: String) async throws -> NotebookDTO
    func reorderNotebooks(orderedIds: [String]) async throws
    func deleteNotebook(id: String) async throws
    func restoreNotebook(id: String) async throws -> NotebookDTO
    func listSections(notebookId: String) async throws -> [SectionDTO]
}

// MARK: - 页面元数据部分更新（契约 4.2 updatePageMeta）

public struct PageMetaPatch: Sendable {
    public var title: String?
    public var star: Bool?
    public var tags: [String]?
    public var template: PaperTemplate?

    public init(title: String? = nil, star: Bool? = nil, tags: [String]? = nil, template: PaperTemplate? = nil) {
        self.title = title
        self.star = star
        self.tags = tags
        self.template = template
    }
}

// MARK: - 文本块（契约 3.1 TextBlockDTO）

public struct TextBlockDTO: Equatable, Sendable {
    public var id: String
    public var rect: RectI
    public var text: String
    public var fontSizeMm: Double
    public var color: String

    public init(id: String, rect: RectI, text: String, fontSizeMm: Double, color: String) {
        self.id = id
        self.rect = rect
        self.text = text
        self.fontSizeMm = fontSizeMm
        self.color = color
    }
}

/// 页面内容（契约 3.1 PageContentDTO）。
public struct PageContentDTO: Equatable, Sendable {
    public var meta: PageMetaDTO
    public var chunkCount: Int
    public var textBlocks: [TextBlockDTO]

    public init(meta: PageMetaDTO, chunkCount: Int, textBlocks: [TextBlockDTO]) {
        self.meta = meta
        self.chunkCount = chunkCount
        self.textBlocks = textBlocks
    }
}

public func ==(lhs: PageMetaPatch, rhs: PageMetaPatch) -> Bool {
    lhs.title == rhs.title && lhs.star == rhs.star && lhs.tags == rhs.tags && lhs.template == rhs.template
}

/// 用户设置（契约 3.1 SettingsDTO）。eraserRadiusLevel 为橡皮半径档位索引 0–5。
public struct SettingsDTO: Equatable, Sendable {
    public var theme: String
    public var defaultTool: StrokeTool
    public var strokeWidthLevel: Int
    public var eraserRadiusLevel: Int
    public var palmRejectionEnabled: Bool
    public var palmRejectionLevel: Int
    public var recognitionEnabled: Bool
    public var toolbarSize: String
    public var toolbarAutoHide: Bool
    public var autoBackupTarget: String?

    public init(
        theme: String,
        defaultTool: StrokeTool,
        strokeWidthLevel: Int,
        eraserRadiusLevel: Int,
        palmRejectionEnabled: Bool,
        palmRejectionLevel: Int,
        recognitionEnabled: Bool,
        toolbarSize: String,
        toolbarAutoHide: Bool,
        autoBackupTarget: String? = nil
    ) {
        self.theme = theme
        self.defaultTool = defaultTool
        self.strokeWidthLevel = strokeWidthLevel
        self.eraserRadiusLevel = eraserRadiusLevel
        self.palmRejectionEnabled = palmRejectionEnabled
        self.palmRejectionLevel = palmRejectionLevel
        self.recognitionEnabled = recognitionEnabled
        self.toolbarSize = toolbarSize
        self.toolbarAutoHide = toolbarAutoHide
        self.autoBackupTarget = autoBackupTarget
    }
}

// MARK: - 领域错误（契约 2.4，渲染层可见的错误类型）

public enum DomainError: Error, Sendable, Equatable {
    case notFound(entity: String, id: String)
    case conflict(reason: ConflictReason, detail: String?)
    case corrupted(target: String)
    case unsupported(feature: String)
    case quotaExceeded(scope: String)
    case cancelled
    case io(path: String?)
}

public enum ConflictReason: String, Sendable, Equatable {
    case revisionMismatch
    case duplicateImport
    case schemaTooNew
}

// MARK: - 备份（契约 5.1 BackupService）

public enum BackupScope: String, Sendable {
    case notebook
    case library
}

public enum ConflictPolicy: String, Sendable, CaseIterable {
    case keepBoth
    case preferIncoming
    case preferLocal
}

public struct BackupInfoDTO: Equatable, Sendable {
    public var packageId: String
    public var path: String
    public var sizeBytes: Int64
    public var pageCount: Int
    public var createdAt: Int64
    public var appSchemaVersion: Int

    public init(packageId: String, path: String, sizeBytes: Int64,
                pageCount: Int, createdAt: Int64, appSchemaVersion: Int) {
        self.packageId = packageId
        self.path = path
        self.sizeBytes = sizeBytes
        self.pageCount = pageCount
        self.createdAt = createdAt
        self.appSchemaVersion = appSchemaVersion
    }
}

public struct BackupPreviewDTO: Equatable, Sendable {
    public var packageId: String
    public var pageCount: Int
    public var conflicts: [ImportConflictDTO]
    public var schemaCompatible: Bool
    public var warnings: [String]

    public init(packageId: String, pageCount: Int, conflicts: [ImportConflictDTO],
                schemaCompatible: Bool, warnings: [String]) {
        self.packageId = packageId
        self.pageCount = pageCount
        self.conflicts = conflicts
        self.schemaCompatible = schemaCompatible
        self.warnings = warnings
    }
}

public struct ImportConflictDTO: Equatable, Sendable {
    public var pageId: String
    public var pageTitle: String
    public var localUpdatedAt: Int64
    public var incomingUpdatedAt: Int64
    public var resolution: String

    public init(pageId: String, pageTitle: String, localUpdatedAt: Int64,
                incomingUpdatedAt: Int64, resolution: String) {
        self.pageId = pageId
        self.pageTitle = pageTitle
        self.localUpdatedAt = localUpdatedAt
        self.incomingUpdatedAt = incomingUpdatedAt
        self.resolution = resolution
    }
}

public struct ImportReportDTO: Equatable, Sendable {
    public var restored: Int
    public var skipped: Int
    public var conflicts: [ImportConflictDTO]
    public var warnings: [String]
    public var elapsedMs: Int64

    public init(restored: Int, skipped: Int, conflicts: [ImportConflictDTO],
                warnings: [String], elapsedMs: Int64) {
        self.restored = restored
        self.skipped = skipped
        self.conflicts = conflicts
        self.warnings = warnings
        self.elapsedMs = elapsedMs
    }
}

/// 备份服务契约（契约 5.1）。两阶段：inspectBackup → restoreBackup。
public protocol BackupService: Sendable {
    func createBackup(scope: BackupScope, destinationUrl: String) async throws -> BackupInfoDTO
    func inspectBackup(url: String) async throws -> BackupPreviewDTO
    func restoreBackup(url: String, policy: ConflictPolicy) async throws -> ImportReportDTO
}

// MARK: - 检索（契约 4.3 SearchRepository）

public struct SearchHitDTO: Equatable, Sendable {
    public var pageId: String
    public var notebookId: String
    public var notebookTitle: String
    public var pageTitle: String
    public var kind: String
    public var snippet: String?
    public var rect: RectI?
    public var score: Double
    public var thumbUrl: String?

    public init(pageId: String, notebookId: String, notebookTitle: String,
                pageTitle: String, kind: String, snippet: String? = nil,
                rect: RectI? = nil, score: Double = 0.0, thumbUrl: String? = nil) {
        self.pageId = pageId
        self.notebookId = notebookId
        self.notebookTitle = notebookTitle
        self.pageTitle = pageTitle
        self.kind = kind
        self.snippet = snippet
        self.rect = rect
        self.score = score
        self.thumbUrl = thumbUrl
    }
}

public struct EmptyStateDTO: Equatable, Sendable {
    public var recentPages: [PageMetaDTO]
    public var tags: [String]

    public init(recentPages: [PageMetaDTO], tags: [String]) {
        self.recentPages = recentPages
        self.tags = tags
    }
}

/// 检索仓储契约（契约 4.3）。双通道合并，元数据优先。
public protocol SearchRepository: Sendable {
    func search(query: String, scope: String, filters: [String: String]) async throws -> PageOf<SearchHitDTO>
    func emptyState() async throws -> EmptyStateDTO
}

// MARK: - 存储（契约 5.4 StorageService）

public struct StorageUsageDTO: Equatable, Sendable {
    public var strokesBytes: Int64
    public var backgroundBytes: Int64
    public var indexBytes: Int64
    public var snapshotBytes: Int64
    public var cacheBytes: Int64
    public var availableBytes: Int64

    public init(strokesBytes: Int64, backgroundBytes: Int64, indexBytes: Int64,
                snapshotBytes: Int64, cacheBytes: Int64, availableBytes: Int64) {
        self.strokesBytes = strokesBytes
        self.backgroundBytes = backgroundBytes
        self.indexBytes = indexBytes
        self.snapshotBytes = snapshotBytes
        self.cacheBytes = cacheBytes
        self.availableBytes = availableBytes
    }
}

/// 存储服务契约（契约 5.4）。
public protocol StorageService: Sendable {
    func usage() async throws -> StorageUsageDTO
    func purgeDeleted() async throws -> Int
    func clearCache(scope: String) async throws -> Int
}

// MARK: - 智能能力（M3）

/// 手写转字体作用域（契约：可转换性分类）。
public enum ConvertScope: String, Sendable {
    case text, formula, shape, scribble
}

/// 单条笔迹识别结果（契约 RecognizeService 输出）。
public struct StrokeRecognitionDTO: Sendable {
    public var strokeId: String
    public var text: String
    public var confidence: Double
    public var scope: ConvertScope

    public init(strokeId: String, text: String, confidence: Double, scope: ConvertScope) {
        self.strokeId = strokeId
        self.text = text
        self.confidence = confidence
        self.scope = scope
    }
}

/// 转换决策（契约：整体是否可转 + 逐笔迹）。
public struct ConvertDecisionDTO: Sendable {
    public var convertible: Bool
    public var hint: String
    public var textBlocks: [StrokeRecognitionDTO]
    public var skipped: [StrokeRecognitionDTO]

    public init(convertible: Bool, hint: String,
                textBlocks: [StrokeRecognitionDTO], skipped: [StrokeRecognitionDTO]) {
        self.convertible = convertible
        self.hint = hint
        self.textBlocks = textBlocks
        self.skipped = skipped
    }
}

/// 手写识别服务契约（契约 7.x RecognizeService，M3-2）。
public protocol RecognizeService: Sendable {
    func recognize(pageId: String, strokeIds: [String]) async throws -> [StrokeRecognitionDTO]
    func decideConvert(recognitions: [StrokeRecognitionDTO]) async throws -> ConvertDecisionDTO
}

/// 生成物种类（契约 derived_graphic.kind）。
public enum GraphicKind: String, Sendable {
    case functionGraph
    case shape
}

/// 生成物（契约 derived_graphic 表行）。
public struct DerivedGraphicDTO: Sendable {
    public var id: String
    public var pageId: String
    public var sourceId: String
    public var kind: GraphicKind
    public var spec: String
    public var rect: RectI
    public var createdAt: Int64

    public init(id: String, pageId: String, sourceId: String, kind: GraphicKind,
                spec: String, rect: RectI, createdAt: Int64) {
        self.id = id
        self.pageId = pageId
        self.sourceId = sourceId
        self.kind = kind
        self.spec = spec
        self.rect = rect
        self.createdAt = createdAt
    }
}

/// 图形服务契约（契约 7.5 GraphicService，M3-3/M3-4）。
public protocol GraphicService: Sendable {
    func detectOnly(pageId: String, sourceId: String) async throws -> Bool
    func detectAndGenerate(pageId: String, sourceId: String, kind: GraphicKind) async throws
    func getGraphic(pageId: String, sourceId: String) async throws -> DerivedGraphicDTO?
    func removeGraphic(pageId: String, sourceId: String) async throws
}

// MARK: - 设置仓储（契约 3.1 SettingsRepository，M4-4）

/// 设置增量更新（契约 SettingsPatch）。字段可空表示不改。
public struct SettingsPatch: Equatable, Sendable {
    public var theme: String?
    public var defaultTool: StrokeTool?
    public var strokeWidthLevel: Int?
    public var eraserRadiusLevel: Int?
    public var palmRejectionEnabled: Bool?
    public var palmRejectionLevel: Int?
    public var recognitionEnabled: Bool?
    public var toolbarSize: String?
    public var toolbarAutoHide: Bool?
    public var autoBackupTarget: String?

    public init(theme: String? = nil, defaultTool: StrokeTool? = nil,
                strokeWidthLevel: Int? = nil, eraserRadiusLevel: Int? = nil,
                palmRejectionEnabled: Bool? = nil, palmRejectionLevel: Int? = nil,
                recognitionEnabled: Bool? = nil, toolbarSize: String? = nil,
                toolbarAutoHide: Bool? = nil, autoBackupTarget: String? = nil) {
        self.theme = theme
        self.defaultTool = defaultTool
        self.strokeWidthLevel = strokeWidthLevel
        self.eraserRadiusLevel = eraserRadiusLevel
        self.palmRejectionEnabled = palmRejectionEnabled
        self.palmRejectionLevel = palmRejectionLevel
        self.recognitionEnabled = recognitionEnabled
        self.toolbarSize = toolbarSize
        self.toolbarAutoHide = toolbarAutoHide
        self.autoBackupTarget = autoBackupTarget
    }
}

/// 设置仓储契约。前端设置页与工具栏「更多」入口共用本接口。
/// 设置项持久化，重启恢复；自动隐藏默认开启（toolbarAutoHide=true）。
public protocol SettingsRepository: Sendable {
    func observeSettings() async throws -> SettingsDTO
    func updateSettings(_ patch: SettingsPatch) async throws -> SettingsDTO
}

/// 设置默认值（契约 SettingsDTO.defaults，M4-4）。自动隐藏默认开启。
public enum SettingsDefaults {
    public static let theme = "system"
    public static let defaultTool = StrokeTool.pen
    public static let strokeWidthLevel = 1
    public static let eraserRadiusLevel = 2
    public static let palmRejectionEnabled = true
    public static let palmRejectionLevel = 1
    public static let recognitionEnabled = true
    public static let toolbarSize = "standard"
    public static let toolbarAutoHide = true
}
