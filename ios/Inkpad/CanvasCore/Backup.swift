import Foundation

// 砚 Inkpad · 备份包：manifest、校验、还原落地规则（M2-2 数据层纯计算部分）。
//
// 对应《后端业务处理设计文档》第五、六节。
// 本模块为「备份包逻辑」的纯计算部分，不含真实 zip 读写与 SQLite 校验，
// 只定义 manifest 构造/解析、六步校验判定、还原冲突消解、备份文件名生成。
// 真实 zip / sha256 / integrity_check 由业务层真实依赖在运行时执行。

public enum BackupPackage {
    public static let formatName = "inkpad"
    public static let formatVersion = 1
    public static let recycleSnapshotDays = 7

    // MARK: - 冲突策略（契约 3.2 ConflictPolicy）

    public enum ConflictPolicy: String, Sendable, CaseIterable {
        case keepBoth
        case preferIncoming
        case preferLocal
    }

    // MARK: - 六步校验（后端 5.3）

    public enum ImportStep: String, Sendable {
        case zipReadable
        case formatVersion
        case sha256
        case integrity
        case contentCount
        case space
    }

    // MARK: - manifest

    public struct ManifestFile: Equatable, Sendable {
        public var path: String
        public var size: Int64
        public var sha256: String

        public init(path: String, size: Int64, sha256: String) {
            self.path = path
            self.size = size
            self.sha256 = sha256
        }
    }

    public struct BackupManifest: Equatable, Sendable {
        public var format: String
        public var formatVersion: Int
        public var appVersion: String
        public var createdAt: Int64
        public var notebookId: String
        public var notebookTitle: String
        public var pageCount: Int
        public var files: [ManifestFile]
        public var baseEtag: String

        public init(format: String = formatName, formatVersion: Int = BackupPackage.formatVersion,
                    appVersion: String = "1.0.0", createdAt: Int64 = 0,
                    notebookId: String = "", notebookTitle: String = "", pageCount: Int = 0,
                    files: [ManifestFile] = [], baseEtag: String = "") {
            self.format = format
            self.formatVersion = formatVersion
            self.appVersion = appVersion
            self.createdAt = createdAt
            self.notebookId = notebookId
            self.notebookTitle = notebookTitle
            self.pageCount = pageCount
            self.files = files
            self.baseEtag = baseEtag
        }

        /// 包唯一标识（restoreBackup 去重）。
        public var packageId: String { baseEtag.isEmpty ? notebookId : baseEtag }
    }

    // MARK: - 还原决策

    public struct RestoreDecision: Equatable, Sendable {
        public var action: String       // restore / duplicate / keepBoth / replace / skip
        public var titleSuffix: String

        public init(action: String, titleSuffix: String = "") {
            self.action = action
            self.titleSuffix = titleSuffix
        }
    }

    /// 同名笔记本还原落地规则（后端 5.4）。
    public static func decideRestore(localBaseEtag: String, incomingBaseEtag: String,
                                     policy: ConflictPolicy) -> RestoreDecision {
        if !localBaseEtag.isEmpty && localBaseEtag == incomingBaseEtag {
            return RestoreDecision(action: "duplicate")
        }
        switch policy {
        case .keepBoth:
            return RestoreDecision(action: "keep_both", titleSuffix: " (备份)")
        case .preferIncoming:
            return RestoreDecision(action: "replace")
        case .preferLocal:
            return RestoreDecision(action: "skip")
        }
    }

    /// 单页级冲突消解 → resolution。
    public static func resolveConflict(policy: ConflictPolicy) -> String {
        switch policy {
        case .keepBoth: return "keepBoth"
        case .preferIncoming: return "keepIncoming"
        case .preferLocal: return "keepLocal"
        }
    }

    // MARK: - 六步校验判定

    public struct ImportCheck: Equatable, Sendable {
        public var step: ImportStep
        public var ok: Bool
        public var error: String
        public var detail: String

        public init(step: ImportStep, ok: Bool, error: String = "", detail: String = "") {
            self.step = step
            self.ok = ok
            self.error = error
            self.detail = detail
        }
    }

    /// 步骤 2：format_version ≤ 支持上限。
    public static func checkFormatVersion(_ incoming: Int, supported: Int = formatVersion) -> ImportCheck {
        ImportCheck(step: .formatVersion, ok: incoming <= supported,
                    error: incoming <= supported ? "" : "schemaTooNew",
                    detail: incoming <= supported ? "" : "文件由更新版本创建，请升级 App")
    }

    /// 步骤 3：文件 sha256 匹配。
    public static func checkSha256(_ actual: String, expected: String) -> ImportCheck {
        ImportCheck(step: .sha256, ok: actual == expected,
                    error: actual == expected ? "" : "corrupted",
                    detail: actual == expected ? "" : "文件不完整，请重新导出")
    }

    /// 步骤 5：页数、笔迹块数一致。
    public static func checkContentCount(manifestPages: Int, actualPages: Int,
                                         manifestChunks: Int, actualChunks: Int) -> ImportCheck {
        let ok = manifestPages == actualPages && manifestChunks == actualChunks
        return ImportCheck(step: .contentCount, ok: ok,
                           error: ok ? "" : "corrupted",
                           detail: ok ? "" : "内容缺失，无法还原")
    }

    /// 步骤 6：空间足够（预估体积 × 2）。
    public static func checkSpace(estimatedBytes: Int64, availableBytes: Int64) -> ImportCheck {
        let need = estimatedBytes * 2
        let ok = availableBytes >= need
        return ImportCheck(step: .space, ok: ok,
                           error: ok ? "" : "quotaExceeded",
                           detail: ok ? "" : "空间不足，清理后重试")
    }

    /// 按序执行六步校验，任一失败即中止。返回 (通过?, 错误归类)。
    public static func runImportChecks(_ checks: [ImportCheck]) -> (Bool, String?) {
        for c in checks where !c.ok {
            return (false, c.error.isEmpty ? "corrupted" : c.error)
        }
        return (true, nil)
    }

    // MARK: - 回收站

    public static func withinRecycleWindow(_ daysSince: Double,
                                           windowDays: Double = Double(recycleSnapshotDays)) -> Bool {
        daysSince >= 0.0 && daysSince <= windowDays
    }
}
