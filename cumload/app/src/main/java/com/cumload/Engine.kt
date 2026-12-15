package com.cumload
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

class AppError(msg: String) : Exception(msg)
data class Variant(val url: String, val height: Int, val bitrate: Int, val size: Long = -1)
data class Media(val tweetId: String, val author: String, val thumb: String?, val durationMs: Long, val variants: List<Variant>)

/** Mengambil metadata media publik lewat endpoint syndication publik (tanpa login). */
class Extractor(private val http: OkHttpClient) {
    fun tweetId(s: String) = Regex("""(?:twitter|x)\.com/\w+/status(?:es)?/(\d+)""").find(s)?.groupValues?.get(1)

    private fun token(id: String): String {
        val d = id.toDouble() / 1e15 * Math.PI
        var f = d - d.toLong()
        val sb = StringBuilder(d.toLong().toString(36))
        var n = 0
        while (f > 0 && n < 11) { f *= 36; val g = f.toInt(); sb.append(Character.forDigit(g, 36)); f -= g; n++ }
        return sb.toString().replace("0", "")
    }

    private fun size(u: String): Long = try {
        http.newCall(Request.Builder().url(u).head().build()).execute().use { it.header("Content-Length")?.toLongOrNull() ?: -1L }
    } catch (e: Exception) { -1L }

    suspend fun extract(link: String): Media = withContext(Dispatchers.IO) {
        val id = tweetId(link.trim()) ?: throw AppError("URL Twitter/X tidak valid")
        val req = Request.Builder().header("User-Agent", "Mozilla/5.0")
            .url("https://cdn.syndication.twimg.com/tweet-result?id=$id&lang=en&token=${token(id)}").build()
        val body = try {
            http.newCall(req).execute().use { r ->
                if (r.code == 404) throw AppError("Postingan tidak ditemukan atau tidak publik")
                if (!r.isSuccessful) throw AppError("Server error (${r.code})")
                r.body!!.string()
            }
        } catch (e: IOException) { throw AppError("Koneksi terputus, periksa internet") }
        val j = try { JSONObject(body) } catch (e: Exception) { throw AppError("Respons server tidak dikenali") }
        val details = j.optJSONArray("mediaDetails") ?: throw AppError("Postingan ini tidak memiliki video")
        for (i in 0 until details.length()) {
            val m = details.getJSONObject(i)
            val vi = m.optJSONObject("video_info") ?: continue
            val arr = vi.getJSONArray("variants")
            val raw = (0 until arr.length()).map { arr.getJSONObject(it) }.filter { it.optString("content_type") == "video/mp4" }.map {
                val u = it.getString("url")
                val h = Regex("""/(\d+)x(\d+)/""").find(u)?.groupValues?.get(2)?.toInt() ?: 0
                Variant(u, h, it.optInt("bitrate"))
            }.sortedWith(compareByDescending<Variant> { it.height }.thenByDescending { it.bitrate }).distinctBy { it.height }
            if (raw.isEmpty()) continue
            val sized = raw.map { async { it.copy(size = size(it.url)) } }.awaitAll()
            return@withContext Media(id, j.optJSONObject("user")?.optString("screen_name") ?: "unknown",
                m.optString("media_url_https").ifEmpty { null }, vi.optLong("duration_millis"), sized)
        }
        throw AppError("Postingan ini tidak memiliki video yang dapat diunduh")
    }
}

/** Downloader dengan resume (HTTP Range) dan verifikasi ukuran file. */
class Downloader(private val http: OkHttpClient) {
    suspend fun fetch(url: String, f: File, onProgress: suspend (Long, Long) -> Unit): Long = withContext(Dispatchers.IO) {
        var have = if (f.exists()) f.length() else 0L
        val rb = Request.Builder().url(url)
        if (have > 0) rb.header("Range", "bytes=$have-")
        http.newCall(rb.build()).execute().use { r ->
            if (r.code == 416) return@withContext have
            if (!r.isSuccessful) throw AppError("Server error (${r.code})")
            val resumed = r.code == 206
            if (!resumed) have = 0
            val len = r.body!!.contentLength()
            val total = if (len > 0) have + len else -1L
            FileOutputStream(f, resumed).use { out ->
                r.body!!.byteStream().use { inp ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        ensureActive()
                        val n = inp.read(buf); if (n < 0) break
                        out.write(buf, 0, n); have += n
                        onProgress(have, total)
                    }
                }
            }
            if (total > 0 && have != total) { f.delete(); throw AppError("File tidak lengkap, coba lagi") }
        }
        have
    }
}
