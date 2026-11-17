// 砚 Inkpad · InMemoryFake（Swift）
// 契约 4.2 的假实现，供前端在无数据库环境下独立开发（契约九）。
// 仅内存存储，不落盘；saveStrokes 校验 expectedRevision 并维护 revision 递增。
// 本实现不包含任何数据库/文件 API，满足 D3。

import Foundation

public actor InMemoryPageRepository: PageRepository {
    private var pages: [String: PageMetaDTO] = [:]
    private var strokes: [String: [StrokeDTO]] = [:]
    private var revisions: [String: Int] = [:]

    public init() {}

    public func listPages(
        notebookId: String,
        cursor: String?,
        limit: Int
    ) async throws -> PageOf<PageMetaDTO> {
        let items = pages.values
            .filter { $0.notebookId == notebookId }
            .sorted { $0.id < $1.id }
        return PageOf(items: Array(items.prefix(limit)), nextCursor: nil)
    }

    public func loadStrokes(pageId: String, chunkIndex: Int) async throws -> [StrokeDTO] {
        let all = strokes[pageId] ?? []
        // 每块 ≤512 笔（契约 2.5 传输块上限）；越界返回空
        let start = chunkIndex * 512
        guard start < all.count else { return [] }
        return Array(all[start..<min(start + 512, all.count)])
    }

    public func saveStrokes(
        pageId: String,
        strokes newStrokes: [StrokeDTO],
        expectedRevision: Int
    ) async throws -> SaveResult {
        let current = revisions[pageId] ?? 0
        guard current == expectedRevision else {
            throw DomainError.conflict(reason: .revisionMismatch, detail: "expected \(expectedRevision), actual \(current)")
        }
        var existing = strokes[pageId] ?? []
        existing.append(contentsOf: newStrokes)
        strokes[pageId] = existing
        revisions[pageId] = current + 1
        return SaveResult(revision: current + 1, affectedChunks: [existing.count / 512])
    }

    // 测试辅助：预置页面
    public func seedPage(_ meta: PageMetaDTO) {
        pages[meta.id] = meta
    }
}
