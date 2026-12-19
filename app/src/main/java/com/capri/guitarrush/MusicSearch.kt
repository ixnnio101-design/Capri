package com.capri.guitarrush

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class SearchTrack(
    val title: String,
    val artist: String,
    val album: String,
    val artworkUrl: String,
    val previewUrl: String
)

object MusicSearch {
    fun search(query: String): List<SearchTrack> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val connection = URL("https://itunes.apple.com/search?term=$encoded&entity=song&limit=25").openConnection() as HttpURLConnection
        connection.connectTimeout = 10000
        connection.readTimeout = 15000
        connection.setRequestProperty("User-Agent", "CapriGuitarRush/0.2")
        try {
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val results = JSONObject(body).optJSONArray("results") ?: return emptyList()
            return (0 until results.length()).mapNotNull { index ->
                val item = results.optJSONObject(index) ?: return@mapNotNull null
                val preview = item.optString("previewUrl")
                if (preview.isBlank() || preview == "null") return@mapNotNull null
                SearchTrack(
                    item.optString("trackName", "Без названия"),
                    item.optString("artistName", "Неизвестный исполнитель"),
                    item.optString("collectionName", ""),
                    item.optString("artworkUrl100", ""),
                    preview
                )
            }
        } finally {
            connection.disconnect()
        }
    }

    fun downloadPreview(context: Context, track: SearchTrack): File {
        val connection = URL(track.previewUrl).openConnection() as HttpURLConnection
        connection.connectTimeout = 10000
        connection.readTimeout = 20000
        try {
            require(connection.responseCode in 200..299) { "Музыкальный фрагмент недоступен" }
            val file = File(context.cacheDir, "preview_${track.title.hashCode()}.m4a")
            connection.inputStream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= 15 * 1024 * 1024) { "Превью слишком большое" }
                        output.write(buffer, 0, count)
                    }
                }
            }
            return file
        } finally {
            connection.disconnect()
        }
    }
}
