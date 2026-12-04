package net.homelab.library.reader

import android.webkit.WebResourceResponse
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream
import java.io.File

/**
 * Serves an unzipped EPUB to the WebView from https://appassets.androidplatform.net/book/...
 *
 * In XHTML mode chapters are served as application/xhtml+xml (correct for EPUB). If a
 * chapter isn't valid XML, the reader reloads it via the "html" handler, which serves it as
 * forgiving text/html after fixing self-closing tags that would break HTML parsing.
 */
class BookPathHandler(root: File, private val htmlMode: Boolean) : WebViewAssetLoader.PathHandler {

    private val root = root.canonicalFile

    override fun handle(path: String): WebResourceResponse {
        val f = File(root, path).canonicalFile
        if (!f.path.startsWith(root.path + File.separator) || !f.isFile) {
            return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }
        val ext = f.extension.lowercase()
        val isMarkup = ext in setOf("xhtml", "xht", "html", "htm", "xml")
        if (isMarkup && htmlMode) {
            val fixed = fixForHtml(f.readText(Charsets.UTF_8))
            return WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(fixed.toByteArray(Charsets.UTF_8)))
        }
        val mime = when (ext) {
            "xhtml", "xht", "xml" -> "application/xhtml+xml"
            "html", "htm" -> "text/html"
            "css" -> "text/css"
            "js" -> "text/javascript"
            "svg" -> "image/svg+xml"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "ttf" -> "font/ttf"
            "otf" -> "font/otf"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            else -> "application/octet-stream"
        }
        val charset = if (mime.startsWith("text/") || mime.endsWith("xml")) "utf-8" else null
        return WebResourceResponse(mime, charset, f.inputStream())
    }

    companion object {
        private val selfClosing = Regex(
            "<(title|script|style|div|span|a|p|i|b|em|strong|section|td|th|iframe|textarea|h[1-6])(\\s[^<>]*?)?\\s*/>",
            RegexOption.IGNORE_CASE,
        )

        fun fixForHtml(s: String): String =
            s.replace(Regex("^\\s*<\\?xml[^>]*\\?>"), "")
                .replace(selfClosing) { m -> "<${m.groupValues[1]}${m.groupValues[2]}></${m.groupValues[1]}>" }
    }
}
