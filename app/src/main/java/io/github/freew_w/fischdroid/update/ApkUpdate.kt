package io.github.freew_w.fischdroid.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import io.github.freew_w.fischdroid.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class UpdateException(val messageRes: Int) : Exception()

object ApkUpdate {
    private const val MIME_APK = "application/vnd.android.package-archive"
    private const val MAX_APK_BYTES = 200L * 1024 * 1024

    /** Downloads the release APK into the cache and returns it. [onProgress] runs on the IO thread. */
    suspend fun download(
        context: Context,
        release: LatestRelease,
        onProgress: (Int) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val target = File(dir, "update.apk")
        val partial = File(dir, "update.apk.part")

        val connection = (URL(release.apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "FischDroid")
            setRequestProperty("Accept", "application/octet-stream")
        }
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw UpdateException(R.string.update_error_download)
            }
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: release.apkSize ?: -1L
            if (total > MAX_APK_BYTES) throw UpdateException(R.string.update_error_download)
            var copied = 0L
            connection.inputStream.use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        copied += read
                        if (copied > MAX_APK_BYTES) {
                            throw UpdateException(R.string.update_error_download)
                        }
                        if (total > 0) onProgress(((copied * 100) / total).toInt())
                    }
                    output.flush()
                    output.fd.sync()
                }
            }
            onProgress(100)
            if (!partial.renameTo(target)) {
                throw UpdateException(R.string.update_error_download)
            }
            target
        } catch (e: IOException) {
            throw UpdateException(R.string.update_error_download)
        } finally {
            connection.disconnect()
            partial.delete()
        }
    }

    /**
     * Checks the downloaded APK is our package, newer than the installed build, signed by the
     * installed app's key, and matches the release digest when GitHub publishes one.
     */
    fun verify(context: Context, file: File, expectedSha256: String?) {
        if (expectedSha256 != null && !expectedSha256.equals(sha256Of(file), ignoreCase = true)) {
            throw UpdateException(R.string.update_error_integrity)
        }

        val manager = context.packageManager
        val flags = signatureFlags()
        @Suppress("DEPRECATION")
        val installed = manager.getPackageInfo(context.packageName, flags)
        val archive = manager.getPackageArchiveInfo(file.absolutePath, flags)
            ?: throw UpdateException(R.string.update_error_integrity)

        if (archive.packageName != context.packageName) {
            throw UpdateException(R.string.update_error_integrity)
        }
        if (versionCode(archive) <= versionCode(installed)) {
            throw UpdateException(R.string.update_error_integrity)
        }

        val installedSignatures = signatureDigests(installed)
        val archiveSignatures = signatureDigests(archive)
        if (installedSignatures == null || archiveSignatures != installedSignatures) {
            throw UpdateException(R.string.update_error_signature)
        }
    }

    /** Hands the verified APK to the system package installer for the confirmation prompt. */
    fun install(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, MIME_APK)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            throw UpdateException(R.string.update_error_install)
        }
    }

    private fun signatureFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }

    private fun versionCode(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }

    private fun signatureDigests(info: PackageInfo): Set<String>? {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }
        return signatures?.map { sha256(it.toByteArray()) }?.toSet()
    }

    private fun sha256Of(file: File): String =
        MessageDigest.getInstance("SHA-256").apply {
            file.inputStream().use { input ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    update(buffer, 0, read)
                }
            }
        }.digest().toHex()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
