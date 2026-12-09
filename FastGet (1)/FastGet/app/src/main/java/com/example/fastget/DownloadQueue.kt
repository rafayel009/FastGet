package com.example.fastget

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.net.URI
import java.util.concurrent.atomic.AtomicLong

enum class Status { QUEUED, RUNNING, DONE, FAILED, CANCELLED }

data class Item(
    val id: Long,
    val url: String,
    val name: String,
    val progress: Float = 0f,
    val info: String = "Waiting in queue",
    val status: Status = Status.QUEUED
) {
    val finished: Boolean
        get() = status == Status.DONE || status == Status.FAILED || status == Status.CANCELLED
}

object DownloadQueue {
    private val _items = MutableStateFlow<List<Item>>(emptyList())
    val items: StateFlow<List<Item>> = _items.asStateFlow()
    private val ids = AtomicLong(1)

    private val directExt = Regex(
        """\.(mp4|mkv|webm|avi|mov|mp3|m4a|zip|rar|7z|apk|pdf|iso)(\?.*)?$""",
        RegexOption.IGNORE_CASE
    )

    fun isDirect(url: String) = directExt.containsMatchIn(url)

    fun parseLinks(text: String): List<String> =
        Regex("""https?://[^\s<>"']+""").findAll(text)
            .map { it.value.trimEnd(',', ')', '.') }
            .distinct().toList()

    private fun displayName(url: String): String {
        val file = url.substringBefore('?').substringAfterLast('/')
        if (file.contains('.') && file.length < 80) return file
        val host = runCatching { URI(url).host }.getOrNull()?.removePrefix("www.")
        return host ?: url
    }

    /** Returns how many links were actually added (duplicates of active ones are skipped). */
    fun add(urls: List<String>): Int {
        val active = _items.value.filter { !it.finished }.map { it.url }.toSet()
        val fresh = urls.filter { it !in active }
        val newItems = fresh.map { Item(ids.getAndIncrement(), it, displayName(it)) }
        _items.update { it + newItems }
        return newItems.size
    }

    fun update(id: Long, f: (Item) -> Item) {
        _items.update { list -> list.map { if (it.id == id) f(it) else it } }
    }

    fun find(id: Long): Item? = _items.value.firstOrNull { it.id == id }

    fun nextQueued(): Item? = _items.value.firstOrNull { it.status == Status.QUEUED }

    fun remove(id: Long) = _items.update { l -> l.filter { it.id != id } }

    fun clearFinished() = _items.update { l -> l.filter { !it.finished } }
}
