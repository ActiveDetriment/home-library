package net.homelab.library.reader

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Turns plain-text, FictionBook (FB2) and HTML books into a small EPUB, so the normal
 * reader can show them. Pure JVM code (unit tested off-device).
 */
object EpubWriter {
    data class Chapter(val title: String, val body: String) // body = XHTML fragment
    data class Image(val name: String, val mime: String, val bytes: ByteArray)

    fun write(out: File, title: String, author: String, chapters: List<Chapter>, images: List<Image> = emptyList(), cover: String? = null) {
        val chaps = chapters.ifEmpty { listOf(Chapter(title, "<p></p>")) }
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            // "mimetype" must be first and stored uncompressed.
            val mt = "application/epub+zip".toByteArray()
            val e = ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mt.size.toLong()
                compressedSize = mt.size.toLong()
                crc = CRC32().apply { update(mt) }.value
            }
            z.putNextEntry(e); z.write(mt); z.closeEntry()

            fun put(name: String, text: String) {
                z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray(Charsets.UTF_8)); z.closeEntry()
            }
            put(
                "META-INF/container.xml",
                """<?xml version="1.0" encoding="UTF-8"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            )
            val manifest = StringBuilder()
            val spine = StringBuilder()
            val nav = StringBuilder()
            chaps.forEachIndexed { i, c ->
                val id = "c%04d".format(i + 1)
                put("OEBPS/$id.xhtml", xhtml(c.title, c.body))
                manifest.append("""<item id="$id" href="$id.xhtml" media-type="application/xhtml+xml"/>""")
                spine.append("""<itemref idref="$id"/>""")
                nav.append("""<navPoint id="n$id" playOrder="${i + 1}"><navLabel><text>${esc(c.title)}</text></navLabel><content src="$id.xhtml"/></navPoint>""")
            }
            images.forEachIndexed { i, img ->
                z.putNextEntry(ZipEntry("OEBPS/images/${img.name}")); z.write(img.bytes); z.closeEntry()
                val props = if (img.name == cover) """ properties="cover-image"""" else ""
                manifest.append("""<item id="img$i" href="images/${esc(img.name)}" media-type="${img.mime}"$props/>""")
            }
            val coverMeta = images.indexOfFirst { it.name == cover }.takeIf { it >= 0 }?.let { """<meta name="cover" content="img$it"/>""" } ?: ""
            put(
                "OEBPS/content.opf",
                """<?xml version="1.0" encoding="UTF-8"?><package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>${esc(title)}</dc:title><dc:creator>${esc(author)}</dc:creator><dc:language>en</dc:language><dc:identifier id="id">home-library-${title.hashCode()}</dc:identifier>$coverMeta</metadata><manifest><item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>$manifest</manifest><spine toc="ncx">$spine</spine></package>""",
            )
            put(
                "OEBPS/toc.ncx",
                """<?xml version="1.0" encoding="UTF-8"?><ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><head/><docTitle><text>${esc(title)}</text></docTitle><navMap>$nav</navMap></ncx>""",
            )
        }
    }

    private fun xhtml(title: String, body: String) =
        """<?xml version="1.0" encoding="UTF-8"?><!DOCTYPE html><html xmlns="http://www.w3.org/1999/xhtml"><head><title>${esc(title)}</title></head><body>$body</body></html>"""

    fun esc(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}

object TextBook {
    /** Decodes text as UTF-8 if it is valid UTF-8, otherwise as Windows-1252 (old .txt files). */
    fun decode(bytes: ByteArray): String {
        val b = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) bytes.copyOfRange(3, bytes.size) else bytes
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(b)).toString()
        } catch (e: CharacterCodingException) {
            String(b, Charset.forName("windows-1252"))
        }
    }

    private val heading = Regex(
        "^\\s*((chapter|book|part|section|letter)\\s+([0-9]+|[ivxlcdm]+|[a-z-]+)\\b.*|prologue|epilogue|introduction|preface)\\s*$",
        RegexOption.IGNORE_CASE,
    )

    /** Splits a plain-text book into chapters (by "Chapter …" headings, else every ~40 paragraphs). */
    fun chapters(text: String, fallbackTitle: String): List<EpubWriter.Chapter> {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val blankSeparated = lines.count { it.isBlank() } > lines.size / 20
        // Build paragraphs: blank-line separated, or one per line for files without blank lines.
        val paras = mutableListOf<String>()
        val cur = StringBuilder()
        for (l in lines) {
            if (blankSeparated) {
                if (l.isBlank()) { if (cur.isNotBlank()) paras += cur.toString().trim(); cur.clear() }
                else { if (cur.isNotEmpty()) cur.append(' '); cur.append(l.trim()) }
            } else if (l.isNotBlank()) {
                paras += l.trim()
            }
        }
        if (cur.isNotBlank()) paras += cur.toString().trim()

        val out = mutableListOf<EpubWriter.Chapter>()
        var title = fallbackTitle
        val body = StringBuilder()
        var count = 0
        fun flush() {
            if (body.isNotEmpty()) out += EpubWriter.Chapter(title, body.toString())
            body.clear(); count = 0
        }
        val hasHeadings = paras.count { it.length < 80 && heading.matches(it) } >= 2
        for (p in paras) {
            if (hasHeadings && p.length < 80 && heading.matches(p)) {
                flush()
                title = p
                body.append("<h2>").append(EpubWriter.esc(p)).append("</h2>")
                continue
            }
            if (!hasHeadings && count >= 40) {
                flush()
                title = "Part ${out.size + 1}"
            }
            body.append("<p>").append(EpubWriter.esc(p)).append("</p>")
            count++
        }
        flush()
        if (!hasHeadings && out.size == 1) return listOf(out[0].copy(title = fallbackTitle))
        return out
    }

    fun convert(bytes: ByteArray, title: String, out: File) {
        EpubWriter.write(out, title, "", chapters(decode(bytes), title))
    }
}

object Fb2Book {
    data class Result(val title: String, val author: String)

    /** Converts a FictionBook 2 file (or .fb2.zip) to EPUB. Returns the title and author. */
    fun convert(bytes: ByteArray, fallbackTitle: String, out: File): Result {
        val xml = if (bytes.size > 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) unzipFirstFb2(bytes) else bytes
        val doc = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }.newDocumentBuilder().parse(ByteArrayInputStream(xml))
        val root = doc.documentElement
        val info = Epub.descendants(root, "title-info").firstOrNull()
        val title = info?.let { Epub.descendants(it, "book-title").firstOrNull()?.textContent?.trim() }?.ifBlank { null } ?: fallbackTitle
        val author = info?.let { ti ->
            Epub.descendants(ti, "author").firstOrNull()?.let { a ->
                listOf("first-name", "middle-name", "last-name")
                    .mapNotNull { n -> Epub.descendants(a, n).firstOrNull()?.textContent?.trim() }
                    .filter { it.isNotBlank() }.joinToString(" ")
            }
        }.orEmpty()
        val coverId = info?.let { Epub.descendants(it, "coverpage").firstOrNull() }
            ?.let { Epub.descendants(it, "image").firstOrNull() }?.let { href(it) }

        val images = Epub.descendants(root, "binary").mapNotNull { b ->
            val id = b.getAttribute("id").ifBlank { return@mapNotNull null }
            val mime = b.getAttribute("content-type").ifBlank { "image/jpeg" }
            val data = runCatching { Base64.getMimeDecoder().decode(b.textContent.trim()) }.getOrNull() ?: return@mapNotNull null
            EpubWriter.Image(id, mime, data)
        }

        val chapters = mutableListOf<EpubWriter.Chapter>()
        for (body in children(root, "body")) {
            val notes = body.getAttribute("name").equals("notes", true)
            val sections = children(body, "section")
            if (sections.isEmpty()) {
                chapters += EpubWriter.Chapter(if (notes) "Notes" else title, render(body))
            } else {
                for (s in sections) {
                    val t = children(s, "title").firstOrNull()?.textContent?.replace(Regex("\\s+"), " ")?.trim()
                    chapters += EpubWriter.Chapter(t?.ifBlank { null } ?: if (notes) "Notes" else "Chapter ${chapters.size + 1}", render(s))
                }
            }
        }
        val cover = coverId?.takeIf { id -> images.any { it.name == id } }
        val withCover = if (cover != null) listOf(EpubWriter.Chapter("Cover", """<p style="text-align:center"><img src="images/$cover" alt=""/></p>""")) + chapters else chapters
        EpubWriter.write(out, title, author, withCover, images, cover)
        return Result(title, author)
    }

    private fun unzipFirstFb2(bytes: ByteArray): ByteArray {
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.name.endsWith(".fb2", true)) return z.readBytes()
            }
        }
        throw IllegalArgumentException("no .fb2 inside the zip")
    }

    private fun href(e: Element): String {
        for (i in 0 until e.attributes.length) {
            val a = e.attributes.item(i)
            if (a.nodeName.endsWith("href")) return a.nodeValue.removePrefix("#")
        }
        return ""
    }

    private fun children(p: Element, name: String): List<Element> {
        val out = mutableListOf<Element>()
        var c = p.firstChild
        while (c != null) {
            if (c.nodeType == Node.ELEMENT_NODE && (c.localName ?: c.nodeName.substringAfter(':')) == name) out += c as Element
            c = c.nextSibling
        }
        return out
    }

    /** FB2 elements -> XHTML. */
    private fun render(n: Node, depth: Int = 0): String {
        val sb = StringBuilder()
        var c = n.firstChild
        while (c != null) {
            when (c.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> sb.append(EpubWriter.esc(c.nodeValue))
                Node.ELEMENT_NODE -> {
                    val e = c as Element
                    val inner = { render(e, depth + 1) }
                    when (e.localName ?: e.nodeName.substringAfter(':')) {
                        "p" -> sb.append("<p>").append(inner()).append("</p>")
                        "title" -> sb.append(if (depth == 0) "<h2>" else "<h3>").append(render(e, depth + 1).replace("<p>", "").replace("</p>", "<br/>").removeSuffix("<br/>")).append(if (depth == 0) "</h2>" else "</h3>")
                        "subtitle" -> sb.append("<h4>").append(inner()).append("</h4>")
                        "emphasis" -> sb.append("<em>").append(inner()).append("</em>")
                        "strong" -> sb.append("<strong>").append(inner()).append("</strong>")
                        "strikethrough" -> sb.append("<s>").append(inner()).append("</s>")
                        "sup" -> sb.append("<sup>").append(inner()).append("</sup>")
                        "sub" -> sb.append("<sub>").append(inner()).append("</sub>")
                        "code" -> sb.append("<code>").append(inner()).append("</code>")
                        "empty-line" -> sb.append("<br/>")
                        "epigraph", "cite", "annotation" -> sb.append("<blockquote>").append(inner()).append("</blockquote>")
                        "poem", "stanza" -> sb.append("<div>").append(inner()).append("</div>")
                        "v" -> sb.append("<p style=\"margin:0\">").append(inner()).append("</p>")
                        "text-author" -> sb.append("<p style=\"text-align:right\"><em>").append(inner()).append("</em></p>")
                        "image" -> href(e).takeIf { it.isNotBlank() }?.let { sb.append("<img src=\"images/").append(EpubWriter.esc(it)).append("\" alt=\"\"/>") }
                        "section" -> sb.append(render(e, depth + 1))
                        "binary" -> {}
                        else -> sb.append(inner())
                    }
                }
            }
            c = c.nextSibling
        }
        return sb.toString()
    }
}

object HtmlBook {
    /** Wraps a single HTML file as a one-chapter EPUB (the reader handles imperfect HTML). */
    fun convert(bytes: ByteArray, fallbackTitle: String, out: File) {
        val html = TextBook.decode(bytes)
        val title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.get(1)?.replace(Regex("\\s+"), " ")?.trim()?.ifBlank { null } ?: fallbackTitle
        val body = Regex("<body[^>]*>(.*)</body>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.get(1) ?: html
        // Strip scripts and make void tags XHTML-friendly; the reader falls back to HTML parsing if needed.
        val clean = body.replace(Regex("<script.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
            .replace(Regex("<(br|hr|img)([^>]*?)/?>", RegexOption.IGNORE_CASE)) { "<${it.groupValues[1]}${it.groupValues[2]}/>" }
        EpubWriter.write(out, title, "", listOf(EpubWriter.Chapter(title, clean)))
    }
}
