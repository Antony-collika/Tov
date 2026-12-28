package com.example.byokchat.browser

import java.io.File
import java.security.MessageDigest

object FaviconFiles {
    const val CAP = 100
    const val MAX_PNG_BYTES = 33_750

    fun normalizeHost(host: String): String =
        host.trim().lowercase().trimEnd('.')

    fun isAcceptable(host: String, pngSize: Int): Boolean =
        normalizeHost(host).isNotBlank() && pngSize in 1..MAX_PNG_BYTES

    fun fileNameForHost(host: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(normalizeHost(host).toByteArray(Charsets.UTF_8))
        return digest.joinToString("") {
            (it.toInt() and 0xff).toString(16).padStart(2, '0')
        } + ".png"
    }

    fun familyHosts(host: String): List<String> {
        val normalized = normalizeHost(host)
        if (normalized.isBlank()) return emptyList()
        val bare = HostFamily.bare(normalized)
        return listOf(normalized, bare, "www.$bare").distinct()
    }

    fun hostsToDelete(hosts: Collection<String>): Set<String> =
        hosts.flatMap { familyHosts(it) }.toSet()
}

class FaviconFileStore(private val dir: File) {

    private val lock = Any()

    fun readForUrl(url: String): ByteArray? = synchronized(lock) {
        val host = AddressInput.hostOf(url)
        if (host.isBlank()) return null
        val candidates = FaviconFiles.familyHosts(host)
        readFile(fileForHost(candidates.first()))?.let { return it }
        candidates.drop(1)
            .map { fileForHost(it) }
            .filter { it.isFile }
            .sortedWith(
                compareByDescending<File> { it.lastModified() }
                    .thenBy { it.name },
            )
            .firstNotNullOfOrNull { readFile(it) }
    }

    fun save(host: String, png: ByteArray, now: Long): Boolean =
        synchronized(lock) {
            if (!write(host, png, now)) return false
            pruneLocked(FaviconFiles.fileNameForHost(host))
            true
        }

    fun saveMigrated(host: String, png: ByteArray, updatedAt: Long): Boolean =
        synchronized(lock) {
            val existing = fileForHost(host)
            if (existing.isFile && existing.length() > 0L &&
                existing.lastModified() > updatedAt
            ) {
                return true
            }
            write(host, png, updatedAt)
        }

    fun prune() {
        synchronized(lock) { pruneLocked(null) }
    }

    fun deleteHosts(hosts: Collection<String>) {
        synchronized(lock) {
            for (host in FaviconFiles.hostsToDelete(hosts)) {
                fileForHost(host).delete()
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            dir.listFiles()?.forEach { it.deleteRecursively() }
            dir.delete()
        }
    }

    private fun fileForHost(host: String): File =
        File(dir, FaviconFiles.fileNameForHost(host))

    private fun readFile(file: File): ByteArray? {
        if (!file.isFile || file.length() == 0L ||
            file.length() > FaviconFiles.MAX_PNG_BYTES
        ) {
            return null
        }
        return runCatching { file.readBytes() }.getOrNull()
            ?.takeIf { it.isNotEmpty() }
    }

    private fun write(host: String, png: ByteArray, updatedAt: Long): Boolean {
        if (!FaviconFiles.isAcceptable(host, png.size)) return false
        val target = fileForHost(host)
        val temp = File(dir, target.name + ".tmp")
        val written = runCatching {
            dir.mkdirs()
            temp.writeBytes(png)
            if (!temp.renameTo(target)) {
                target.delete()
                check(temp.renameTo(target))
            }
            target.setLastModified(maxOf(updatedAt, 1L))
        }.isSuccess
        if (!written) temp.delete()
        return written
    }

    private fun pruneLocked(keepName: String?) {
        val files = dir.listFiles()?.toList().orEmpty()
        files.filter { it.name.endsWith(".tmp") }.forEach { it.delete() }
        val pngs = files.filter { it.isFile && it.name.endsWith(".png") }
            .sortedWith(
                compareByDescending<File> { it.lastModified() }
                    .thenBy { it.name },
            )
        if (pngs.size <= FaviconFiles.CAP) return
        val kept = pngs.take(FaviconFiles.CAP)
            .map { it.name }.toMutableSet()
        if (keepName != null && keepName !in kept &&
            pngs.any { it.name == keepName }
        ) {
            kept.remove(pngs.take(FaviconFiles.CAP).last().name)
            kept.add(keepName)
        }
        pngs.filterNot { it.name in kept }.forEach { it.delete() }
    }
}
