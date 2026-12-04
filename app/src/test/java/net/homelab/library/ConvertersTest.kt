package net.homelab.library

import net.homelab.library.reader.Epub
import net.homelab.library.reader.Fb2Book
import net.homelab.library.reader.HtmlBook
import net.homelab.library.reader.NaturalOrder
import net.homelab.library.reader.TextBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ConvertersTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun textBookSplitsOnChapterHeadings() {
        val text = "My Book\n\nCHAPTER I\n\nIt was dark.\nVery dark.\n\nThe end of one.\n\nChapter II\n\nMorning came."
        val ch = TextBook.chapters(text, "My Book")
        assertEquals(listOf("My Book", "CHAPTER I", "Chapter II"), ch.map { it.title })
        assertTrue(ch[1].body.contains("<p>It was dark. Very dark.</p>"))
        val out = File(tmp.root, "t.epub")
        TextBook.convert(text.toByteArray(), "My Book", out)
        val e = Epub.open(out, File(tmp.root, "t"))
        assertEquals("My Book", e.title)
        assertEquals(3, e.spine.size)
        assertEquals(listOf("My Book", "CHAPTER I", "Chapter II"), e.toc.map { it.title })
    }

    @Test
    fun textWithoutHeadingsIsChunked() {
        val text = (1..100).joinToString("\n\n") { "Paragraph $it & more <stuff>." }
        val ch = TextBook.chapters(text, "Plain")
        assertEquals(3, ch.size)
        assertTrue(ch[0].body.contains("&amp; more &lt;stuff&gt;"))
    }

    @Test
    fun oldWindowsTextIsDecoded() {
        val bytes = byteArrayOf('c'.code.toByte(), 'a'.code.toByte(), 'f'.code.toByte(), 0xE9.toByte()) // "café" in cp1252
        assertEquals("café", TextBook.decode(bytes))
        assertEquals("café", TextBook.decode("café".toByteArray()))
    }

    @Test
    fun fb2BecomesEpubWithChaptersCoverAndAuthor() {
        val png = java.util.Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3))
        val fb2 = """<?xml version="1.0" encoding="utf-8"?>
            <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
              <description><title-info>
                <author><first-name>Leo</first-name><last-name>Tolstoy</last-name></author>
                <book-title>War and Peace</book-title>
                <coverpage><image l:href="#cover.png"/></coverpage>
              </title-info></description>
              <body>
                <section><title><p>Book One</p></title><p>Well, <emphasis>Prince</emphasis>, so Genoa…</p></section>
                <section><title><p>Book Two</p></title><p>Second.</p><empty-line/><p>More.</p></section>
              </body>
              <binary id="cover.png" content-type="image/png">$png</binary>
            </FictionBook>"""
        val out = File(tmp.root, "f.epub")
        val r = Fb2Book.convert(fb2.toByteArray(), "x", out)
        assertEquals("War and Peace", r.title)
        assertEquals("Leo Tolstoy", r.author)
        val e = Epub.open(out, File(tmp.root, "f"))
        assertEquals("War and Peace", e.title)
        assertEquals("Leo Tolstoy", e.author)
        assertEquals(listOf("Cover", "Book One", "Book Two"), e.toc.map { it.title })
        assertEquals("OEBPS/images/cover.png", e.cover)
        val ch1 = File(File(tmp.root, "f"), e.spine[1]).readText()
        assertTrue(ch1.contains("<em>Prince</em>"))
    }

    @Test
    fun htmlBecomesOneChapter() {
        val out = File(tmp.root, "h.epub")
        HtmlBook.convert("<html><head><title>Old Page</title><script>x()</script></head><body><p>Hi<br>there</p><script>bad()</script></body></html>".toByteArray(), "h", out)
        val e = Epub.open(out, File(tmp.root, "h"))
        assertEquals("Old Page", e.title)
        val body = File(File(tmp.root, "h"), e.spine[0]).readText()
        assertTrue(body.contains("<br/>"))
        assertTrue(!body.contains("bad()"))
    }

    @Test
    fun comicPagesInNaturalOrder() {
        val names = listOf("p10.jpg", "p2.jpg", "p1.jpg", "cover.jpg", "p02b.jpg")
        assertEquals(listOf("cover.jpg", "p1.jpg", "p2.jpg", "p02b.jpg", "p10.jpg"), names.sortedWith(NaturalOrder))
    }
}
