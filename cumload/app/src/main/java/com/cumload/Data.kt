package com.cumload
import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "downloads")
data class Dl(
    @PrimaryKey val id: String, val url: String, val author: String, val thumb: String?, val height: Int,
    val total: Long, val done: Long, val status: String, val created: Long, val media: String?, val error: String?, val duration: Long
)

@Dao interface DlDao {
    @Query("SELECT * FROM downloads ORDER BY created DESC") fun all(): Flow<List<Dl>>
    @Query("SELECT COUNT(*) FROM downloads WHERE status IN ('QUEUED','RUNNING')") fun active(): Flow<Int>
    @Query("SELECT * FROM downloads WHERE id=:id") suspend fun get(id: String): Dl?
    @Query("SELECT * FROM downloads WHERE status='QUEUED' ORDER BY created LIMIT 1") suspend fun nextQueued(): Dl?
    @Query("UPDATE downloads SET status='QUEUED' WHERE status='RUNNING'") suspend fun resetRunning()
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(d: Dl)
    @Query("UPDATE downloads SET done=:done,total=:total WHERE id=:id") suspend fun progress(id: String, done: Long, total: Long)
    @Query("UPDATE downloads SET status=:s,error=:e WHERE id=:id") suspend fun status(id: String, s: String, e: String?)
    @Query("DELETE FROM downloads WHERE id=:id") suspend fun delete(id: String)
}

@Database(entities = [Dl::class], version = 1, exportSchema = false)
abstract class Db : RoomDatabase() { abstract fun dao(): DlDao }

class Prefs(c: Context) {
    private val sp = c.getSharedPreferences("p", 0)
    var maxParallel: Int get() = sp.getInt("mp", 5) set(v) { sp.edit().putInt("mp", v).apply() }
    var folder: String get() = sp.getString("f", "Movies/Cumload")!! set(v) { sp.edit().putString("f", v).apply() }
    var notify: Boolean get() = sp.getBoolean("n", true) set(v) { sp.edit().putBoolean("n", v).apply() }
}
