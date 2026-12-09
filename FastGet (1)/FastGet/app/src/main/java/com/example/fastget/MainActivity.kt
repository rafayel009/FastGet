package com.example.fastget

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

private val Violet = Color(0xFF7C5CFF)
private val Cyan = Color(0xFF22D3EE)
private val Green = Color(0xFF4ADE80)
private val Red = Color(0xFFF87171)

class MainActivity : ComponentActivity() {

    private var pendingStart = false

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            // Downloads still work if denied – you just won't see the notification.
            if (pendingStart) DownloadService.start(this)
            pendingStart = false
        }

    private fun startServiceSafely() {
        val needsAsk = Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needsAsk) {
            pendingStart = true
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            DownloadService.start(this)
        }
    }

    /** Returns true if something was added. */
    private fun enqueue(text: String): Boolean {
        val links = DownloadQueue.parseLinks(text)
        if (links.isEmpty()) {
            toast("No valid link found"); return false
        }
        val n = DownloadQueue.add(links)
        if (n == 0) {
            toast("Already in the queue"); return false
        }
        toast(if (n == 1) "Added to queue" else "$n links added")
        startServiceSafely()
        return true
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun handleIntent(i: Intent?) {
        if (i?.action == Intent.ACTION_SEND) {
            i.getStringExtra(Intent.EXTRA_TEXT)?.let { enqueue(it) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        if (savedInstanceState == null) handleIntent(intent)

        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Violet)) {
                Screen(
                    onAdd = { enqueue(it) },
                    onPaste = {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                    }
                )
            }
        }
    }
}

// ---------------------------------------------------------------- UI

@Composable
private fun Screen(onAdd: (String) -> Boolean, onPaste: () -> String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val list by DownloadQueue.items.collectAsState()
    var text by remember { mutableStateOf("") }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF0A0A18), Color(0xFF15102E))))
            .drawBehind {
                val r = size.width * 0.85f
                drawCircle(
                    Brush.radialGradient(
                        listOf(Violet.copy(alpha = 0.45f), Color.Transparent),
                        center = Offset(size.width * 0.1f, size.height * 0.08f), radius = r
                    ),
                    radius = r, center = Offset(size.width * 0.1f, size.height * 0.08f)
                )
                drawCircle(
                    Brush.radialGradient(
                        listOf(Cyan.copy(alpha = 0.30f), Color.Transparent),
                        center = Offset(size.width * 0.95f, size.height * 0.6f), radius = r
                    ),
                    radius = r, center = Offset(size.width * 0.95f, size.height * 0.6f)
                )
            }
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(horizontal = 20.dp)
        ) {
            Header()
            Spacer(Modifier.height(18.dp))

            GlassCard {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text("Paste one or many links…", color = Color.White.copy(0.4f)) },
                    minLines = 2,
                    maxLines = 5,
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = Color.White.copy(0.35f),
                        unfocusedBorderColor = Color.White.copy(0.14f),
                        cursorColor = Cyan
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillButton("Paste", primary = false) {
                        val clip = onPaste()
                        if (clip.isNotBlank()) text = if (text.isBlank()) clip else text + "\n" + clip
                    }
                    PillButton("Add to queue", primary = true, modifier = Modifier.weight(1f)) {
                        if (onAdd(text)) text = ""
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "Downloads" + if (list.isNotEmpty()) "  ·  ${list.size}" else "",
                    color = Color.White.copy(0.75f), fontSize = 14.sp, fontWeight = FontWeight.Medium
                )
                if (list.any { it.finished }) {
                    Text(
                        "Clear finished", color = Cyan, fontSize = 13.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { DownloadQueue.clearFinished() }
                            .padding(6.dp)
                    )
                }
            }
            Spacer(Modifier.height(8.dp))

            if (list.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.TopCenter) {
                    Text(
                        "Nothing here yet.\nPaste links above, or share a link to FastGet from your browser.",
                        color = Color.White.copy(0.4f), fontSize = 14.sp,
                        lineHeight = 20.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(list, key = { it.id }) { item ->
                        ItemCard(item) {
                            if (item.finished) DownloadQueue.remove(item.id)
                            else DownloadService.cancelItem(context, item.id)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Header() {
    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(Brush.linearGradient(listOf(Violet, Cyan)))
        ) {
            Image(
                painterResource(R.drawable.ic_launcher_foreground), null,
                Modifier.fillMaxSize().scale(1.6f)
            )
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text("FastGet", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text("Fast multi-thread downloads", color = Color.White.copy(0.5f), fontSize = 13.sp)
        }
    }
}

@Composable
private fun GlassCard(content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.linearGradient(listOf(Color.White.copy(0.14f), Color.White.copy(0.05f))))
            .border(
                1.dp,
                Brush.linearGradient(listOf(Color.White.copy(0.40f), Color.White.copy(0.05f))),
                shape
            )
            .padding(16.dp),
        content = content
    )
}

@Composable
private fun PillButton(
    text: String, primary: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit
) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .clip(shape)
            .then(
                if (primary) Modifier.background(Brush.horizontalGradient(listOf(Violet, Cyan)))
                else Modifier
                    .background(Color.White.copy(0.08f))
                    .border(1.dp, Color.White.copy(0.18f), shape)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    }
}

@Composable
private fun ItemCard(item: Item, onAction: () -> Unit) {
    val accent = when (item.status) {
        Status.RUNNING -> Cyan
        Status.DONE -> Green
        Status.FAILED -> Red
        else -> Color.White.copy(0.45f)
    }
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    item.name, color = Color.White, fontSize = 15.sp,
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    item.info, color = accent, fontSize = 12.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                "✕", color = Color.White.copy(0.6f), fontSize = 16.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onAction)
                    .padding(10.dp)
            )
        }
        if (item.status == Status.RUNNING || item.status == Status.DONE) {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { item.progress },
                color = accent,
                trackColor = Color.White.copy(0.10f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
            )
        }
    }
}
