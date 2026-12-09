package com.example.downtube

import android.content.Context
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

/** Historial de búsquedas (más reciente primero), guardado en SharedPreferences. */
class SearchHistory(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("search_history", Context.MODE_PRIVATE)

    fun load(): List<String> =
        prefs.getString("items", "")!!.split('\n').filter { it.isNotBlank() }

    fun add(query: String): List<String> {
        val q = query.trim().replace('\n', ' ')
        if (q.isEmpty()) return load()
        return save((listOf(q) + load().filterNot { it.equals(q, ignoreCase = true) }).take(MAX))
    }

    fun remove(query: String): List<String> = save(load().filterNot { it == query })

    private fun save(items: List<String>): List<String> {
        prefs.edit().putString("items", items.joinToString("\n")).apply()
        return items
    }

    private companion object {
        const val MAX = 15
    }
}

/** Videos para la pantalla de inicio: tendencias de YouTube; si no hay, una búsqueda de respaldo. Llamar fuera del hilo principal. */
fun loadHomeFeed(history: List<String>): List<VideoItem> {
    runCatching {
        val kiosk = ServiceList.YouTube.kioskList.getDefaultKioskExtractor()
        kiosk.fetchPage()
        // Sin directos: la mayoría de tendencias son transmisiones en vivo
        kiosk.initialPage.items.filterIsInstance<StreamInfoItem>()
            .filter { it.streamType == StreamType.VIDEO_STREAM }
            .map { it.toVideoItem() }
    }.getOrNull()?.takeIf { it.size >= 5 }?.let { return it }

    val term = history.randomOrNull() ?: "música popular"
    val search = ServiceList.YouTube.getSearchExtractor(term)
    search.fetchPage()
    return search.initialPage.items.filterIsInstance<StreamInfoItem>()
        .filter { it.streamType == StreamType.VIDEO_STREAM }
        .map { it.toVideoItem() }.shuffled()
}
