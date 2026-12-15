package com.github.aiedu.data.offline

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

class ModelDownloadFileStore(private val filesDir: File) {
    private val modelDirectory = File(filesDir, MODEL_DIRECTORY)

    fun partialFile(model: OfflineModel): File = File(modelDirectory, "${safeId(model.id)}.litertlm.part")

    fun finalFile(model: OfflineModel): File = File(modelDirectory, "${safeId(model.id)}.litertlm")

    fun registerablePath(file: File): String? {
        val directory = modelDirectory.canonicalFile
        val candidate = file.canonicalFile
        return candidate.takeIf {
            it.parentFile == directory && it.isFile && it.extension.equals("litertlm", ignoreCase = true)
        }?.absolutePath
    }

    fun promote(partial: File, destination: File) {
        try {
            Files.move(
                partial.toPath(),
                destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (error: IOException) {
            throw IOException("Không thể hoàn tất lưu model đã tải.", error)
        }
    }

    fun ensureDirectory() {
        if (!modelDirectory.exists() && !modelDirectory.mkdirs()) {
            throw IOException("Không thể tạo thư mục lưu model.")
        }
        if (!modelDirectory.isDirectory) throw IOException("Đường dẫn lưu model không hợp lệ.")
    }

    private fun safeId(id: String): String {
        require(id.matches(Regex("[a-zA-Z0-9._-]{1,80}"))) { "Mã model không hợp lệ." }
        return id
    }

    private companion object {
        const val MODEL_DIRECTORY = "offline-models"
    }
}

class OfflineModelDownloader(private val fileStore: ModelDownloadFileStore) {
    suspend fun download(
        model: OfflineModel,
        onProgress: (ModelDownloadProgress) -> Unit
    ): File = withContext(Dispatchers.IO) {
        require(model.sizeBytes in 1L..MAX_MODEL_BYTES) { "Dung lượng model vượt giới hạn tải an toàn." }
        fileStore.ensureDirectory()
        val partial = fileStore.partialFile(model)
        val destination = fileStore.finalFile(model)
        var existingBytes = partial.length()
        if (existingBytes > model.sizeBytes) {
            if (!partial.delete()) throw IOException("Không thể làm mới tệp tải dở.")
            existingBytes = 0L
        }
        val requiredBytes = (model.sizeBytes - existingBytes).coerceAtLeast(0L) + MIN_FREE_SPACE_BYTES
        if ((partial.parentFile?.usableSpace ?: 0L) < requiredBytes) {
            throw IOException("Không đủ dung lượng trống để tải model an toàn.")
        }

        val connection = (URL(model.downloadUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECTION_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            if (existingBytes > 0L) setRequestProperty("Range", "bytes=$existingBytes-")
        }
        try {
            val responseCode = connection.responseCode
            val append = existingBytes > 0L && responseCode == HttpURLConnection.HTTP_PARTIAL
            if (responseCode !in listOf(HttpURLConnection.HTTP_OK, HttpURLConnection.HTTP_PARTIAL)) {
                throw IOException("Không thể tải model (HTTP $responseCode).")
            }
            if (existingBytes > 0L && responseCode == HttpURLConnection.HTTP_PARTIAL) {
                val contentRange = connection.getHeaderField("Content-Range")
                if (contentRange?.startsWith("bytes $existingBytes-", ignoreCase = true) != true) {
                    throw IOException("Máy chủ trả về phạm vi tải tiếp không hợp lệ.")
                }
            }
            if (existingBytes > 0L && !append) {
                existingBytes = 0L
            }
            val downloadedAtStart = existingBytes
            connection.inputStream.use { input ->
                FileOutputStream(partial, append).buffered().use { output ->
                    transfer(input, output, downloadedAtStart, model, onProgress)
                }
            }
            if (partial.length() != model.sizeBytes) {
                throw IOException("Kích thước model tải về không khớp danh mục.")
            }
            model.sha256?.takeIf { it.isNotBlank() }?.let { expected ->
                if (!sha256(partial).equals(expected, ignoreCase = true)) {
                    partial.delete()
                    throw IOException("Kiểm tra SHA-256 thất bại; tệp tải về đã bị xóa.")
                }
            }
            fileStore.promote(partial, destination)
            destination
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun transfer(
        input: java.io.InputStream,
        output: java.io.OutputStream,
        startingBytes: Long,
        model: OfflineModel,
        onProgress: (ModelDownloadProgress) -> Unit
    ) {
        var downloaded = startingBytes
        val buffer = ByteArray(COPY_BUFFER_SIZE)
        onProgress(ModelDownloadProgress(downloaded, model.sizeBytes))
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            downloaded += count
            if (downloaded > model.sizeBytes) throw IOException("Tệp tải về lớn hơn dung lượng dự kiến.")
            output.write(buffer, 0, count)
            onProgress(ModelDownloadProgress(downloaded, model.sizeBytes))
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(COPY_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val COPY_BUFFER_SIZE = 64 * 1024
        const val MIN_FREE_SPACE_BYTES = 128L * 1024 * 1024
        const val CONNECTION_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val MAX_MODEL_BYTES = 5_000_000_000L
    }
}
