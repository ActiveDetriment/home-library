package net.homelab.library

import net.homelab.library.reader.BookPathHandler
import net.homelab.library.reader.Epub
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EpubTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun zip(files: Map<String, String>): File {
        val f = tmp.newFile("book.epub")
        ZipOutputStream(f.outputStream()).use { z ->
            files.forEach { (name, text) ->
                z.putNextEntry(ZipEntry(name))
                z.write(text.toByteArray())
                z.closeEntry()
            }
        }
        return f
    }

    private val container = """<?xml version="1.0"?>
        <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
          <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
        </container>"""

    private fun chapter(t: String) = """<?xml version="1.0" encoding="utf-8"?>
        <html xmlns="http://www.w3.org/1999/xhtml"><head><title>$t</title></head><body><p>$t</p></body></html>"""

    @Test
    fun epub3WithNav() {
        val opf = """<?xml version="1.0"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:title>Test Book</dc:title><dc:creator>Jane Author</dc:creator>
              </metadata>
              <manifest>
                <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                <item id="c1" href="Text/ch%201.xhtml" media-type="application/xhtml+xml"/>
                <item id="c2" href="Text/ch2.xhtml" media-type="application/xhtml+xml"/>
              </manifest>
              <spine><itemref idref="c1"/><itemref idref="c2"/></spine>
            </package>"""
        val nav = """<?xml version="1.0"?>
            <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body>
              <nav epub:type="toc"><ol>
                <li><a href="Text/ch%201.xhtml">Chapter One</a>
                  <ol><li><a href="Text/ch%201.xhtml#s2">Section</a></li></ol></li>
                <li><a href="Text/ch2.xhtml">Chapter Two</a></li>
              </ol></nav></body></html>"""
        val file = zip(
            mapOf(
                "mimetype" to "application/epub+zip",
                "META-INF/container.xml" to container,
                "OEBPS/content.opf" to opf,
                "OEBPS/nav.xhtml" to nav,
                "OEBPS/Text/ch 1.xhtml" to chapter("One"),
                "OEBPS/Text/ch2.xhtml" to chapter("Two"),
            ),
        )
        val e = Epub.open(file, File(tmp.root, "x"))
        assertEquals("Test Book", e.title)
        assertEquals("Jane Author", e.author)
        assertEquals(listOf("OEBPS/Text/ch 1.xhtml", "OEBPS/Text/ch2.xhtml"), e.spine)
        assertEquals(listOf("Chapter One", "Section", "Chapter Two"), e.toc.map { it.title })
        assertEquals(listOf(0, 0, 1), e.toc.map { it.spineIndex })
        assertEquals(listOf(0, 1, 0), e.toc.map { it.depth })
        // Opening again reuses the extracted copy.
        assertEquals(e.spine, Epub.open(file, File(tmp.root, "x")).spine)
    }

    @Test
    fun epub2WithNcx() {
        val opf = """<?xml version="1.0"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Old Book</dc:title></metadata>
              <manifest>
                <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                <item id="a" href="a.html" media-type="application/xhtml+xml"/>
                <item id="b" href="b.html" media-type="application/xhtml+xml"/>
              </manifest>
              <spine toc="ncx"><itemref idref="a"/><itemref idref="b"/></spine>
            </package>"""
        val ncx = """<?xml version="1.0"?>
            <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><navMap>
              <navPoint id="p1"><navLabel><text>First</text></navLabel><content src="a.html"/></navPoint>
              <navPoint id="p2"><navLabel><text>Second</text></navLabel><content src="b.html#x"/></navPoint>
            </navMap></ncx>"""
        val file = zip(
            mapOf(
                "META-INF/container.xml" to container,
                "OEBPS/content.opf" to opf,
                "OEBPS/toc.ncx" to ncx,
                "OEBPS/a.html" to chapter("A"),
                "OEBPS/b.html" to chapter("B"),
            ),
        )
        val e = Epub.open(file, File(tmp.root, "y"))
        assertEquals("Old Book", e.title)
        assertEquals(listOf("First", "Second"), e.toc.map { it.title })
        assertEquals(listOf(0, 1), e.toc.map { it.spineIndex })
    }

    @Test
    fun noTocFallsBackToParts() {
        val opf = """<?xml version="1.0"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="2.0"><metadata/>
              <manifest><item id="a" href="a.xhtml" media-type="application/xhtml+xml"/></manifest>
              <spine><itemref idref="a"/></spine></package>"""
        val file = zip(mapOf("META-INF/container.xml" to container, "OEBPS/content.opf" to opf, "OEBPS/a.xhtml" to chapter("A")))
        val e = Epub.open(file, File(tmp.root, "z"))
        assertEquals(listOf("Part 1"), e.toc.map { it.title })
    }

    @Test
    fun zipSlipIsIgnored() {
        val file = zip(mapOf("../../evil.txt" to "x", "ok/fine.txt" to "y"))
        val dir = File(tmp.root, "slip")
        dir.mkdirs()
        file.inputStream().use { Epub.unzip(it, dir) }
        assertTrue(File(dir, "ok/fine.txt").exists())
        assertFalse(File(tmp.root.parentFile, "evil.txt").exists())
    }

    @Test
    fun resolvePaths() {
        assertEquals("OEBPS/Text/a.xhtml", Epub.resolve("OEBPS/Text", "a.xhtml"))
        assertEquals("OEBPS/Images/p.png", Epub.resolve("OEBPS/Text", "../Images/p.png"))
        assertEquals("a b.xhtml", Epub.resolve("", "a%20b.xhtml#frag"))
    }

    @Test
    fun htmlFixUnclosesSelfClosingTags() {
        val fixed = BookPathHandler.fixForHtml("""<?xml version="1.0"?><html><head><title/><script src="x.js"/></head><body><div class="a"/><br/><p>t</p></body></html>""")
        assertEquals("""<html><head><title></title><script src="x.js"></script></head><body><div class="a"></div><br/><p>t</p></body></html>""", fixed)
    }
}
