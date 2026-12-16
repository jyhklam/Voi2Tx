package com.jyhklam.voi2tx.maintenance

import com.jyhklam.voi2tx.models.ChecksumMismatchException
import com.jyhklam.voi2tx.models.DownloadCancelledException
import com.jyhklam.voi2tx.models.DownloadException
import com.jyhklam.voi2tx.models.HttpSource
import com.jyhklam.voi2tx.models.ModelDownloader
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream

data class ReleaseAsset(val name: String, val url: String, val size: Long)

data class ReleaseInfo(
    val tag: String,
    val version: String,
    val name: String,
    val notes: String,
    val publishedAt: String,
    val pageUrl: String,
    val prerelease: Boolean,
    val apk: ReleaseAsset?,
    val checksums: ReleaseAsset?,
)

/**
 * Checks the project's GitHub releases when the person asks (Build and Release §3). Nothing is
 * checked in the background, and nothing is installed without the person approving it in Android's
 * own installer.
 */
class UpdateChecker(
    private val http: HttpSource,
    private val currentVersion: String,
    /** Development builds update from the "-dev" APK, signed builds from the plain one. */
    private val development: Boolean,
    private val repo: String = REPO,
) {
    /** The newest published release, or null if there is none. */
    fun latest(): ReleaseInfo? {
        val body = http.open("https://api.github.com/repos/$repo/releases?per_page=10", 0)
        val text = body.stream.use { readLimited(it, MAX_METADATA).decodeToString() }
        val releases = JSONArray(text)
        for (i in 0 until releases.length()) {
            val r = releases.getJSONObject(i)
            if (r.optBoolean("draft")) continue
            val tag = r.optString("tag_name")
            val version = tag.removePrefix("v")
            if (parse(version) == null) continue
            val assets = r.optJSONArray("assets") ?: JSONArray()
            val list = (0 until assets.length()).map { assets.getJSONObject(it) }.map {
                ReleaseAsset(it.optString("name"), it.optString("browser_download_url"), it.optLong("size"))
            }
            val apk = list.firstOrNull { it.name.endsWith(".apk") && it.name.endsWith("-dev.apk") == development }
            return ReleaseInfo(
                tag = tag,
                version = version,
                name = r.optString("name").ifBlank { tag },
                notes = r.optString("body").take(MAX_NOTES),
                publishedAt = r.optString("published_at"),
                pageUrl = r.optString("html_url"),
                prerelease = r.optBoolean("prerelease"),
                apk = apk,
                checksums = list.firstOrNull { it.name == CHECKSUMS },
            )
        }
        return null
    }

    fun isNewer(release: ReleaseInfo): Boolean = compareVersions(release.version, currentVersion) > 0

    /**
     * Downloads the release APK into [dir] and returns it only if its size matches the release and its
     * SHA-256 matches the release's checksum file. Signature and package checks follow in [ApkCheck].
     */
    fun download(release: ReleaseInfo, dir: File, onProgress: (Long) -> Unit, isCancelled: () -> Boolean): File {
        val apk = release.apk ?: throw DownloadException("This release has no APK for this build", retryable = false)
        val sums = release.checksums ?: throw DownloadException("This release has no checksum file", retryable = false)
        require(apk.url.startsWith("https://github.com/$repo/releases/download/")) { "Unexpected download location" }
        require(sums.url.startsWith("https://github.com/$repo/releases/download/")) { "Unexpected download location" }
        if (apk.size <= 0 || apk.size > MAX_APK) throw DownloadException("Unexpected APK size", retryable = false)
        val expected = http.open(sums.url, 0).stream.use { readLimited(it, MAX_METADATA).decodeToString() }
            .lines().map { it.trim().split(Regex("\\s+")) }
            .firstOrNull { it.size == 2 && it[1].removePrefix("*") == apk.name }?.get(0)
            ?.takeIf { it.matches(Regex("[0-9a-fA-F]{64}")) }
            ?: throw DownloadException("The checksum file does not list this APK", retryable = false)
        dir.mkdirs()
        dir.listFiles().orEmpty().forEach { it.delete() }
        val target = File(dir, "update.apk")
        try {
            http.open(apk.url, 0).stream.use { input ->
                FileOutputStream(target).use { out ->
                    val buf = ByteArray(64 * 1024)
                    var written = 0L
                    while (true) {
                        if (isCancelled()) throw DownloadCancelledException()
                        val n = input.read(buf)
                        if (n < 0) break
                        written += n
                        if (written > apk.size) throw DownloadException("The server sent more data than expected", retryable = false)
                        out.write(buf, 0, n)
                        onProgress(written)
                    }
                    out.fd.sync()
                }
            }
            if (target.length() != apk.size) throw DownloadException("The download stopped early")
            if (!ModelDownloader.sha256(target).equals(expected, ignoreCase = true)) throw ChecksumMismatchException()
            return target
        } catch (e: Throwable) {
            target.delete()
            throw e
        }
    }

    companion object {
        const val REPO = "jyhklam/Voi2Tx"
        const val CHECKSUMS = "SHA256SUMS.txt"
        private const val MAX_METADATA = 2 * 1024 * 1024
        private const val MAX_NOTES = 20_000
        private const val MAX_APK = 512L * 1024 * 1024

        fun parse(version: String): List<Int>? {
            val core = version.substringBefore('-').substringBefore('+')
            val parts = core.split('.')
            if (parts.size !in 1..4) return null
            return parts.map { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: return null }
        }

        /** Compares dotted versions numerically; a pre-release suffix ("-beta") sorts before the plain version. */
        fun compareVersions(a: String, b: String): Int {
            val pa = parse(a) ?: return -1
            val pb = parse(b) ?: return 1
            for (i in 0 until maxOf(pa.size, pb.size)) {
                val c = pa.getOrElse(i) { 0 }.compareTo(pb.getOrElse(i) { 0 })
                if (c != 0) return c
            }
            val sa = a.contains('-')
            val sb = b.contains('-')
            return if (sa == sb) 0 else if (sa) -1 else 1
        }

        private fun readLimited(input: java.io.InputStream, limit: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (out.size() + n > limit) throw DownloadException("Unexpectedly large answer", retryable = false)
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }
}
