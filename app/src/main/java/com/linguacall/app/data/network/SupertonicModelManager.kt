package com.linguacall.app.data.network

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Downloads/reinstalls the Supertonic 3 sherpa-onnx model from inside the app. */
object SupertonicModelManager {
    private const val ARCHIVE_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2"
    private const val MODEL_DIR = "supertonic-3"
    private const val TEMP_ARCHIVE = "supertonic-3.tar.bz2.part"

    private val requiredFiles = listOf(
        "duration_predictor.int8.onnx",
        "text_encoder.int8.onnx",
        "vector_estimator.int8.onnx",
        "vocoder.int8.onnx",
        "tts.json",
        "unicode_indexer.bin",
        "voice.bin"
    )

    fun modelDirectory(context: Context): File = File(context.filesDir, MODEL_DIR)

    fun isInstalled(context: Context): Boolean {
        val dir = modelDirectory(context)
        return requiredFiles.all { File(dir, it).isFile && File(dir, it).length() > 0L }
    }

    suspend fun download(
        context: Context,
        force: Boolean = false,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!force && isInstalled(context)) return@withContext Result.success(Unit)

        val target = modelDirectory(context)
        val temp = File(context.filesDir, TEMP_ARCHIVE)
        target.mkdirs()

        try {
            val connection = (URL(ARCHIVE_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                requestMethod = "GET"
                instanceFollowRedirects = true
            }
            connection.connect()
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("Model download failed: HTTP ${connection.responseCode}")
            }

            val total = connection.contentLengthLong
            BufferedInputStream(connection.inputStream, 64 * 1024).use { input ->
                FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var downloaded = 0L
                    var lastPercent = -1
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (total > 0) {
                            val percent = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(downloaded, total)
                            }
                        }
                    }
                    if (total <= 0L) onProgress(downloaded, downloaded)
                }
            }
            connection.disconnect()

            if (force) target.listFiles()?.forEach { it.delete() }
            extractRequiredFiles(temp, target)
            if (!isInstalled(context)) {
                throw IllegalStateException("The downloaded SonicTTS model is incomplete")
            }
            temp.delete()
            Result.success(Unit)
        } catch (e: CancellationException) {
            temp.delete()
            throw e
        } catch (e: Exception) {
            temp.delete()
            Result.failure(e)
        }
    }

    private fun extractRequiredFiles(archive: File, target: File) {
        TarArchiveInputStream(
            BZip2CompressorInputStream(
                BufferedInputStream(FileInputStream(archive), 64 * 1024),
                true
            )
        ).use { tar ->
            while (true) {
                val entry = tar.nextTarEntry ?: break
                if (entry.isDirectory) continue
                val fileName = entry.name.substringAfterLast('/')
                if (fileName !in requiredFiles) continue

                val out = File(target, fileName)
                FileOutputStream(out).use { output -> tar.copyTo(output, 64 * 1024) }
            }
        }
    }
}
