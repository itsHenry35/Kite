package com.henry.kite.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal class InvalidUpdate(message: String) : IOException(message)

internal class GitHubUpdater(private val context: Context) {

    suspend fun check(): GitHubRelease? = withContext(Dispatchers.IO) {
        val installed = installedPackage().versionName.orEmpty()
        val response = URL(LATEST_RELEASE).openHttps(setOf("api.github.com"))
        try {
            response.setRequestProperty("Accept", "application/vnd.github+json")
            val code = response.responseCode
            if (code != HttpsURLConnection.HTTP_OK) throw IOException("GitHub returned $code")
            response.inputStream.bufferedReader().use { reader ->
                parseRelease(
                    JSONObject(reader.readText()),
                    installed,
                )
            }
        } finally {
            response.disconnect()
        }
    }

    private fun parseRelease(release: JSONObject, installed: String): GitHubRelease? {
        if (release.optBoolean("draft") || release.optBoolean("prerelease")) return null
        val tag = release.getString("tag_name")
        val version = ReleaseVersion.parse(tag.removePrefix("v"))
            ?.takeIf { tag == "v$it" } ?: throw InvalidUpdate("Unrecognized release tag")
        if (!version.isNewerThan(installed)) return null
        val assets = release.getJSONArray("assets")
        val asset = (0 until assets.length()).asSequence().mapNotNull(assets::optJSONObject)
            .firstOrNull { it.optString("name") == "Kite-$tag.apk" && it.optString("state") == "uploaded" }
            ?: throw InvalidUpdate("Release has no Kite APK")
        return validateAsset(version, asset)
    }

    private fun validateAsset(version: ReleaseVersion, asset: JSONObject): GitHubRelease {
        val sha256 = asset.optString("digest", "").takeUnless { it.isBlank() || it == "null" }?.let { value ->
            DIGEST.matchEntire(value)?.groupValues?.get(1)?.lowercase()
                ?: throw InvalidUpdate("Unrecognized APK checksum")
        }
        val candidate = GitHubRelease(version, asset.optLong("size"), sha256)
        if (candidate.apkSize <= 0 || candidate.downloadUrl != asset.optString("browser_download_url")) {
            throw InvalidUpdate("Unrecognized APK download")
        }
        return candidate
    }

    suspend fun download(release: GitHubRelease, onProgress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val directory = File(context.cacheDir, "updates")
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Update cache unavailable")
        removeStaleApks(directory)
        if (directory.usableSpace < release.apkSize) throw IOException("Insufficient space for the update")
        val file = File.createTempFile("kite-update-", ".apk", directory)
        var ready = false
        try {
            val sha256 = copyApk(file, release, onProgress)
            if (file.length() != release.apkSize || release.sha256?.let { it != sha256 } == true) {
                throw InvalidUpdate("APK did not match the release asset")
            }
            verifyPackage(file, release)
            ensureActive()
            ready = true
            file
        } finally {
            if (!ready) file.delete()
        }
    }

    private suspend fun copyApk(file: File, release: GitHubRelease, onProgress: (Int) -> Unit): String {
        val connection = openDownload(URL(release.downloadUrl))
        return try {
            connection.inputStream.use { input ->
                file.outputStream().buffered().use { output ->
                    transferApk(input, output, release.apkSize, onProgress)
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun transferApk(
        input: InputStream,
        output: OutputStream,
        expectedSize: Long,
        onProgress: (Int) -> Unit,
    ): String {
        val jobContext = currentCoroutineContext()
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var received = 0L
        var lastPercent = 0
        while (true) {
            jobContext.ensureActive()
            val count = input.read(buffer)
            if (count == -1) break
            received += count
            if (received > expectedSize) throw InvalidUpdate("APK larger than the release asset")
            output.write(buffer, 0, count)
            digest.update(buffer, 0, count)
            val percent = (received * 100 / expectedSize).toInt()
            if (percent != lastPercent) onProgress(percent)
            lastPercent = percent
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun openDownload(initialUrl: URL): HttpsURLConnection {
        var url = initialUrl
        repeat(MAX_REDIRECTS) {
            val connection = url.openHttps(DOWNLOAD_HOSTS)
            var keepOpen = false
            try {
                val code = connection.responseCode
                if (code == HttpsURLConnection.HTTP_OK) {
                    keepOpen = true
                    return connection
                }
                url = connection.downloadRedirect(url, code)
            } finally {
                if (!keepOpen) connection.disconnect()
            }
        }
        throw IOException("Too many APK download redirects")
    }

    private fun HttpsURLConnection.downloadRedirect(from: URL, code: Int): URL {
        if (code !in 300..399) throw IOException("APK download returned $code")
        val redirect = getHeaderField("Location") ?: throw IOException("Missing redirect URL")
        return URL(from, redirect)
    }

    private fun URL.openHttps(allowedHosts: Set<String>): HttpsURLConnection {
        if (host !in allowedHosts) throw InvalidUpdate("Unexpected download host")
        if (protocol != "https" || userInfo != null || port !in setOf(-1, 443)) {
            throw InvalidUpdate("Unexpected update URL")
        }
        return (openConnection() as HttpsURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("User-Agent", "Kite-Android")
        }
    }

    @Suppress("DEPRECATION") // The API 29 floor predates PackageInfoFlags.
    private fun installedPackage(): PackageInfo =
        context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)

    @Suppress("DEPRECATION") // The API 29 floor predates PackageInfoFlags.
    private fun verifyPackage(file: File, release: GitHubRelease) {
        val installed = installedPackage()
        val apk = context.packageManager.getPackageArchiveInfo(
            file.absolutePath,
            PackageManager.GET_SIGNING_CERTIFICATES,
        ) ?: throw InvalidUpdate("APK could not be read")
        val installedSigners = installed.signingInfo?.apkContentsSigners?.toSet().orEmpty()
        val apkSigners = apk.signingInfo?.apkContentsSigners?.toSet().orEmpty()
        val matchesVersion = apk.packageName == installed.packageName &&
            apk.versionName == release.version.toString() &&
            apk.longVersionCode >= installed.longVersionCode
        val matchesSignature = installedSigners.isNotEmpty() && apkSigners == installedSigners
        if (!matchesVersion || !matchesSignature) {
            throw InvalidUpdate("APK does not match the installed Kite build")
        }
    }

    fun installIntent(file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun installPermissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", context.packageName, null))

    private fun removeStaleApks(directory: File) {
        val cutoff = System.currentTimeMillis() - APK_MAX_AGE_MS
        directory.listFiles()?.filter { file ->
            file.name.startsWith("kite-update-") && file.extension == "apk" && file.lastModified() < cutoff
        }?.forEach { it.delete() }
    }

    private companion object {
        const val LATEST_RELEASE = "https://api.github.com/repos/$GITHUB_REPOSITORY/releases/latest"
        const val TIMEOUT_MS = 15_000
        const val MAX_REDIRECTS = 5
        const val APK_MAX_AGE_MS = 24 * 60 * 60 * 1_000L
        val DOWNLOAD_HOSTS = setOf(
            "github.com",
            "release-assets.githubusercontent.com",
            "objects.githubusercontent.com",
        )
        val DIGEST = Regex("sha256:([0-9a-fA-F]{64})")
    }
}
