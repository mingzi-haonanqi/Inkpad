// 砚 Inkpad · Room Database
//
// 映射 schema.sql 的 13 张表 + FTS5 虚拟表。version=1，与 kv.schema_version 双保险。
// FTS5 需原生 SQL 建（Room 不直接支持 FTS5 注解），在 onCreate 回调里执行。

package com.inkpad.app.dal

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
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
    version = 1,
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

        @Volatile
        private var INSTANCE: InkpadDatabase? = null

        fun get(context: Context): InkpadDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    InkpadDatabase::class.java,
                    NAME,
                )
                    .addCallback(object : Callback() {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            // FTS5 虚拟表（unicode61 分词，中文子串检索见方案待决策项）
                            db.execSQL(
                                "CREATE VIRTUAL TABLE IF NOT EXISTS page_fts USING fts5(" +
                                    "text, content='page_index', content_rowid='rowid', " +
                                    "tokenize='unicode61')"
                            )
                        }
                    })
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
