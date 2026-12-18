// 砚 Inkpad · 应用服务容器
//
// 单例持有 Room 数据库与各仓储实现，供 ViewModel 注入。
// 依赖关系：InkpadDatabase → 各 Room*Repository → AppContainer。

package com.inkpad.app

import android.content.Context
import com.inkpad.app.dal.InkpadDatabase
import com.inkpad.app.dal.RoomBackupService
import com.inkpad.app.dal.RoomGraphicService
import com.inkpad.app.dal.RoomHistoryRepository
import com.inkpad.app.dal.RoomNotebookRepository
import com.inkpad.app.dal.RoomPageRepository
import com.inkpad.app.dal.RoomRecognizeService
import com.inkpad.app.dal.RoomSearchRepository
import com.inkpad.app.dal.RoomSettingsRepository
import com.inkpad.app.dal.RoomStorageService
import com.inkpad.contract.BackupService
import com.inkpad.contract.GraphicService
import com.inkpad.contract.HistoryRepository
import com.inkpad.contract.NotebookRepository
import com.inkpad.contract.PageRepository
import com.inkpad.contract.RecognizeService
import com.inkpad.contract.SearchRepository
import com.inkpad.contract.SettingsRepository
import com.inkpad.contract.StorageService

/** 应用级服务容器（进程单例）。 */
class AppContainer(context: Context) {

    private val database: InkpadDatabase = InkpadDatabase.get(context)

    val notebookRepository: NotebookRepository = RoomNotebookRepository(database)
    val pageRepository: PageRepository = RoomPageRepository(database)
    val historyRepository: HistoryRepository = RoomHistoryRepository(database)
    val searchRepository: SearchRepository = RoomSearchRepository(database)
    val settingsRepository: SettingsRepository = RoomSettingsRepository(database)
    val storageService: StorageService = RoomStorageService(database)
    val backupService: BackupService = RoomBackupService(database)
    val recognizeService: RecognizeService = RoomRecognizeService(database)
    val graphicService: GraphicService = RoomGraphicService(database)
}
