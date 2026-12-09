package com.example.fastget

import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class SegmentedDownloader(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
) {

    suspend fun download(
        url: String,
        dest: File,
        threads: Int = 8,
        onProgress: (done: Long, total: Long) -> Unit
    ) = withContext(Dispatchers.IO) {
        var total = -1L
        var ranges = false
        client.newCall(Request.Builder().url(url).head().build()).execute().use { r ->
            total = r.header("Content-Length")?.toLongOrNull() ?: -1L
            ranges = r.header("Accept-Ranges")?.contains("bytes", true) == true
        }

        if (total <= 0 || !ranges) {
            single(url, dest, onProgress)
            return@withContext
        }

        RandomAccessFile(dest, "rw").use { it.setLength(total) }
        val done = AtomicLong(0)
        val chunk = total / threads

        coroutineScope {
            (0 until threads).map { i ->
                val start = i * chunk
                val end = if (i == threads - 1) total - 1 else start + chunk - 1
                async { part(url, dest, start, end, done, total, onProgress) }
            }.awaitAll()
        }
    }

    private suspend fun part(
        url: String, dest: File, start: Long, end: Long,
        done: AtomicLong, total: Long, onProgress: (Long, Long) -> Unit
    ) {
        var pos = start
        var attempts = 0
        while (pos <= end) {
            try {
                val req = Request.Builder().url(url)
                    .header("Range", "bytes=$pos-$end").build()
                client.newCall(req).execute().use { resp ->
                    if (resp.code != 206) throw RuntimeException("Server ignored Range (${resp.code})")
                    RandomAccessFile(dest, "rw").use { raf ->
                        raf.seek(pos)
                        val buf = ByteArray(64 * 1024)
                        val input = resp.body!!.byteStream()
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            raf.write(buf, 0, n)
                            pos += n
                            onProgress(done.addAndGet(n.toLong()), total)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (++attempts >= 5) throw e
                delay(1000L * attempts)   // resume from `pos`
            }
        }
    }

    private suspend fun single(url: String, dest: File, onProgress: (Long, Long) -> Unit) {
        client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
            val total = resp.body?.contentLength() ?: -1L
            var done = 0L
            dest.outputStream().use { out ->
                val input = resp.body!!.byteStream()
                val buf = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    onProgress(done, total)
                }
            }
        }
    }
}
