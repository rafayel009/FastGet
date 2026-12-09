package com.example.fastget

import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.*
import java.io.File

class MainActivity : ComponentActivity() {

    private val direct = SegmentedDownloader()
    private val fileExt = Regex(
        """\.(mp4|mkv|webm|avi|mov|mp3|m4a|zip|rar|7z|apk|pdf|iso)(\?.*)?$""",
        RegexOption.IGNORE_CASE
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val outDir = (getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir)
            .also { it.mkdirs() }

        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    var url by remember { mutableStateOf("") }
                    var progress by remember { mutableStateOf(0f) }
                    var status by remember { mutableStateOf("Paste a link to start") }
                    var job by remember { mutableStateOf<Job?>(null) }
                    val scope = rememberCoroutineScope()

                    Column(
                        Modifier.padding(20.dp).statusBarsPadding(),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text("FastGet", style = MaterialTheme.typography.headlineMedium)
                        OutlinedTextField(
                            value = url, onValueChange = { url = it },
                            label = { Text("Video / file link") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = {
                                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                url = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                            }) { Text("Paste") }

                            Button(onClick = {
                                job?.cancel()
                                job = scope.launch {
                                    progress = 0f
                                    status = "Starting…"
                                    try {
                                        if (fileExt.containsMatchIn(url.trim())) {
                                            downloadDirect(url.trim(), outDir,
                                                { p -> progress = p },
                                                { s -> status = s })
                                        } else {
                                            downloadWithYtDlp(url.trim(), outDir,
                                                { p -> progress = p },
                                                { s -> status = s })
                                        }
                                    } catch (e: CancellationException) {
                                        status = "Cancelled"
                                    } catch (e: Exception) {
                                        status = "Failed: ${e.message}"
                                    }
                                }
                            }) { Text("Download") }

                            OutlinedButton(onClick = { job?.cancel() }) { Text("Cancel") }
                        }
                        LinearProgressIndicator(
                            progress = { progress }, modifier = Modifier.fillMaxWidth()
                        )
                        Text(status)
                    }
                }
            }
        }
    }

    private suspend fun downloadDirect(
        url: String, dir: File,
        onP: (Float) -> Unit, onS: (String) -> Unit
    ) {
        val name = url.substringBefore('?').substringAfterLast('/').ifBlank { "download.bin" }
        val dest = File(dir, name)
        val t0 = System.currentTimeMillis()
        direct.download(url, dest, threads = 8) { done, total ->
            if (total > 0) onP(done.toFloat() / total)
            val secs = ((System.currentTimeMillis() - t0) / 1000.0).coerceAtLeast(0.1)
            onS("%.1f MB  •  %.2f MB/s".format(done / 1e6, done / 1e6 / secs))
        }
        onS("Done: ${dest.name}")
    }

    private suspend fun downloadWithYtDlp(
        url: String, dir: File,
        onP: (Float) -> Unit, onS: (String) -> Unit
    ) = withContext(Dispatchers.IO) {
        withContext(Dispatchers.Main) { onS("Preparing engine…") }
        YoutubeDL.getInstance().init(application)   // safe to call repeatedly
        val req = YoutubeDLRequest(url).apply {
            addOption("-o", "${dir.absolutePath}/%(title).80s.%(ext)s")
            addOption("-f", "bv*[height<=1080]+ba/b")
            addOption("--concurrent-fragments", "8")
            addOption("--no-mtime")
        }
        YoutubeDL.getInstance().execute(req) { progress, eta, _ ->
            launch(Dispatchers.Main) {
                onP((progress / 100f).coerceIn(0f, 1f))
                onS("%.0f%%  •  ETA %ds".format(progress, eta))
            }
        }
        withContext(Dispatchers.Main) { onS("Done – saved in app Downloads folder") }
    }
}
