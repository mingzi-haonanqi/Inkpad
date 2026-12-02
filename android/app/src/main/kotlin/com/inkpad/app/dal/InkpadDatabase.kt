// 砚 Inkpad · Room Database
//
// 映射 schema.sql 的 13 张表 + FTS5 虚拟表。version=1，与 kv.schema_version 双保险。
// FTS5 需原生 SQL 建（Room 不直接支持 FTS5 注解），在 onCreate 回调里执行。

package com.inkpad.app.dal

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.inkpad.app.dal.entity.*

@Database(
    entities = [
        NotebookEntity::class,
        SectionEntity::class,
        PageEntity::class,
        StrokeChunkEntity::class,
        PageMetaEntity::class,
        TagEntity::class,
        PageTagEntity::class,
        PageIndexEntity::class,
        TextBlockEntity::class,
        DerivedGraphicEntity::class,
        OpLogEntity::class,
        SnapshotEntity::class,
        KvEntity::class,
    ],
    version = 4,
    exportSchema = true,
)
abstract class InkpadDatabase : RoomDatabase() {

    abstract fun notebookDao(): NotebookDao
    abstract fun pageDao(): PageDao
    abstract fun historyDao(): HistoryDao
    abstract fun searchDao(): SearchDao
    abstract fun kvDao(): KvDao
    abstract fun storageDao(): StorageDao
    abstract fun graphicDao(): GraphicDao

    companion object {
        const val NAME = "inkpad.db"

        /** FTS5 虚拟表建表回调。所有建库入口（生产 get() 与测试 inMemory）都必须注册，
         *  否则 page_fts 缺失会导致 insertFts 抛 no such table。
         *
         *  注意：Room 2.7 使用 setDriver() 后，只会回调接收 SQLiteConnection 的新版
         *  onCreate(SQLiteConnection)，旧版 onCreate(SupportSQLiteDatabase) 不再触发。 */
        val FTS_CALLBACK = object : Callback() {
            override fun onCreate(connection: SQLiteConnection) {
                connection.prepare(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS page_fts USING fts5(" +
                        "text, content='page_index', content_rowid='rowid', " +
                        "tokenize='unicode61')"
                ).use { it.step() }
            }
        }

        /** v1 → v2：op_log 增加 undone_at 墓碑列（undo/redo 持久游标）。 */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE op_log ADD COLUMN undone_at INTEGER")
            }
        }

        /** v2 → v3：text_block 增加 font_size_mm / color 列（消除 DTO 硬编码）。 */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE text_block ADD COLUMN font_size_mm REAL")
                db.execSQL("ALTER TABLE text_block ADD COLUMN color TEXT")
            }
        }

        /** v3 → v4：page 增加 revision 列（页面级乐观锁版本，契约 2.6）。 */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE page ADD COLUMN revision INTEGER NOT NULL DEFAULT 0")
            }
        }

        @Volatile
        private var INSTANCE: InkpadDatabase? = null

        fun get(context: Context): InkpadDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    InkpadDatabase::class.java,
                    NAME,
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .addCallback(FTS_CALLBACK)
                    .setDriver(BundledSQLiteDriver())
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
