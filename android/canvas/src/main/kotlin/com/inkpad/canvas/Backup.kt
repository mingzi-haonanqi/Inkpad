// 砚 Inkpad · 备份包：manifest、校验、还原落地规则（M2-2 数据层纯计算部分）。
//
// 对应《后端业务处理设计文档》第五、六节。
// 本模块为「备份包逻辑」的纯计算部分，不含真实 zip 读写与 SQLite 校验，
// 只定义 manifest 构造/解析、六步校验判定、还原冲突消解、备份文件名生成。

package com.inkpad.canvas

import java.util.Calendar
import java.util.TimeZone

object BackupPackage {
    const val FORMAT_NAME = "inkpad"
    const val FORMAT_VERSION = 1
    const val RECYCLE_SNAPSHOT_DAYS = 7

    // MARK: - 冲突策略（契约 3.2 ConflictPolicy）

    enum class ConflictPolicy { KEEP_BOTH, PREFER_INCOMING, PREFER_LOCAL }

    // MARK: - 六步校验（后端 5.3）

    enum class ImportStep { ZIP_READABLE, FORMAT_VERSION, SHA256, INTEGRITY, CONTENT_COUNT, SPACE }

    // MARK: - manifest

    data class ManifestFile(val path: String, val size: Long, val sha256: String)

    data class BackupManifest(
        val format: String = FORMAT_NAME,
        val formatVersion: Int = FORMAT_VERSION,
        val appVersion: String = "1.0.0",
        val createdAt: Long = 0,
        val notebookId: String = "",
        val notebookTitle: String = "",
        val pageCount: Int = 0,
        val files: List<ManifestFile> = emptyList(),
        val baseEtag: String = "",
    ) {
        /** 包唯一标识（restoreBackup 去重）。 */
        val packageId: String get() = if (baseEtag.isEmpty()) notebookId else baseEtag
    }

    // MARK: - 还原决策

    data class RestoreDecision(val action: String, val titleSuffix: String = "")

    /** 同名笔记本还原落地规则（后端 5.4）。 */
    fun decideRestore(localBaseEtag: String, incomingBaseEtag: String,
                      policy: ConflictPolicy): RestoreDecision {
        if (localBaseEtag.isNotEmpty() && localBaseEtag == incomingBaseEtag) {
            return RestoreDecision("duplicate")
        }
        return when (policy) {
            ConflictPolicy.KEEP_BOTH -> RestoreDecision("keep_both", " (备份)")
            ConflictPolicy.PREFER_INCOMING -> RestoreDecision("replace")
            ConflictPolicy.PREFER_LOCAL -> RestoreDecision("skip")
        }
    }

    /** 单页级冲突消解 → resolution。 */
    fun resolveConflict(policy: ConflictPolicy): String = when (policy) {
        ConflictPolicy.KEEP_BOTH -> "keepBoth"
        ConflictPolicy.PREFER_INCOMING -> "keepIncoming"
        ConflictPolicy.PREFER_LOCAL -> "keepLocal"
    }

    // MARK: - 六步校验判定

    data class ImportCheck(val step: ImportStep, val ok: Boolean,
                           val error: String = "", val detail: String = "")

    /** 步骤 2：format_version ≤ 支持上限。 */
    fun checkFormatVersion(incoming: Int, supported: Int = FORMAT_VERSION): ImportCheck =
        ImportCheck(ImportStep.FORMAT_VERSION, incoming <= supported,
            if (incoming <= supported) "" else "schemaTooNew",
            if (incoming <= supported) "" else "文件由更新版本创建，请升级 App")

    /** 步骤 3：文件 sha256 匹配。 */
    fun checkSha256(actual: String, expected: String): ImportCheck =
        ImportCheck(ImportStep.SHA256, actual == expected,
            if (actual == expected) "" else "corrupted",
            if (actual == expected) "" else "文件不完整，请重新导出")

    /** 步骤 5：页数、笔迹块数一致。 */
    fun checkContentCount(manifestPages: Int, actualPages: Int,
                          manifestChunks: Int, actualChunks: Int): ImportCheck {
        val ok = manifestPages == actualPages && manifestChunks == actualChunks
        return ImportCheck(ImportStep.CONTENT_COUNT, ok,
            if (ok) "" else "corrupted", if (ok) "" else "内容缺失，无法还原")
    }

    /** 步骤 6：空间足够（预估体积 × 2）。 */
    fun checkSpace(estimatedBytes: Long, availableBytes: Long): ImportCheck {
        val need = estimatedBytes * 2
        val ok = availableBytes >= need
        return ImportCheck(ImportStep.SPACE, ok,
            if (ok) "" else "quotaExceeded", if (ok) "" else "空间不足，清理后重试")
    }

    /** 按序执行六步校验，任一失败即中止。返回 (通过?, 错误归类)。 */
    fun runImportChecks(checks: List<ImportCheck>): Pair<Boolean, String?> {
        for (c in checks) {
            if (!c.ok) return false to (c.error.ifEmpty { "corrupted" })
        }
        return true to null
    }

    // MARK: - 回收站

    fun withinRecycleWindow(daysSince: Double, windowDays: Int = RECYCLE_SNAPSHOT_DAYS): Boolean =
        daysSince >= 0.0 && daysSince <= windowDays.toDouble()

    // MARK: - 备份文件名

    /** 备份包命名：<笔记本名>-<yyyyMMdd-HHmm>.inkpad（后端 5.2）。 */
    fun backupFilename(title: String, nowMs: Long): String {
        val t = title.trim().ifEmpty { "未命名笔记本" }
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.timeInMillis = nowMs
        val y = cal.get(Calendar.YEAR)
        val mo = cal.get(Calendar.MONTH) + 1
        val d = cal.get(Calendar.DAY_OF_MONTH)
        val h = cal.get(Calendar.HOUR_OF_DAY)
        val mi = cal.get(Calendar.MINUTE)
        val stamp = "%04d%02d%02d-%02d%02d".format(y, mo, d, h, mi)
        return "$t-$stamp.inkpad"
    }
}
