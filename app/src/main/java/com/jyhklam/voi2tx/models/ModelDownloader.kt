package com.jyhklam.voi2tx.models

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** An HTTP response body: [code] 200 (whole file) or 206 (from the requested byte). */
class HttpBody(val code: Int, val contentLength: Long, val stream: InputStream)

/** Opens a download, asking for bytes from [fromByte] onward when it is above zero. */
fun interface HttpSource {
    fun open(url: String, fromByte: Long): HttpBody
}

/** HTTPS only, following redirects within HTTPS (Hugging Face redirects file downloads to its CDN). */
class UrlConnectionSource : HttpSource {
    override fun open(url: String, fromByte: Long): HttpBody {
        var target = URL(url)
        repeat(MAX_REDIRECTS) {
            require(target.protocol == "https") { "Only HTTPS downloads are allowed" }
            val c = target.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "Voi2Tx")
            if (fromByte > 0) c.setRequestProperty("Range", "bytes=$fromByte-")
            val code = c.responseCode
            if (code in 300..399) {
                val location = c.getHeaderField("Location") ?: throw DownloadException("Redirect without a location")
                c.disconnect()
                target = URL(target, location)
                return@repeat
            }
            if (code != 200 && code != 206) {
                c.disconnect()
                throw DownloadException("Server answered $code", retryable = code >= 500 || code == 429)
            }
            return HttpBody(code, c.contentLengthLong, c.inputStream)
        }
        throw DownloadException("Too many redirects")
    }

    private companion object { const val MAX_REDIRECTS = 5 }
}

class DownloadException(message: String, val retryable: Boolean = true) : Exception(message)
class ChecksumMismatchException : Exception("The downloaded file does not match the trusted checksum")
class DownloadCancelledException : Exception("Download cancelled")

/**
 * Downloads one file into [part], resuming from what is already there, and returns it only once
 * its size and SHA-256 match the trusted values. A mismatching file is deleted.
 */
class ModelDownloader(private val http: HttpSource) {
    fun download(
        file: ModelFile,
        part: File,
        onProgress: (Long) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        part.parentFile?.mkdirs()
        if (part.length() > file.bytes) part.delete()
        if (part.length() < file.bytes) {
            val from = part.length()
            val body = http.open(file.trustedDownloadUri, from)
            // A 200 answer to a range request means the server sent the whole file: start again.
            val append = from > 0 && body.code == 206
            body.stream.use { input ->
                FileOutputStream(part, append).use { out ->
                    var written = if (append) from else 0L
                    val buffer = ByteArray(64 * 1024)
                    var lastReport = 0L
                    while (true) {
                        if (isCancelled()) throw DownloadCancelledException()
                        val n = input.read(buffer)
                        if (n < 0) break
                        written += n
                        if (written > file.bytes) throw DownloadException("The server sent more data than expected", retryable = false)
                        out.write(buffer, 0, n)
                        if (written - lastReport >= 512 * 1024) {
                            lastReport = written
                            onProgress(written)
                        }
                    }
                    out.fd.sync()
                    onProgress(written)
                }
            }
            if (part.length() < file.bytes) throw DownloadException("The download stopped early")
        }
        if (part.length() != file.bytes || !sha256(part).equals(file.sha256, ignoreCase = true)) {
            part.delete()
            throw ChecksumMismatchException()
        }
    }

    companion object {
        fun sha256(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { input ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    md.update(buffer, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
