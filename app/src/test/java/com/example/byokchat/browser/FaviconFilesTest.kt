package com.example.byokchat.browser

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FaviconFilesTest {

    private val baseTime = 1_700_000_000_000L

    private fun store(): Pair<File, FaviconFileStore> {
        val dir = Files.createTempDirectory("favicons").toFile()
        return File(dir, "favicons") to FaviconFileStore(File(dir, "favicons"))
    }

    @Test
    fun `saved favicon reads back by exact and family host`() {
        val (_, files) = store()
        assertTrue(files.save("www.a.example", byteArrayOf(1, 2, 3), baseTime))
        assertArrayEquals(
            byteArrayOf(1, 2, 3),
            files.readForUrl("https://www.a.example/page"),
        )
        assertArrayEquals(
            byteArrayOf(1, 2, 3),
            files.readForUrl("https://a.example/page"),
        )
        assertNull(files.readForUrl("https://sub.a.example/page"))
        assertNull(files.readForUrl("https://other.example/page"))
        assertNull(files.readForUrl("about:blank"))
    }

    @Test
    fun `exact host wins over family host and overwrite replaces`() {
        val (_, files) = store()
        files.save("a.example", byteArrayOf(1), baseTime)
        files.save("www.a.example", byteArrayOf(2), baseTime + 1_000)
        assertArrayEquals(
            byteArrayOf(1),
            files.readForUrl("https://a.example/"),
        )
        files.save("a.example", byteArrayOf(3), baseTime + 2_000)
        assertArrayEquals(
            byteArrayOf(3),
            files.readForUrl("https://a.example/"),
        )
    }

    @Test
    fun `blank empty and oversized favicons are rejected`() {
        val (_, files) = store()
        files.save("a.example", byteArrayOf(1), baseTime)
        assertFalse(files.save("", byteArrayOf(2), baseTime + 1_000))
        assertFalse(files.save("a.example", ByteArray(0), baseTime + 1_000))
        assertFalse(
            files.save(
                "a.example",
                ByteArray(FaviconFiles.MAX_PNG_BYTES + 1),
                baseTime + 1_000,
            ),
        )
        assertArrayEquals(
            byteArrayOf(1),
            files.readForUrl("https://a.example/"),
        )
    }

    @Test
    fun `cache is capped at the newest entries`() {
        val (dir, files) = store()
        for (i in 0 until FaviconFiles.CAP + 5) {
            assertTrue(
                files.save(
                    "h$i.example", byteArrayOf(i.toByte()),
                    baseTime + i * 1_000L,
                ),
            )
        }
        assertEquals(
            FaviconFiles.CAP,
            dir.listFiles()?.count { it.name.endsWith(".png") },
        )
        assertNull(files.readForUrl("https://h0.example/"))
        assertNull(files.readForUrl("https://h4.example/"))
        assertArrayEquals(
            byteArrayOf(5),
            files.readForUrl("https://h5.example/"),
        )
        assertTrue(files.save("new.example", byteArrayOf(9), 1L))
        assertArrayEquals(
            byteArrayOf(9),
            files.readForUrl("https://new.example/"),
        )
        assertEquals(
            FaviconFiles.CAP,
            dir.listFiles()?.count { it.name.endsWith(".png") },
        )
    }

    @Test
    fun `delete by host removes family and clear removes all`() {
        val (dir, files) = store()
        files.save("a.example", byteArrayOf(1), baseTime)
        files.save("www.a.example", byteArrayOf(2), baseTime + 1_000)
        files.save("sub.a.example", byteArrayOf(3), baseTime + 2_000)
        files.save("b.example", byteArrayOf(4), baseTime + 3_000)
        files.deleteHosts(listOf("a.example"))
        assertNull(files.readForUrl("https://a.example/"))
        assertNull(files.readForUrl("https://www.a.example/"))
        assertArrayEquals(
            byteArrayOf(3),
            files.readForUrl("https://sub.a.example/"),
        )
        files.clear()
        assertNull(files.readForUrl("https://b.example/"))
        assertFalse(dir.exists())
    }

    @Test
    fun `migrated favicon keeps its time and never overwrites newer`() {
        val (dir, files) = store()
        assertTrue(
            files.saveMigrated("a.example", byteArrayOf(1), baseTime),
        )
        val file = File(dir, FaviconFiles.fileNameForHost("a.example"))
        assertEquals(baseTime, file.lastModified())
        files.save("a.example", byteArrayOf(2), baseTime + 10_000)
        assertTrue(
            files.saveMigrated("a.example", byteArrayOf(1), baseTime),
        )
        assertArrayEquals(
            byteArrayOf(2),
            files.readForUrl("https://a.example/"),
        )
        assertTrue(
            files.saveMigrated(
                "a.example", byteArrayOf(3), baseTime + 20_000,
            ),
        )
        assertArrayEquals(
            byteArrayOf(3),
            files.readForUrl("https://a.example/"),
        )
    }

    @Test
    fun `file names are stable normalized and contain no host`() {
        assertEquals(
            FaviconFiles.fileNameForHost("a.example"),
            FaviconFiles.fileNameForHost(" A.EXAMPLE. "),
        )
        assertFalse(
            FaviconFiles.fileNameForHost("a.example").contains("a.example"),
        )
        assertTrue(
            FaviconFiles.fileNameForHost("::1").endsWith(".png"),
        )
        assertFalse(FaviconFiles.fileNameForHost("::1").contains(":"))
    }

    @Test
    fun `empty exact file falls back to family host`() {
        val (dir, files) = store()
        files.save("www.a.example", byteArrayOf(7), baseTime)
        File(dir, FaviconFiles.fileNameForHost("a.example"))
            .writeBytes(ByteArray(0))
        assertArrayEquals(
            byteArrayOf(7),
            files.readForUrl("https://a.example/"),
        )
    }
}
