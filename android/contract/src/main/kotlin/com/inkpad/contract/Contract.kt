// 砚 Inkpad · 契约模块（Kotlin）
// 对应《前后端接口契约》3.1、4.2 中与 M0-1 渲染管线直接相关的 DTO 与接口。
//
// 约束（契约 1.1、D1/D3）：
//   - 本模块只含接口与 DTO，不含实现代码
//   - 不依赖 UI、数据库、protobuf、zstd、文件系统 API

package com.inkpad.contract

// MARK: - 包围盒

/** 整数包围盒（归一化坐标），对应契约 RectI。 */
data class RectI(
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
)

// MARK: - 工具枚举

/** 笔型（契约 3.1 StrokeDTO.tool）。 */
enum class StrokeTool { PEN, PENCIL, HIGHLIGHTER, LASER, ERASER }

// MARK: - 紧凑点缓冲

/**
 * 紧凑点数组，按 8 字节对齐打包（契约 3.1 PointBuffer）。
 * 单点：x Int16 + y Int16 + pressure UInt8 + dtMs UInt8 + 2 字节对齐填充。
 */
data class PointBuffer(val bytes: ByteArray) {
    val count: Int get() = bytes.size / 8

    override fun equals(other: Any?): Boolean =
        other is PointBuffer && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = bytes.contentHashCode()
}

// MARK: - 笔迹 DTO

/** 单条笔迹（契约 3.1 StrokeDTO）。 */
data class StrokeDTO(
    val id: String,
    val tool: StrokeTool,
    val color: String,          // #RRGGBBAA
    val baseWidthMm: Double,
    val bbox: RectI,
    val points: PointBuffer,
    val createdAt: Long,        // epoch 毫秒 UTC
)

// MARK: - 保存结果

/** saveStrokes 返回（契约 4.2）。 */
data class SaveResult(
    val revision: Int,
    val affectedChunks: List<Int>,
)

// MARK: - 分页结构

/** 分页返回（契约 2.3）。 */
data class PageOf<T>(
    val items: List<T>,
    val nextCursor: String?,
)

// MARK: - 纸张模板（契约 3.2 PaperTemplate）

/** 纸张模板（契约 3.2）。 */
enum class PaperTemplate { BLANK, LINED, GRID, DRAFT, DOTS;

    companion object {
        /** 从字符串解析，未知取值回落 BLANK（契约 3.2 默认分支）。 */
        fun parse(value: String): PaperTemplate =
            entries.firstOrNull { it.name.lowercase() == value.lowercase() } ?: BLANK
    }
}

// MARK: - 文本块（契约 3.1 TextBlockDTO）

/** 文本块（契约 3.1 TextBlockDTO）。 */
data class TextBlockDTO(
    val id: String,
    val rect: RectI,
    val text: String,
    val fontSizeMm: Double,
    val color: String,
)

/** 页面内容（契约 3.1 PageContentDTO）。 */
data class PageContentDTO(
    val meta: PageMetaDTO,
    val chunkCount: Int,
    val textBlocks: List<TextBlockDTO>,
)

// MARK: - 笔记本（契约 3.1 NotebookDTO）

/** 笔记本（契约 3.1 NotebookDTO）。 */
data class NotebookDTO(
    val id: String,
    val title: String,
    val coverColor: String? = null,   // #RRGGBB
    val pageCount: Int = 0,
    val sortIndex: Int = 0,
    val updatedAt: Long = 0,          // epoch 毫秒 UTC
    val coverPageId: String? = null,
)

/** 分区（三级结构中间层，小屏默认折叠）。 */
data class SectionDTO(
    val id: String,
    val notebookId: String,
    val title: String,
    val sortIndex: Int = 0,
)

/** 笔记本仓储契约（契约 4.1）。 */
interface NotebookRepository {
    /** 列表变更推送（契约 4.1 为 Flow；此处以快照返回，平台层用观察者实现推送）。 */
    suspend fun observeNotebooks(): List<NotebookDTO>

    /** 一次性读取，含每本页数。 */
    suspend fun listNotebooks(): List<NotebookDTO>

    /** 新建，默认排序在末尾。 */
    suspend fun createNotebook(title: String): NotebookDTO

    /** 重命名，空标题回落「未命名笔记本」。 */
    suspend fun renameNotebook(id: String, title: String): NotebookDTO

    /** 后端重算 sortIndex，只传完整顺序。 */
    suspend fun reorderNotebooks(orderedIds: List<String>)

    /** 软删除，30 天内可恢复。 */
    suspend fun deleteNotebook(id: String)

    /** 恢复软删除。 */
    suspend fun restoreNotebook(id: String): NotebookDTO

    /** 列出某笔记本的分区（按 sortIndex）。 */
    suspend fun listSections(notebookId: String): List<SectionDTO>

    /** 新建分区，默认排序在该笔记本分区末尾。 */
    suspend fun createSection(notebookId: String, title: String): SectionDTO

    /** 软删除分区（页面 section_id 置 NULL，不删页面）。 */
    suspend fun deleteSection(id: String)
}

/** 背景资源（契约 3.1 BackgroundDTO）。kind: none/pdf/image。 */
data class BackgroundDTO(
    val kind: String,
    val assetUrl: String? = null,
    val sourcePageIndex: Int? = null,
)

/** 页面布局（契约 3.1 PageLayoutDTO）。 */
data class PageLayoutDTO(
    val widthMm: Double,
    val heightMm: Double,
    val template: PaperTemplate,
    val background: BackgroundDTO,
)

// MARK: - 页面元数据 DTO

data class PageMetaDTO(
    val id: String,
    val notebookId: String,
    val title: String,
    val revision: Int,
    val tags: List<String> = emptyList(),
    val updatedAt: Long = 0,          // epoch 毫秒 UTC（契约 3.1）
    val layout: PageLayoutDTO = PageLayoutDTO(
        widthMm = 210.0, heightMm = 297.0,
        template = PaperTemplate.BLANK,
        background = BackgroundDTO(kind = "none"),
    ),
)

/** 页面元数据部分更新（契约 4.2 updatePageMeta）。可空表示不改。 */
data class PageMetaPatch(
    val title: String? = null,
    val star: Boolean? = null,
    val tags: List<String>? = null,
    val template: PaperTemplate? = null,
)

// MARK: - 设置 DTO（契约 3.1 SettingsDTO）

/** 用户设置（契约 3.1 SettingsDTO）。eraserRadiusLevel 为橡皮半径档位索引 0–5。 */
data class SettingsDTO(
    val theme: String,
    val defaultTool: StrokeTool,
    val strokeWidthLevel: Int,
    val eraserRadiusLevel: Int,
    val palmRejectionEnabled: Boolean,
    val palmRejectionLevel: Int,
    val recognitionEnabled: Boolean,
    val toolbarSize: String,
    val toolbarAutoHide: Boolean,
    val autoBackupTarget: String? = null,
) {
    companion object {
        /** 默认设置（对齐 SettingsDefaults）。 */
        fun defaults(): SettingsDTO = SettingsDTO(
            theme = SettingsDefaults.THEME,
            defaultTool = SettingsDefaults.DEFAULT_TOOL,
            strokeWidthLevel = SettingsDefaults.STROKE_WIDTH_LEVEL,
            eraserRadiusLevel = SettingsDefaults.ERASER_RADIUS_LEVEL,
            palmRejectionEnabled = SettingsDefaults.PALM_REJECTION_ENABLED,
            palmRejectionLevel = SettingsDefaults.PALM_REJECTION_LEVEL,
            recognitionEnabled = SettingsDefaults.RECOGNITION_ENABLED,
            toolbarSize = SettingsDefaults.TOOLBAR_SIZE,
            toolbarAutoHide = SettingsDefaults.TOOLBAR_AUTO_HIDE,
        )

        /** 极简 JSON 反序列化（无外部序列化库），字段缺失回默认值。 */
        fun fromJson(raw: String): SettingsDTO {
            fun str(key: String): String? =
                Regex("\"$key\"\\s*:\\s*\"([^\"]*)\"").find(raw)?.groupValues?.get(1)
            fun bool(key: String, d: Boolean): Boolean =
                Regex("\"$key\"\\s*:\\s*(true|false)").find(raw)?.groupValues?.get(1)?.toBoolean() ?: d
            fun int(key: String, d: Int): Int =
                Regex("\"$key\"\\s*:\\s*(-?\\d+)").find(raw)?.groupValues?.get(1)?.toInt() ?: d
            return SettingsDTO(
                theme = str("theme") ?: SettingsDefaults.THEME,
                defaultTool = StrokeTool.valueOf(str("defaultTool") ?: SettingsDefaults.DEFAULT_TOOL.name),
                strokeWidthLevel = int("strokeWidthLevel", SettingsDefaults.STROKE_WIDTH_LEVEL),
                eraserRadiusLevel = int("eraserRadiusLevel", SettingsDefaults.ERASER_RADIUS_LEVEL),
                palmRejectionEnabled = bool("palmRejectionEnabled", SettingsDefaults.PALM_REJECTION_ENABLED),
                palmRejectionLevel = int("palmRejectionLevel", SettingsDefaults.PALM_REJECTION_LEVEL),
                recognitionEnabled = bool("recognitionEnabled", SettingsDefaults.RECOGNITION_ENABLED),
                toolbarSize = str("toolbarSize") ?: SettingsDefaults.TOOLBAR_SIZE,
                toolbarAutoHide = bool("toolbarAutoHide", SettingsDefaults.TOOLBAR_AUTO_HIDE),
                autoBackupTarget = str("autoBackupTarget")?.takeIf { it.isNotEmpty() },
            )
        }
    }
}

// MARK: - PageRepository 接口（M0-1 依赖面）

/** 页面仓储接口。前端渲染层只依赖本接口，不感知业务实现。 */
interface PageRepository {
    suspend fun listPages(
        notebookId: String,
        cursor: String?,
        limit: Int = 50,
    ): PageOf<PageMetaDTO>

    /** 新建页面（契约 4.2）。layout 指定纸张与背景，背景在同一事务内登记。 */
    suspend fun createPage(notebookId: String, layout: PageLayoutDTO, sectionId: String? = null): PageMetaDTO

    /** 同笔记本内重排序（契约 4.2 reorderPages）。整本重排属多页结构操作，
     *  乐观锁按页校验：expectedRevisions 必须覆盖 orderedIds 中每一页，
     *  缺失或 revision 不匹配抛 revisionMismatch，成功后逐页递增 revision。 */
    suspend fun reorderPages(notebookId: String, orderedIds: List<String>, expectedRevisions: Map<String, Int>)

    /** 跨本移动（契约 4.2 movePage），保留 page.id。 */
    suspend fun movePage(pageId: String, targetNotebookId: String, index: Int, expectedRevision: Int): PageMetaDTO

    /** 软删除页面（契约 4.2 deletePage），可从快照恢复。 */
    suspend fun deletePage(pageId: String, expectedRevision: Int)

    /** 恢复软删除页面（契约 4.2 restorePage）。 */
    suspend fun restorePage(pageId: String, expectedRevision: Int): PageMetaDTO

    suspend fun loadStrokes(pageId: String, chunkIndex: Int): List<StrokeDTO>

    suspend fun saveStrokes(
        pageId: String,
        strokes: List<StrokeDTO>,
        expectedRevision: Int,
    ): SaveResult

    suspend fun deleteStrokes(
        pageId: String,
        strokeIds: List<String>,
        expectedRevision: Int,
    ): SaveResult

    /** 替换一条笔迹（橡皮局部擦除用）：删除 oldStrokeId，写入 newStroke，单次乐观锁操作。 */
    suspend fun replaceStroke(
        pageId: String,
        oldStrokeId: String,
        newStroke: StrokeDTO,
        expectedRevision: Int,
    ): SaveResult

    /** 更新页面元数据（契约 4.2）。title/star/tags/template 可空表示不改。 */
    suspend fun updatePageMeta(pageId: String, patch: PageMetaPatch, expectedRevision: Int): PageMetaDTO

    /** 返回本地文件 URL（契约 4.2），前端直接给渲染层。 */
    suspend fun backgroundUrl(pageId: String): String?

    /** 页面内容（契约 3.1 PageContentDTO，含文本块，不含笔迹）。 */
    suspend fun loadPage(pageId: String): PageContentDTO

    /** 列出页面文本块（契约 TextBlockDTO）。 */
    suspend fun listTextBlocks(pageId: String): List<TextBlockDTO>

    /** 插入或更新文本块（契约 text_block）。 */
    suspend fun upsertTextBlock(pageId: String, block: TextBlockDTO, expectedRevision: Int): TextBlockDTO

    /** 删除文本块。 */
    suspend fun deleteTextBlock(pageId: String, blockId: String, expectedRevision: Int)
}

// MARK: - 历史（撤销/重做）契约（契约 4.4）

/** 操作类型（契约 HistoryEntryDTO.kind）。 */
enum class HistoryOpKind { ADD, ERASE, TRANSFORM, PAGE_OP }

/** 历史条目（契约 HistoryEntryDTO）。 */
data class HistoryEntryDTO(
    val id: String,
    val pageId: String,
    val kind: HistoryOpKind,
    val label: String,
    val createdAt: Long,     // epoch 毫秒 UTC
)

/** 撤销/重做返回（契约 4.4 HistoryResult）：返回受影响分块，前端据此重绘。 */
data class HistoryResult(
    val affectedChunks: List<Int>,
)

/** 快照（契约 SnapshotDTO）。 */
data class SnapshotDTO(
    val id: String,
    val scope: String,       // library / notebook / page
    val targetId: String?,
    val sizeBytes: Long,
    val createdAt: Long,
)

/** 快照恢复报告（契约 RestoreReport）。 */
data class RestoreReport(
    val restored: Int,
    val warnings: List<String>,
)

/** 历史仓储契约。前端通过 canUndo/undo/redo 操作，与持久化栈一致（契约 4.4）。 */
interface HistoryRepository {
    suspend fun canUndo(pageId: String): Boolean
    suspend fun undo(pageId: String): HistoryResult
    suspend fun redo(pageId: String): HistoryResult
    suspend fun listSnapshots(scope: String, targetId: String?): List<SnapshotDTO>
    suspend fun restoreSnapshot(id: String): RestoreReport
}

// MARK: - 领域错误（契约 2.4）

sealed class DomainError : Exception() {
    data class NotFound(val entity: String, val id: String) : DomainError()
    data class Conflict(val reason: ConflictReason, val detail: String?) : DomainError()
    data class Corrupted(val target: String) : DomainError()
    data class Unsupported(val feature: String) : DomainError()
    data class QuotaExceeded(val scope: String) : DomainError()
    object Cancelled : DomainError()
    data class Io(val path: String?) : DomainError()
}

enum class ConflictReason {
    REVISION_MISMATCH,
    DUPLICATE_IMPORT,
    SCHEMA_TOO_NEW,
}

// MARK: - 备份（契约 5.1 BackupService）

/** 备份范围（契约 5.1 BackupScope）。 */
enum class BackupScope { NOTEBOOK, LIBRARY }

/** 冲突策略（契约 3.2 ConflictPolicy）。 */
enum class ConflictPolicy { KEEP_BOTH, PREFER_INCOMING, PREFER_LOCAL }

/** 备份信息（契约 3.1 BackupInfoDTO）。 */
data class BackupInfoDTO(
    val packageId: String,
    val path: String,
    val sizeBytes: Long,
    val pageCount: Int,
    val createdAt: Long,
    val appSchemaVersion: Int,
)

/** 备份预览（契约 3.1 BackupPreviewDTO）。 */
data class BackupPreviewDTO(
    val packageId: String,
    val pageCount: Int,
    val conflicts: List<ImportConflictDTO>,
    val schemaCompatible: Boolean,
    val warnings: List<String>,
)

/** 导入冲突（契约 3.1 ImportConflictDTO）。 */
data class ImportConflictDTO(
    val pageId: String,
    val pageTitle: String,
    val localUpdatedAt: Long,
    val incomingUpdatedAt: Long,
    val resolution: String,     // keepBoth / keepLocal / keepIncoming
)

/** 还原报告（契约 3.1 ImportReportDTO）。 */
data class ImportReportDTO(
    val restored: Int,
    val skipped: Int,
    val conflicts: List<ImportConflictDTO>,
    val warnings: List<String>,
    val elapsedMs: Long,
)

/** 备份服务契约（契约 5.1）。两阶段：inspectBackup → restoreBackup。 */
interface BackupService {
    suspend fun createBackup(scope: BackupScope, destinationUrl: String): BackupInfoDTO
    suspend fun inspectBackup(url: String): BackupPreviewDTO
    suspend fun restoreBackup(url: String, policy: ConflictPolicy): ImportReportDTO
}

// MARK: - 检索（契约 4.3 SearchRepository）

/** 检索命中（契约 3.1 SearchHitDTO）。 */
data class SearchHitDTO(
    val pageId: String,
    val notebookId: String,
    val notebookTitle: String,
    val pageTitle: String,
    val kind: String,           // metadata / recognized
    val snippet: String? = null,
    val rect: RectI? = null,
    val score: Double = 0.0,
    val thumbUrl: String? = null,
)

/** 检索仓储契约（契约 4.3）。双通道合并，元数据优先。 */
interface SearchRepository {
    suspend fun search(query: String, scope: String, filters: Map<String, String>): PageOf<SearchHitDTO>
    suspend fun emptyState(): EmptyStateDTO
}

/** 空态替代入口所需数据（契约 4.3 emptyState）。 */
data class EmptyStateDTO(
    val recentPages: List<PageMetaDTO>,
    val tags: List<String>,
)

// MARK: - 存储（契约 5.4 StorageService）

/** 存储占用（契约 3.1 StorageUsageDTO）。 */
data class StorageUsageDTO(
    val strokesBytes: Long,
    val backgroundBytes: Long,
    val indexBytes: Long,
    val snapshotBytes: Long,
    val cacheBytes: Long,
    val availableBytes: Long,
)

/** 存储服务契约（契约 5.4）。 */
interface StorageService {
    suspend fun usage(): StorageUsageDTO
    suspend fun purgeDeleted(): Int
    suspend fun clearCache(scope: String): Int
}

// MARK: - 智能能力（M3）

/** 手写转字体作用域（契约：可转换性分类）。 */
enum class ConvertScope { TEXT, FORMULA, SHAPE, SCRIBBLE }

/** 单条笔迹识别结果（契约 RecognizeService 输出）。 */
data class StrokeRecognitionDTO(
    val strokeId: String,
    val text: String,
    val confidence: Double,
    val scope: ConvertScope,
)

/** 转换决策（契约：整体是否可转 + 逐笔迹）。 */
data class ConvertDecisionDTO(
    val convertible: Boolean,
    val hint: String,
    val textBlocks: List<StrokeRecognitionDTO>,
    val skipped: List<StrokeRecognitionDTO>,
)

/** 手写识别服务契约（契约 7.x RecognizeService，M3-2）。 */
interface RecognizeService {
    /** 对选区笔迹做识别，返回逐笔迹结果（含置信度与作用域）。 */
    suspend fun recognize(pageId: String, strokeIds: List<String>): List<StrokeRecognitionDTO>

    /** 转换决策：过滤低置信/非文本笔迹，返回可转与跳过。 */
    suspend fun decideConvert(recognitions: List<StrokeRecognitionDTO>): ConvertDecisionDTO
}

/** 生成物种类（契约 derived_graphic.kind）。 */
enum class GraphicKind { FUNCTION_GRAPH, SHAPE }

/** 图形服务契约（契约 7.5 GraphicService，M3-3/M3-4）。 */
interface GraphicService {
    /** 第一段候选判定：双击对象是否数学表达式/几何图形（轻量，静默）。 */
    suspend fun detectOnly(pageId: String, sourceId: String): Boolean

    /** 第二段精确解析 + 生成（函数图或规整图形）。 */
    suspend fun detectAndGenerate(pageId: String, sourceId: String, kind: GraphicKind)

    /** 读取生成物（缓存命中直接返回，不重复识别）。 */
    suspend fun getGraphic(pageId: String, sourceId: String): DerivedGraphicDTO?

    /** 移除生成物（收起/撤销）。 */
    suspend fun removeGraphic(pageId: String, sourceId: String)
}

/** 生成物（契约 derived_graphic 表行）。 */
data class DerivedGraphicDTO(
    val id: String,
    val pageId: String,
    val sourceId: String,
    val kind: GraphicKind,
    val spec: String,      // 表达式 / 图形参数（结构化 JSON 或文本）
    val rect: RectI,
    val createdAt: Long,
)

// MARK: - 设置仓储（契约 3.1 SettingsRepository，M4-4）

/**
 * 设置仓储契约。前端设置页与工具栏「更多」入口共用本接口。
 * 设置项持久化，重启恢复；自动隐藏默认开启（toolbarAutoHide=true）。
 */
interface SettingsRepository {
    /** 观察设置（返回当前快照；平台实现可流式推送）。 */
    suspend fun observeSettings(): SettingsDTO

    /** 更新单个或多个设置项（patch 字段非空表示修改）。 */
    suspend fun updateSettings(patch: SettingsPatch): SettingsDTO
}

/** 设置增量更新（契约 SettingsPatch）。字段可空表示不改。 */
data class SettingsPatch(
    val theme: String? = null,
    val defaultTool: StrokeTool? = null,
    val strokeWidthLevel: Int? = null,
    val eraserRadiusLevel: Int? = null,
    val palmRejectionEnabled: Boolean? = null,
    val palmRejectionLevel: Int? = null,
    val recognitionEnabled: Boolean? = null,
    val toolbarSize: String? = null,
    val toolbarAutoHide: Boolean? = null,
    val autoBackupTarget: String? = null,
)

/** 设置默认值（契约 SettingsDTO.defaults，M4-4）。自动隐藏默认开启。 */
object SettingsDefaults {
    const val THEME = "system"
    val DEFAULT_TOOL = StrokeTool.PEN
    const val STROKE_WIDTH_LEVEL = 1
    const val ERASER_RADIUS_LEVEL = 2
    const val PALM_REJECTION_ENABLED = true
    const val PALM_REJECTION_LEVEL = 1
    const val RECOGNITION_ENABLED = true
    const val TOOLBAR_SIZE = "standard"
    const val TOOLBAR_AUTO_HIDE = true
}
