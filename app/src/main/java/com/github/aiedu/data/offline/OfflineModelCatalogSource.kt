package com.github.aiedu.data.offline

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class OfflineModelCatalogSource(private val context: Context) {
    suspend fun loadBundled(): List<OfflineModel> = withContext(Dispatchers.IO) {
        val json = context.assets.open(CATALOG_ASSET).bufferedReader().use { it.readText() }
        OfflineModelCatalogParser.parse(json)
    }

    suspend fun refresh(remoteUrl: String): List<OfflineModel> = withContext(Dispatchers.IO) {
        val url = URL(remoteUrl.trim())
        require(url.protocol == "https") { "Địa chỉ danh mục từ xa phải dùng HTTPS." }
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            instanceFollowRedirects = true
        }
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("Không tải được danh mục model (HTTP ${connection.responseCode}).")
            }
            connection.inputStream.bufferedReader().use { reader ->
                OfflineModelCatalogParser.parse(reader.readText())
            }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val CATALOG_ASSET = "offline_model_catalog.json"
    }
}
