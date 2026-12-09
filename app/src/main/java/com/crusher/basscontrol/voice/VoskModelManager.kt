package com.crusher.basscontrol.voice

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Manages the one-time download and local extraction of the offline German Vosk speech model
 * (~45 MB) into app-private storage so Skullcandy Channel-11 voice control runs 100% offline.
 */
class VoskModelManager(private val context: Context) {

    companion object {
        private const val TAG = "VoskModelManager"
        private const val MODEL_URL =
            "https://alphacephei.com/vosk/models/vosk-model-small-de-0.15.zip"
        private const val MODEL_DIR_NAME = "vosk-model-small-de-0.15"
    }

    val modelDirectory: File
        get() = File(context.filesDir, MODEL_DIR_NAME)

    fun isModelReady(): Boolean {
        val dir = modelDirectory
        return dir.exists() &&
            dir.isDirectory &&
            File(dir, "am/final.mdl").exists() &&
            File(dir, "conf/model.conf").exists()
    }

    suspend fun downloadAndExtractModel(
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        if (isModelReady()) {
            onProgress(1f)
            return@withContext Result.success(modelDirectory)
        }

        val zipFile = File(context.cacheDir, "$MODEL_DIR_NAME.zip")
        try {
            onProgress(0.02f)
            val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
            }

            val responseCode = connection.responseCode
            if (responseCode !in 200..299) {
                throw IllegalStateException("HTTP $responseCode beim Laden des Sprachmodells")
            }

            val contentLength = connection.contentLengthLong.coerceAtLeast(45_000_000L)
            var downloaded = 0L

            BufferedInputStream(connection.inputStream, 32 * 1024).use { input ->
                FileOutputStream(zipFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        // 0..85% = download, 85..100% = unzip
                        val dlProgress = (downloaded.toFloat() / contentLength.toFloat()).coerceIn(0f, 1f)
                        onProgress(0.02f + dlProgress * 0.83f)
                    }
                }
            }
            connection.disconnect()

            // Extract zip safely into filesDir
            val targetRoot = context.filesDir.canonicalFile
            ZipInputStream(BufferedInputStream(zipFile.inputStream(), 32 * 1024)).use { zis ->
                val buffer = ByteArray(16 * 1024)
                var entry = zis.nextEntry
                while (entry != null) {
                    val outFile = File(targetRoot, entry.name).canonicalFile
                    if (!outFile.path.startsWith(targetRoot.path)) {
                        throw SecurityException("Ungültiger ZIP-Pfad: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            while (true) {
                                val read = zis.read(buffer)
                                if (read <= 0) break
                                fos.write(buffer, 0, read)
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            zipFile.delete()
            if (!isModelReady()) {
                throw IllegalStateException("Entpacktes Sprachmodell unvollständig")
            }

            onProgress(1f)
            Log.d(TAG, "Vosk German model ready at ${modelDirectory.absolutePath}")
            Result.success(modelDirectory)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to download/extract Vosk model", e)
            zipFile.delete()
            Result.failure(e)
        }
    }
}
