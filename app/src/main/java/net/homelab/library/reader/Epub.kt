package net.homelab.library.reader

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

data class TocItem(val title: String, val spineIndex: Int, val depth: Int)

/**
 * A minimal EPUB 2/3 reader: unzips the book, reads the OPF for the reading order
 * (spine) and the table of contents (EPUB3 nav or EPUB2 NCX). Pure JVM code so it can
 * be unit tested off-device.
 *
 * [spine] holds paths relative to the extraction folder, e.g. "OEBPS/Text/ch01.xhtml".
 */
class Epub(
    val title: String,
    val author: String,
    val spine: List<String>,
    val toc: List<TocItem>,
    /** Path of the cover image inside the extraction folder, if the book names one. */
    val cover: String? = null,
) {

    companion object {

        /** Unzips [epubFile] into [dir] once (a ".done" marker records success) and parses it. */
        fun open(epubFile: File, dir: File): Epub {
            val marker = File(dir, ".done")
            if (!marker.exists()) {
                dir.deleteRecursively()
                dir.mkdirs()
                epubFile.inputStream().use { unzip(it, dir) }
                marker.writeText("ok")
            }
            return parse(dir)
        }

        fun unzip(input: InputStream, dir: File) {
            val root = dir.canonicalFile
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val out = File(root, entry.name).canonicalFile
                    // Refuse entries that try to escape the folder ("zip slip").
                    if (!out.path.startsWith(root.path + File.separator)) continue
                    if (entry.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { zip.copyTo(it) }
                    }
                }
            }
        }

        fun parse(dir: File): Epub {
            val container = File(dir, "META-INF/container.xml")
            val opfPath = if (container.exists()) {
                val doc = xml(container)
                descendants(doc.documentElement, "rootfile").firstOrNull()?.getAttribute("full-path")
            } else null
            val opfRel = opfPath?.takeIf { it.isNotBlank() && File(dir, it).exists() }
                ?: dir.walkTopDown().firstOrNull { it.extension.equals("opf", true) }?.relativeTo(dir)?.invariantSeparatorsPath
                ?: throw IllegalStateException("This book file is damaged (no OPF found).")
            val opfDir = opfRel.substringBeforeLast('/', "")
            val opf = xml(File(dir, opfRel)).documentElement

            val title = descendants(opf, "title").firstOrNull()?.textContent?.trim().orEmpty()
            val author = descendants(opf, "creator").firstOrNull()?.textContent?.trim().orEmpty()

            data class Item(val href: String, val type: String, val props: String)
            val manifest = HashMap<String, Item>()
            for (el in descendants(opf, "item")) {
                manifest[el.getAttribute("id")] = Item(
                    resolve(opfDir, el.getAttribute("href")),
                    el.getAttribute("media-type"),
                    el.getAttribute("properties"),
                )
            }

            val spineEl = descendants(opf, "spine").firstOrNull()
            val spine = if (spineEl == null) emptyList() else descendants(spineEl, "itemref")
                .mapNotNull { manifest[it.getAttribute("idref")]?.href }
                .filter { File(dir, it).exists() }
            if (spine.isEmpty()) throw IllegalStateException("This book file has no readable pages.")

            val spineIndex = HashMap<String, Int>()
            spine.forEachIndexed { i, p -> spineIndex.putIfAbsent(p, i) }

            val navItem = manifest.values.firstOrNull { it.props.split(' ').contains("nav") }
            val ncxItem = spineEl?.getAttribute("toc")?.takeIf { it.isNotBlank() }?.let { manifest[it] }
                ?: manifest.values.firstOrNull { it.type == "application/x-dtbncx+xml" }

            var toc = emptyList<TocItem>()
            if (navItem != null) toc = runCatching { navToc(dir, navItem.href, spineIndex) }.getOrDefault(emptyList())
            if (toc.isEmpty() && ncxItem != null) toc = runCatching { ncxToc(dir, ncxItem.href, spineIndex) }.getOrDefault(emptyList())
            if (toc.isEmpty()) toc = spine.indices.map { TocItem("Part ${it + 1}", it, 0) }

            val coverId = descendants(opf, "meta").firstOrNull { it.getAttribute("name") == "cover" }?.getAttribute("content")
            val cover = manifest.values.firstOrNull { it.props.split(' ').contains("cover-image") }?.href
                ?: coverId?.let { manifest[it] }?.takeIf { it.type.startsWith("image") }?.href

            return Epub(title, author, spine, toc, cover)
        }

        private fun navToc(dir: File, navHref: String, spineIndex: Map<String, Int>): List<TocItem> {
            val navDir = navHref.substringBeforeLast('/', "")
            val doc = xml(File(dir, navHref)).documentElement
            val navs = descendants(doc, "nav")
            val tocNav = navs.firstOrNull { el ->
                (0 until el.attributes.length).any { i ->
                    val a = el.attributes.item(i)
                    a.nodeName.endsWith("type") && a.nodeValue.split(' ').contains("toc")
                }
            } ?: navs.firstOrNull() ?: return emptyList()
            val out = mutableListOf<TocItem>()
            fun walk(list: Element, depth: Int) {
                for (li in children(list, "li")) {
                    val a = children(li, "a").firstOrNull() ?: children(li, "span").firstOrNull()
                    if (a != null) {
                        val href = a.getAttribute("href")
                        val idx = if (href.isBlank()) null else spineIndex[resolve(navDir, href.substringBefore('#'))]
                        val text = a.textContent.replace(Regex("\\s+"), " ").trim()
                        if (idx != null && text.isNotEmpty()) out += TocItem(text, idx, depth)
                    }
                    children(li, "ol").forEach { walk(it, depth + 1) }
                }
            }
            children(tocNav, "ol").forEach { walk(it, 0) }
            return out
        }

        private fun ncxToc(dir: File, ncxHref: String, spineIndex: Map<String, Int>): List<TocItem> {
            val ncxDir = ncxHref.substringBeforeLast('/', "")
            val doc = xml(File(dir, ncxHref)).documentElement
            val navMap = descendants(doc, "navMap").firstOrNull() ?: return emptyList()
            val out = mutableListOf<TocItem>()
            fun walk(parent: Element, depth: Int) {
                for (np in children(parent, "navPoint")) {
                    val text = children(np, "navLabel").firstOrNull()?.textContent?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
                    val src = children(np, "content").firstOrNull()?.getAttribute("src").orEmpty()
                    val idx = if (src.isBlank()) null else spineIndex[resolve(ncxDir, src.substringBefore('#'))]
                    if (idx != null && text.isNotEmpty()) out += TocItem(text, idx, depth)
                    walk(np, depth + 1)
                }
            }
            walk(navMap, 0)
            return out
        }

        // ------------------------------------------------------------ helpers

        private fun xml(file: File) = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isValidating = false
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            runCatching { isExpandEntityReferences = false }
        }.newDocumentBuilder().parse(file)

        private fun localName(n: Node): String = n.localName ?: n.nodeName.substringAfter(':')

        /** All descendant elements with this local name, ignoring namespaces/prefixes. */
        fun descendants(root: Element, name: String): List<Element> {
            val out = mutableListOf<Element>()
            fun walk(n: Node) {
                var c = n.firstChild
                while (c != null) {
                    if (c.nodeType == Node.ELEMENT_NODE) {
                        if (localName(c) == name) out += c as Element
                        walk(c)
                    }
                    c = c.nextSibling
                }
            }
            walk(root)
            return out
        }

        private fun children(parent: Element, name: String): List<Element> {
            val out = mutableListOf<Element>()
            var c = parent.firstChild
            while (c != null) {
                if (c.nodeType == Node.ELEMENT_NODE && localName(c) == name) out += c as Element
                c = c.nextSibling
            }
            return out
        }

        /** Resolves an href relative to a folder inside the book, decoding %20 etc. */
        fun resolve(baseDir: String, href: String): String {
            val decoded = percentDecode(href.substringBefore('#').substringBefore('?'))
            val parts = ArrayList<String>()
            if (!decoded.startsWith("/")) baseDir.split('/').filter { it.isNotEmpty() }.forEach { parts += it }
            for (seg in decoded.split('/')) {
                when (seg) {
                    "", "." -> {}
                    ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                    else -> parts += seg
                }
            }
            return parts.joinToString("/")
        }

        private fun percentDecode(s: String): String {
            if (!s.contains('%')) return s
            val bytes = java.io.ByteArrayOutputStream()
            var i = 0
            while (i < s.length) {
                val ch = s[i]
                if (ch == '%' && i + 2 < s.length) {
                    val hex = s.substring(i + 1, i + 3).toIntOrNull(16)
                    if (hex != null) {
                        bytes.write(hex); i += 3; continue
                    }
                }
                bytes.write(ch.toString().toByteArray(Charsets.UTF_8))
                i++
            }
            return bytes.toString("UTF-8")
        }
    }
}
