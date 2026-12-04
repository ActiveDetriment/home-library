package net.homelab.library.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.github.junrar.Archive
import com.github.junrar.rarfile.FileHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile

/** Anything shown one picture per page: PDFs and comic archives. */
interface PageSource {
    val pageCount: Int
    suspend fun render(index: Int, width: Int): Bitmap
    fun close()
}

/** Natural order: "page2" before "page10". */
object NaturalOrder : Comparator<String> {
    private val chunk = Regex("\\d+|\\D+")
    override fun compare(a: String, b: String): Int {
        val x = chunk.findAll(a.lowercase()).map { it.value }.toList()
        val y = chunk.findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(x.size, y.size)) {
            val p = x[i]; val q = y[i]
            val c = if (p[0].isDigit() && q[0].isDigit()) {
                p.trimStart('0').length.compareTo(q.trimStart('0').length).takeIf { it != 0 } ?: p.trimStart('0').compareTo(q.trimStart('0'))
            } else p.compareTo(q)
            if (c != 0) return c
        }
        return x.size.compareTo(y.size)
    }
}

private val imageExt = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp")
private fun isPage(name: String) =
    name.substringAfterLast('.', "").lowercase() in imageExt && !name.contains("__MACOSX") && !name.substringAfterLast('/').startsWith(".")

/** A CBZ/ZIP or CBR/RAR comic: each image in the archive is a page, in name order. */
class ComicDoc(file: File, rar: Boolean) : PageSource {
    private val lock = Mutex()
    private val cache = LruCache<String, Bitmap>(6)
    private val zip: ZipFile? = if (rar) null else ZipFile(file)
    private val archive: Archive? = if (rar) openRar(file) else null
    private val zipEntries = zip?.entries()?.toList()?.filter { !it.isDirectory && isPage(it.name) }?.sortedWith(compareBy(NaturalOrder) { it.name }) ?: emptyList()
    private val rarEntries: List<FileHeader> = archive?.fileHeaders?.filter { !it.isDirectory && isPage(it.fileName.replace('\\', '/')) }
        ?.sortedWith(compareBy(NaturalOrder) { it.fileName }) ?: emptyList()

    override val pageCount: Int = if (rar) rarEntries.size else zipEntries.size

    init {
        if (pageCount == 0) throw IllegalStateException("No pictures found in this comic file.")
    }

    private fun openRar(file: File): Archive = try {
        Archive(file)
    } catch (e: Exception) {
        val newer = e.javaClass.simpleName.contains("V5", ignoreCase = true) || (e.message ?: "").contains("v5", true)
        throw IllegalStateException(
            if (newer) "This CBR uses the newer RAR5 format, which the app can't open. Converting it to CBZ fixes that."
            else "Couldn't open this CBR file (${e.message ?: e.javaClass.simpleName}).",
        )
    }

    private fun bytes(index: Int): ByteArray {
        val z = zip
        if (z != null) return z.getInputStream(zipEntries[index]).use { it.readBytes() }
        val out = ByteArrayOutputStream()
        archive!!.extractFile(rarEntries[index], out)
        return out.toByteArray()
    }

    override suspend fun render(index: Int, width: Int): Bitmap {
        val key = "$index@$width"
        cache.get(key)?.let { return it }
        return lock.withLock {
            withContext(Dispatchers.IO) {
                val data = bytes(index)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= width) sample *= 2
                BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?: throw IllegalStateException("Page ${index + 1} couldn't be shown.")
            }
        }.also { cache.put(key, it) }
    }

    override fun close() {
        runCatching { zip?.close() }
        runCatching { archive?.close() }
    }
}
