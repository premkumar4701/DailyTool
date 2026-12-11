package io.github.premkumar4701.dailytool.spike4

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQuery
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import kotlin.math.roundToLong

@Entity(tableName = "room_pages")
data class Spike4RoomPageEntity(
    @PrimaryKey
    @ColumnInfo(name = "page_num")
    val pageNum: Int,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "content")
    val content: String
)

@Dao
interface Spike4RoomDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertAll(pages: List<Spike4RoomPageEntity>)

    @Query("SELECT COUNT(*) FROM room_pages")
    fun countPages(): Int

    @RawQuery
    fun rawMatchPageNums(query: SupportSQLiteQuery): List<Int>

    @RawQuery
    fun rawScalarString(query: SupportSQLiteQuery): String
}

@Database(
    entities = [Spike4RoomPageEntity::class],
    version = 1,
    exportSchema = false
)
abstract class Spike4RoomDatabase : RoomDatabase() {
    abstract fun spike4Dao(): Spike4RoomDao
}

data class RoomFts5CheckResult(
    val supportedViaRequeryFactory: Boolean,
    val sqliteVersionSeenByRoom: String,
    val indexedPageCount: Int,
    val keywordMatchPages: List<Int>,
    val phraseMatchPages: List<Int>,
    val roomRawQueryP50Us: Long,
    val roomRawQueryP95Us: Long,
    val error: String? = null
)

/**
 * Verifies whether Jetpack Room (2.8.5) can use [RequerySQLiteOpenHelperFactory]
 * alongside a manually managed FTS5 virtual table (since Room only provides @Fts3/@Fts4).
 */
object Spike4RoomTest {

    fun run(context: Context, pages: List<SyntheticDocumentGenerator.SyntheticPage>): RoomFts5CheckResult {
        val dbFile = context.getDatabasePath("spike4_room_fts5.db")
        dbFile.delete()
        context.getDatabasePath("spike4_room_fts5.db-wal").delete()
        context.getDatabasePath("spike4_room_fts5.db-shm").delete()

        var db: Spike4RoomDatabase? = null
        return try {
            db = Room.databaseBuilder(
                context.applicationContext,
                Spike4RoomDatabase::class.java,
                "spike4_room_fts5.db"
            )
                .openHelperFactory(RequerySQLiteOpenHelperFactory())
                .allowMainThreadQueries()
                .addCallback(object : RoomDatabase.Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE VIRTUAL TABLE IF NOT EXISTS room_pages_fts USING fts5(
                                title,
                                content,
                                content='room_pages',
                                content_rowid='page_num',
                                tokenize='unicode61'
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TRIGGER IF NOT EXISTS room_pages_ai AFTER INSERT ON room_pages BEGIN
                                INSERT INTO room_pages_fts(rowid, title, content)
                                VALUES (new.page_num, new.title, new.content);
                            END;
                            """.trimIndent()
                        )
                    }
                })
                .build()

            val dao = db.spike4Dao()
            val entities = pages.map {
                Spike4RoomPageEntity(pageNum = it.pageNum, title = it.title, content = it.content)
            }
            db.runInTransaction {
                dao.insertAll(entities)
            }

            val sqliteVer = dao.rawScalarString(SimpleSQLiteQuery("SELECT sqlite_version()"))
            val count = dao.countPages()

            val keywordQuery = SimpleSQLiteQuery(
                "SELECT rowid FROM room_pages_fts WHERE room_pages_fts MATCH ? ORDER BY rank",
                arrayOf("indemnification")
            )
            val phraseQuery = SimpleSQLiteQuery(
                "SELECT rowid FROM room_pages_fts WHERE room_pages_fts MATCH ? ORDER BY rank",
                arrayOf("\"force majeure clause\"")
            )

            val kwMatches = dao.rawMatchPageNums(keywordQuery)
            val phraseMatches = dao.rawMatchPageNums(phraseQuery)

            // Warmup + 100 measured runs via Room @RawQuery
            repeat(10) { dao.rawMatchPageNums(keywordQuery) }
            val nanos = LongArray(100)
            for (i in 0 until 100) {
                val t0 = System.nanoTime()
                dao.rawMatchPageNums(keywordQuery)
                nanos[i] = System.nanoTime() - t0
            }
            nanos.sort()
            val p50Us = (nanos[49] / 1000.0).roundToLong()
            val p95Us = (nanos[94] / 1000.0).roundToLong()

            RoomFts5CheckResult(
                supportedViaRequeryFactory = kwMatches.isNotEmpty() && phraseMatches.isNotEmpty(),
                sqliteVersionSeenByRoom = sqliteVer,
                indexedPageCount = count,
                keywordMatchPages = kwMatches,
                phraseMatchPages = phraseMatches,
                roomRawQueryP50Us = p50Us,
                roomRawQueryP95Us = p95Us
            )
        } catch (t: Throwable) {
            RoomFts5CheckResult(
                supportedViaRequeryFactory = false,
                sqliteVersionSeenByRoom = "error",
                indexedPageCount = 0,
                keywordMatchPages = emptyList(),
                phraseMatchPages = emptyList(),
                roomRawQueryP50Us = -1L,
                roomRawQueryP95Us = -1L,
                error = "${t::class.simpleName}: ${t.message}"
            )
        } finally {
            runCatching { db?.close() }
        }
    }
}
