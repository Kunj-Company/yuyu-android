package com.twilighty.yuyu.feature.attendee.common

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.twilighty.yuyu.core.common.dispatchers.Dispatcher
import com.twilighty.yuyu.core.common.dispatchers.YuyuDispatcher
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.network.di.BareClient
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Downloads certificate JPEGs and saves them to Pictures/Yuyu or prepares them for sharing. */
interface CertificateStore {
    /** Saves the JPEG at [url] to the gallery (Pictures/Yuyu). */
    suspend fun saveToGallery(url: String, title: String): AppResult<Uri>

    /** Downloads to the app cache and returns a shareable content URI. */
    suspend fun prepareShare(url: String, title: String): AppResult<Uri>
}

@Singleton
class AndroidCertificateStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:BareClient private val client: OkHttpClient,
    @param:Dispatcher(YuyuDispatcher.IO) private val io: CoroutineDispatcher,
) : CertificateStore {

    override suspend fun saveToGallery(url: String, title: String): AppResult<Uri> = withContext(io) {
        val bytes = when (val r = download(url)) {
            is AppResult.Success -> r.data
            is AppResult.Failure -> return@withContext r
        }
        try {
            AppResult.Success(writeToMediaStore(bytes, fileName(title)))
        } catch (e: IOException) {
            AppResult.Failure(AppError.Unknown("Couldn't save the certificate. Check your storage and try again."))
        } catch (e: SecurityException) {
            AppResult.Failure(AppError.Forbidden("Allow Yuyu to save photos, then try again."))
        }
    }

    override suspend fun prepareShare(url: String, title: String): AppResult<Uri> = withContext(io) {
        val bytes = when (val r = download(url)) {
            is AppResult.Success -> r.data
            is AppResult.Failure -> return@withContext r
        }
        try {
            val dir = File(context.cacheDir, "certificates").apply { mkdirs() }
            val file = File(dir, fileName(title))
            file.writeBytes(bytes)
            AppResult.Success(FileProvider.getUriForFile(context, "${context.packageName}.attendee.files", file))
        } catch (e: IOException) {
            AppResult.Failure(AppError.Unknown("Couldn't prepare the certificate to share."))
        }
    }

    private fun download(url: String): AppResult<ByteArray> {
        if (!isSafeHttpUrl(url)) return AppResult.Failure(AppError.Unknown("That certificate link isn't valid."))
        return try {
            client.newCall(Request.Builder().url(url).header("Accept", "image/jpeg").build()).execute().use { response ->
                certificateResult(response.code, response.header("Content-Type"), response.header("Retry-After"), response.body.contentLength()) {
                    readBounded(response.body.byteStream())
                }
            }
        } catch (e: IOException) {
            AppResult.Failure(AppError.Network())
        } catch (e: IllegalArgumentException) {
            AppResult.Failure(AppError.Unknown("That certificate link isn't valid."))
        }
    }

    private fun writeToMediaStore(bytes: ByteArray, name: String): Uri {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Yuyu")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: throw IOException("insert failed")
            resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: throw IOException("open failed")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            return uri
        }
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Yuyu").apply { mkdirs() }
        val file = File(dir, name)
        file.writeBytes(bytes)
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            @Suppress("DEPRECATION")
            put(MediaStore.Images.Media.DATA, file.absolutePath)
        }
        return resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: Uri.fromFile(file)
    }

    private fun fileName(title: String): String {
        val base = title.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(48).ifEmpty { "certificate" }
        return "yuyu-certificate-$base.jpg"
    }
}

/** Certificates render to about 1 MB; anything far larger isn't one (and must not fill a small phone's heap). */
internal const val MAX_CERTIFICATE_BYTES: Long = 10L * 1024 * 1024

/**
 * Maps a certificate download (`GET /api/feedback/certificate/:token`) to a
 * result: only a JPEG is saved (by Content-Type and the JPEG start bytes), 429
 * and 503 ("busy") carry Retry-After, and an oversized body is refused instead
 * of exhausting memory.
 */
internal fun certificateResult(
    code: Int,
    contentType: String?,
    retryAfter: String?,
    contentLength: Long,
    read: () -> ByteArray?,
): AppResult<ByteArray> {
    val wait = retryAfter?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
    return when {
        code in 200..299 -> {
            val type = contentType?.substringBefore(';')?.trim()?.lowercase()
            when {
                type != null && type != "image/jpeg" && type != "image/jpg" ->
                    AppResult.Failure(AppError.Unknown("The server didn't send a certificate image. Try again later."))
                contentLength > MAX_CERTIFICATE_BYTES -> AppResult.Failure(AppError.Unknown("This certificate is too large to save."))
                else -> {
                    val bytes = read() ?: return AppResult.Failure(AppError.Unknown("This certificate is too large to save."))
                    if (isJpeg(bytes)) {
                        AppResult.Success(bytes)
                    } else {
                        AppResult.Failure(AppError.Unknown("The server didn't send a certificate image. Try again later."))
                    }
                }
            }
        }
        code == 404 -> AppResult.Failure(AppError.NotFound("This certificate is no longer available."))
        code == 429 -> AppResult.Failure(AppError.RateLimited("Too many certificate downloads.", wait ?: 60))
        code == 503 -> AppResult.Failure(AppError.RateLimited("The server is busy making certificates.", wait ?: 60))
        else -> AppResult.Failure(AppError.Server())
    }
}

/** Reads at most [MAX_CERTIFICATE_BYTES]; null when the body is larger. */
internal fun readBounded(input: java.io.InputStream, limit: Long = MAX_CERTIFICATE_BYTES): ByteArray? {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        total += n
        if (total > limit) return null
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}

/** JPEG files start with the SOI marker `FF D8 FF`. */
internal fun isJpeg(bytes: ByteArray): Boolean =
    bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
