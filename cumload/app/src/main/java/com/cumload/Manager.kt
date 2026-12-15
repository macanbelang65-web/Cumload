package com.cumload
import android.app.*
import android.content.*
import android.net.Uri
import android.os.IBinder
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.room.Room
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class Live(val speed: Long, val eta: Long)

class DlManager(private val ctx: Context, val dao: DlDao, private val dl: Downloader, val prefs: Prefs, private val scope: CoroutineScope) {
    private val jobs = ConcurrentHashMap<String, Job>()
    private val _live = MutableStateFlow<Map<String, Live>>(emptyMap())
    val live = _live.asStateFlow()
    private val lock = Mutex()

    private fun part(id: String) = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "$id.part")

    fun recover() { scope.launch { dao.resetRunning(); pump() } }

    suspend fun enqueue(m: Media, v: Variant): Boolean {
        val id = "${m.tweetId}_${v.height}"
        val ex = dao.get(id)
        if (ex != null && ex.status != "FAILED") return false
        dao.put(Dl(id, v.url, m.author, m.thumb, v.height, v.size, 0, "QUEUED", System.currentTimeMillis(), null, null, m.durationMs))
        pump(); return true
    }

    fun pump() {
        scope.launch {
            lock.withLock {
                while (jobs.size < prefs.maxParallel) {
                    val n = dao.nextQueued() ?: break
                    dao.status(n.id, "RUNNING", null)
                    jobs[n.id] = scope.launch { run(n) }
                }
                if (jobs.isNotEmpty()) runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, DownloadService::class.java)) }
            }
        }
    }

    private suspend fun run(n: Dl) {
        val p = part(n.id)
        var last = System.nanoTime(); var lastB = p.length()
        try {
            if (n.total > 0 && p.parentFile!!.usableSpace < n.total - p.length() + 20_000_000) throw AppError("Penyimpanan penuh")
            val total = dl.fetch(n.url, p) { d, t ->
                val now = System.nanoTime()
                if (now - last > 700_000_000) {
                    val spd = ((d - lastB) * 1e9 / (now - last)).toLong()
                    lastB = d; last = now
                    _live.update { it + (n.id to Live(spd, if (spd > 0 && t > 0) (t - d) / spd else -1)) }
                    dao.progress(n.id, d, t)
                }
            }
            val uri = save(p, n)
            dao.put((dao.get(n.id) ?: n).copy(status = "DONE", media = uri.toString(), done = total, total = total, error = null))
            p.delete()
            if (prefs.notify) notifyDone(n)
        } catch (e: CancellationException) { throw e
        } catch (e: AppError) { dao.status(n.id, "FAILED", e.message)
        } catch (e: IOException) { dao.status(n.id, "FAILED", "Koneksi terputus")
        } catch (e: Exception) { dao.status(n.id, "FAILED", e.message ?: "Error tidak diketahui")
        } finally {
            jobs.remove(n.id); _live.update { it - n.id }; pump()
        }
    }

    private fun save(p: File, n: Dl): Uri {
        val cr = ctx.contentResolver
        val cv = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "Cumload_${n.id}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, prefs.folder)
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = cr.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), cv) ?: throw AppError("Gagal menyimpan ke galeri")
        try {
            cr.openOutputStream(uri)!!.use { o -> p.inputStream().use { it.copyTo(o) } }
        } catch (e: IOException) { cr.delete(uri, null, null); throw AppError("Penyimpanan penuh atau tidak dapat ditulis") }
        cv.clear(); cv.put(MediaStore.Video.Media.IS_PENDING, 0); cr.update(uri, cv, null, null)
        return uri
    }

    private fun notifyDone(n: Dl) {
        val nt = NotificationCompat.Builder(ctx, "done").setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Unduhan selesai").setContentText("@${n.author} · ${n.height}p").setAutoCancel(true).build()
        ctx.getSystemService(NotificationManager::class.java).notify(n.id.hashCode(), nt)
    }

    suspend fun pause(id: String) { dao.status(id, "PAUSED", null); jobs[id]?.cancelAndJoin() }
    suspend fun resume(id: String) { dao.status(id, "QUEUED", null); pump() }
    suspend fun remove(d: Dl) {
        jobs[d.id]?.cancelAndJoin()
        d.media?.let { runCatching { ctx.contentResolver.delete(Uri.parse(it), null, null) } }
        part(d.id).delete(); dao.delete(d.id)
    }
}

class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    override fun onBind(i: Intent?): IBinder? = null
    private fun note(t: String) = NotificationCompat.Builder(this, "dl").setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle("Cumload").setContentText(t).setOngoing(true).build()
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        startForeground(1, note("Mengunduh…"), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        scope.launch {
            (application as CumApp).db.dao().active().collect {
                if (it == 0) stopSelf() else getSystemService(NotificationManager::class.java).notify(1, note("$it unduhan aktif"))
            }
        }
        return START_NOT_STICKY
    }
    override fun onDestroy() { scope.cancel() }
}

class CumApp : Application() {
    lateinit var db: Db; lateinit var prefs: Prefs; lateinit var extractor: Extractor; lateinit var mgr: DlManager
    override fun onCreate() {
        super.onCreate()
        db = Room.databaseBuilder(this, Db::class.java, "cum.db").build()
        prefs = Prefs(this)
        val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
        extractor = Extractor(http)
        mgr = DlManager(this, db.dao(), Downloader(http), prefs, CoroutineScope(SupervisorJob() + Dispatchers.Default))
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("dl", "Unduhan aktif", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel("done", "Unduhan selesai", NotificationManager.IMPORTANCE_DEFAULT))
    }
}
