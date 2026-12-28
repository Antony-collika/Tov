package com.example.byokchat.browser

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

class BrowserStore(context: Context) : UserScriptStore {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val faviconFiles = FaviconFileStore(
        File(context.applicationContext.noBackupFilesDir, "favicons"),
    )

    private var legacyFaviconsMigrated = false

    private val lock = Any()

    init {
        synchronized(lock) {
            if (prefs.getLong(KEY_GRANT_MIGRATION_AT, 0L) <= 0L) {
                prefs.edit()
                    .putLong(KEY_GRANT_MIGRATION_AT, System.currentTimeMillis())
                    .apply()
            }
            val kept = readPermissions().filterNot {
                it.profile == PROFILE_INCOGNITO &&
                    it.kind in INCOGNITO_ONCE_KINDS
            }
            if (kept.size != readPermissions().size) writePermissions(kept)
        }
    }

    fun loadSessionTabs(): List<PersistedTab> = synchronized(lock) {
        readTabs().sortedBy { it.order }
    }

    fun saveSessionTabs(tabs: List<PersistedTab>) {
        synchronized(lock) { writeTabs(persistableTabs(tabs)) }
    }

    fun addHistory(url: String, title: String) {
        if (url.isBlank()) return
        synchronized(lock) {
            writeHistory(mergeHistory(readHistory(), url, title, System.currentTimeMillis()))
        }
    }

    fun history(): List<HistoryEntry> = synchronized(lock) { readHistory() }

    fun searchHistory(q: String): List<HistoryEntry> = synchronized(lock) {
        filterHistory(readHistory(), q)
    }

    fun deleteHistory(url: String, visitedAt: Long) {
        synchronized(lock) {
            writeHistory(readHistory().filterNot { it.url == url && it.visitedAt == visitedAt })
        }
    }

    fun clearHistory(sinceMs: Long) {
        synchronized(lock) { writeHistory(historyAfterClear(readHistory(), sinceMs)) }
    }

    fun deleteHistoryForHosts(hosts: Collection<String>) {
        if (hosts.isEmpty()) return
        synchronized(lock) {
            writeHistory(
                SiteDataPolicy.historyAfterClearingHosts(readHistory(), hosts),
            )
        }
    }

    fun bookmarks(): List<BookmarkEntry> = synchronized(lock) { readBookmarks() }

    fun addBookmark(url: String, title: String) {
        if (url.isBlank()) return
        synchronized(lock) {
            writeBookmarks(upsertBookmark(readBookmarks(), url, title, System.currentTimeMillis()))
        }
    }

    fun removeBookmark(url: String) {
        synchronized(lock) { writeBookmarks(readBookmarks().filterNot { it.url == url }) }
    }

    fun renameBookmark(url: String, newTitle: String) {
        synchronized(lock) {
            writeBookmarks(readBookmarks().map {
                if (it.url == url) it.copy(title = newTitle) else it
            })
        }
    }

    fun isBookmarked(url: String): Boolean = synchronized(lock) {
        readBookmarks().any { it.url == url }
    }

    fun shortcuts(): List<ShortcutEntry> = synchronized(lock) { readShortcuts() }

    fun addShortcut(name: String, url: String): ShortcutAddResult =
        synchronized(lock) {
            val (updated, result) = Shortcuts.add(
                readShortcuts(),
                java.util.UUID.randomUUID().toString().take(8),
                name, url, System.currentTimeMillis(),
            )
            if (result != ShortcutAddResult.INVALID) writeShortcuts(updated)
            result
        }

    fun editShortcut(id: String, name: String, url: String): ShortcutEditResult =
        synchronized(lock) {
            val (updated, result) = Shortcuts.edit(readShortcuts(), id, name, url)
            if (result == ShortcutEditResult.UPDATED ||
                result == ShortcutEditResult.MERGED_DUPLICATE
            ) {
                writeShortcuts(updated)
            }
            result
        }

    fun removeShortcut(id: String) {
        synchronized(lock) { writeShortcuts(Shortcuts.remove(readShortcuts(), id)) }
    }

    fun moveShortcut(id: String, delta: Int) {
        synchronized(lock) { writeShortcuts(Shortcuts.move(readShortcuts(), id, delta)) }
    }

    fun shortcutForUrl(url: String): ShortcutEntry? = synchronized(lock) {
        Shortcuts.byUrl(readShortcuts(), url)
    }

    fun faviconPngForUrl(url: String): ByteArray? = synchronized(lock) {
        migrateLegacyFaviconsLocked()
        faviconFiles.readForUrl(url)
    }

    fun saveFavicon(host: String, png: ByteArray) {
        synchronized(lock) {
            migrateLegacyFaviconsLocked()
            faviconFiles.save(host, png, System.currentTimeMillis())
        }
    }

    fun deleteFaviconsForHosts(hosts: Collection<String>) {
        if (hosts.isEmpty()) return
        synchronized(lock) {
            migrateLegacyFaviconsLocked()
            faviconFiles.deleteHosts(hosts)
            if (prefs.contains(LEGACY_KEY_FAVICONS)) {
                val bare = hosts.map { HostFamily.bare(it) }.toSet()
                writeLegacyFavicons(
                    readLegacyFavicons().filterNot {
                        HostFamily.bare(it.host) in bare
                    },
                )
            }
        }
    }

    fun clearFavicons() {
        synchronized(lock) {
            faviconFiles.clear()
            prefs.edit().remove(LEGACY_KEY_FAVICONS).apply()
            legacyFaviconsMigrated = true
        }
    }

    fun downloads(): List<DownloadEntry> = synchronized(lock) { readDownloads() }

    fun upsertDownload(e: DownloadEntry) {
        synchronized(lock) { writeDownloads(upsertDownloadEntry(readDownloads(), e)) }
    }

    fun removeDownload(id: String) {
        synchronized(lock) { writeDownloads(readDownloads().filterNot { it.id == id }) }
    }

    fun clearFinishedDownloads() {
        synchronized(lock) { writeDownloads(downloadsAfterClearFinished(readDownloads())) }
    }

    fun downloadFolder(owner: DownloadOwner = DownloadOwner.USER): DownloadFolder? =
        synchronized(lock) {
            val prefix = if (owner == DownloadOwner.AGENT) "agent_" else ""
            val kind = prefs.getString(prefix + KEY_DOWNLOAD_FOLDER_KIND, null)
                ?: return null
            val parsed = runCatching { DownloadFolderKind.valueOf(kind) }.getOrNull()
                ?: return null
            DownloadFolders.normalized(
                DownloadFolder(
                    kind = parsed,
                    treeUri = prefs.getString(prefix + KEY_DOWNLOAD_FOLDER_URI, "") ?: "",
                    label = prefs.getString(prefix + KEY_DOWNLOAD_FOLDER_LABEL, "Downloads")
                        ?: "Downloads",
                ),
            )
        }

    fun setDownloadFolder(folder: DownloadFolder, owner: DownloadOwner = DownloadOwner.USER) {
        synchronized(lock) {
            val normalized = DownloadFolders.normalized(folder)
            val prefix = if (owner == DownloadOwner.AGENT) "agent_" else ""
            prefs.edit()
                .putString(prefix + KEY_DOWNLOAD_FOLDER_KIND, normalized.kind.name)
                .putString(prefix + KEY_DOWNLOAD_FOLDER_URI, normalized.treeUri)
                .putString(prefix + KEY_DOWNLOAD_FOLDER_LABEL, normalized.label)
                .apply()
        }
    }

    fun sitePermissions(): List<SitePermissionEntry> = synchronized(lock) {
        val now = System.currentTimeMillis()
        val migration = grantMigrationAt()
        readPermissions().mapNotNull { entry ->
            val grantedAt = GrantExpiry.effectiveGrantedAt(
                entry.grantedAt.takeIf { it > 0 }, migration,
            )
            if (entry.allowed && GrantExpiry.isExpired(grantedAt, now)) {
                null
            } else {
                entry.copy(grantedAt = grantedAt)
            }
        }
    }

    fun setSitePermission(e: SitePermissionEntry) {
        synchronized(lock) { writePermissions(upsertPermission(readPermissions(), e)) }
    }

    fun sitePermission(host: String, kind: SitePermissionKind, profile: String): Boolean? =
        synchronized(lock) {
            val h = normalizeHost(host)
            val p = normalizeProfile(profile)
            val entry = readPermissions()
                .firstOrNull { it.host == h && it.kind == kind && it.profile == p }
                ?: return null
            if (entry.allowed) {
                val grantedAt = GrantExpiry.effectiveGrantedAt(
                    entry.grantedAt.takeIf { it > 0 }, grantMigrationAt(),
                )
                if (GrantExpiry.isExpired(grantedAt, System.currentTimeMillis())) {
                    return null
                }
            }
            entry.allowed
        }

    fun removeSitePermission(host: String, kind: SitePermissionKind, profile: String) {
        synchronized(lock) {
            writePermissions(
                permissionsAfterRevoke(readPermissions(), host, kind, profile),
            )
        }
    }

    fun clearSitePermissions(profile: String? = null) {
        synchronized(lock) {
            if (profile == null) {
                writePermissions(emptyList())
            } else {
                val p = normalizeProfile(profile)
                writePermissions(readPermissions().filterNot { it.profile == p })
            }
        }
    }

    fun settings(): BrowserSettings = synchronized(lock) { readSettings() }

    fun saveSettings(s: BrowserSettings) {
        synchronized(lock) { writeSettings(s) }
    }

    fun subdomainOptIns(): Set<String> =
        activeGrantHosts(GrantKind.AGENT_USE_SUBDOMAINS, synchronized(lock) {
            readStringList(KEY_SUBDOMAIN_OPT_INS).toSet()
        })

    fun setSubdomainOptIn(host: String, enabled: Boolean) {
        val root = HostFamily.bare(host.trim())
        if (root.isBlank()) return
        synchronized(lock) {
            val current = readStringList(KEY_SUBDOMAIN_OPT_INS).toMutableSet()
            if (enabled) current.add(root) else current.remove(root)
            writeStringList(KEY_SUBDOMAIN_OPT_INS, current.toList())
            if (enabled) {
                recordGrant(GrantKind.AGENT_USE_SUBDOMAINS, listOf(root))
            } else {
                removeGrant(GrantKind.AGENT_USE_SUBDOMAINS, listOf(root))
            }
        }
    }

    fun downloadGrantHosts(): Set<String> =
        activeGrantHosts(GrantKind.DOWNLOAD, synchronized(lock) {
            readStringList(KEY_DOWNLOAD_GRANT_HOSTS).toSet()
        })

    fun setDownloadGrantHost(host: String, enabled: Boolean) {
        val variants = HostFamily.variants(host.trim())
        if (variants.isEmpty()) return
        synchronized(lock) {
            val current = readStringList(KEY_DOWNLOAD_GRANT_HOSTS).toMutableSet()
            if (enabled) current.addAll(variants) else current.removeAll(variants)
            writeStringList(KEY_DOWNLOAD_GRANT_HOSTS, current.toList())
            if (enabled) {
                recordGrant(GrantKind.DOWNLOAD, variants)
            } else {
                removeGrant(GrantKind.DOWNLOAD, variants)
            }
        }
    }

    fun downloadGrantSubdomainRoots(): Set<String> =
        activeGrantHosts(GrantKind.DOWNLOAD_SUBDOMAINS, synchronized(lock) {
            readStringList(KEY_DOWNLOAD_GRANT_SUBDOMAINS).toSet()
        })

    fun setDownloadGrantSubdomains(host: String, enabled: Boolean) {
        val root = HostFamily.bare(host.trim())
        if (root.isBlank()) return
        synchronized(lock) {
            val current = readStringList(KEY_DOWNLOAD_GRANT_SUBDOMAINS).toMutableSet()
            if (enabled) current.add(root) else current.remove(root)
            writeStringList(KEY_DOWNLOAD_GRANT_SUBDOMAINS, current.toList())
            if (enabled) {
                recordGrant(GrantKind.DOWNLOAD_SUBDOMAINS, listOf(root))
            } else {
                removeGrant(GrantKind.DOWNLOAD_SUBDOMAINS, listOf(root))
            }
        }
    }

    fun fillGrantHosts(): Set<String> =
        activeGrantHosts(GrantKind.FILL, synchronized(lock) {
            readStringList(KEY_FILL_GRANT_HOSTS).toSet()
        })

    fun setFillGrantHost(host: String, enabled: Boolean) {
        val variants = HostFamily.variants(host.trim())
        if (variants.isEmpty()) return
        synchronized(lock) {
            val current = readStringList(KEY_FILL_GRANT_HOSTS).toMutableSet()
            if (enabled) current.addAll(variants) else current.removeAll(variants)
            writeStringList(KEY_FILL_GRANT_HOSTS, current.toList())
            if (enabled) {
                recordGrant(GrantKind.FILL, variants)
            } else {
                removeGrant(GrantKind.FILL, variants)
            }
        }
    }

    fun fillGrantSubdomainRoots(): Set<String> =
        activeGrantHosts(GrantKind.FILL_SUBDOMAINS, synchronized(lock) {
            readStringList(KEY_FILL_GRANT_SUBDOMAINS).toSet()
        })

    fun setFillGrantSubdomains(host: String, enabled: Boolean) {
        val root = HostFamily.bare(host.trim())
        if (root.isBlank()) return
        synchronized(lock) {
            val current = readStringList(KEY_FILL_GRANT_SUBDOMAINS).toMutableSet()
            if (enabled) current.add(root) else current.remove(root)
            writeStringList(KEY_FILL_GRANT_SUBDOMAINS, current.toList())
            if (enabled) {
                recordGrant(GrantKind.FILL_SUBDOMAINS, listOf(root))
            } else {
                removeGrant(GrantKind.FILL_SUBDOMAINS, listOf(root))
            }
        }
    }

    fun sendGrantHosts(): Set<String> =
        activeGrantHosts(GrantKind.SEND, synchronized(lock) {
            readStringList(KEY_SEND_GRANT_HOSTS).toSet()
        })

    fun setSendGrantHost(host: String, enabled: Boolean) {
        val variants = HostFamily.variants(host.trim())
        if (variants.isEmpty()) return
        synchronized(lock) {
            val current = readStringList(KEY_SEND_GRANT_HOSTS).toMutableSet()
            if (enabled) current.addAll(variants) else current.removeAll(variants)
            writeStringList(KEY_SEND_GRANT_HOSTS, current.toList())
            if (enabled) {
                recordGrant(GrantKind.SEND, variants)
            } else {
                removeGrant(GrantKind.SEND, variants)
            }
        }
    }

    fun sendGrantSubdomainRoots(): Set<String> =
        activeGrantHosts(GrantKind.SEND_SUBDOMAINS, synchronized(lock) {
            readStringList(KEY_SEND_GRANT_SUBDOMAINS).toSet()
        })

    fun setSendGrantSubdomains(host: String, enabled: Boolean) {
        val root = HostFamily.bare(host.trim())
        if (root.isBlank()) return
        synchronized(lock) {
            val current = readStringList(KEY_SEND_GRANT_SUBDOMAINS).toMutableSet()
            if (enabled) current.add(root) else current.remove(root)
            writeStringList(KEY_SEND_GRANT_SUBDOMAINS, current.toList())
            if (enabled) {
                recordGrant(GrantKind.SEND_SUBDOMAINS, listOf(root))
            } else {
                removeGrant(GrantKind.SEND_SUBDOMAINS, listOf(root))
            }
        }
    }

    fun uploadGrantHosts(): Set<String> =
        activeGrantHosts(GrantKind.UPLOAD, synchronized(lock) {
            readStringList(KEY_UPLOAD_GRANT_HOSTS).toSet()
        })

    fun setUploadGrantHost(host: String, enabled: Boolean) {
        val variants = HostFamily.variants(host.trim())
        if (variants.isEmpty()) return
        synchronized(lock) {
            val current = readStringList(KEY_UPLOAD_GRANT_HOSTS).toMutableSet()
            if (enabled) current.addAll(variants) else current.removeAll(variants)
            writeStringList(KEY_UPLOAD_GRANT_HOSTS, current.toList())
            if (enabled) {
                recordGrant(GrantKind.UPLOAD, variants)
            } else {
                removeGrant(GrantKind.UPLOAD, variants)
            }
        }
    }

    fun uploadGrantSubdomainRoots(): Set<String> =
        activeGrantHosts(GrantKind.UPLOAD_SUBDOMAINS, synchronized(lock) {
            readStringList(KEY_UPLOAD_GRANT_SUBDOMAINS).toSet()
        })

    fun setUploadGrantSubdomains(host: String, enabled: Boolean) {
        val root = HostFamily.bare(host.trim())
        if (root.isBlank()) return
        synchronized(lock) {
            val current = readStringList(KEY_UPLOAD_GRANT_SUBDOMAINS).toMutableSet()
            if (enabled) current.add(root) else current.remove(root)
            writeStringList(KEY_UPLOAD_GRANT_SUBDOMAINS, current.toList())
            if (enabled) {
                recordGrant(GrantKind.UPLOAD_SUBDOMAINS, listOf(root))
            } else {
                removeGrant(GrantKind.UPLOAD_SUBDOMAINS, listOf(root))
            }
        }
    }

    fun fieldFillingRules(): List<FieldFillingRule> = synchronized(lock) {
        FieldFillingRules.decode(prefs.getString(KEY_FIELD_FILLING_RULES, null))
    }

    fun saveFieldFillingRule(rule: FieldFillingRule) {
        synchronized(lock) {
            val next = FieldFillingRules.upsert(
                FieldFillingRules.decode(
                    prefs.getString(KEY_FIELD_FILLING_RULES, null),
                ),
                rule,
            )
            prefs.edit()
                .putString(KEY_FIELD_FILLING_RULES, FieldFillingRules.encode(next))
                .apply()
        }
    }

    fun deleteFieldFillingRule(id: String) {
        synchronized(lock) {
            val next = FieldFillingRules.decode(
                prefs.getString(KEY_FIELD_FILLING_RULES, null),
            ).filterNot { it.id == id }
            prefs.edit()
                .putString(KEY_FIELD_FILLING_RULES, FieldFillingRules.encode(next))
                .apply()
        }
    }

    fun popupAllowHosts(): Set<String> =
        activeGrantHosts(GrantKind.POPUP, synchronized(lock) {
            readStringList(KEY_POPUP_ALLOW_HOSTS).toSet()
        })

    fun setPopupAllowHost(host: String, enabled: Boolean) {
        val variants = HostFamily.variants(host.trim())
        if (variants.isEmpty()) return
        synchronized(lock) {
            val current = readStringList(KEY_POPUP_ALLOW_HOSTS).toMutableSet()
            if (enabled) current.addAll(variants) else current.removeAll(variants)
            writeStringList(KEY_POPUP_ALLOW_HOSTS, current.toList())
            if (enabled) {
                recordGrant(GrantKind.POPUP, variants)
            } else {
                removeGrant(GrantKind.POPUP, variants)
            }
        }
    }

    fun adBlockAllowlist(): Set<String> = synchronized(lock) {
        readStringList(KEY_ADBLOCK_ALLOWLIST).toSet()
    }

    fun setAdBlockAllowlisted(host: String, allowlisted: Boolean) {
        val root = HostFamily.bare(host.trim())
        if (root.isBlank()) return
        synchronized(lock) {
            val current = readStringList(KEY_ADBLOCK_ALLOWLIST).toMutableSet()
            if (allowlisted) current.add(root) else current.remove(root)
            writeStringList(KEY_ADBLOCK_ALLOWLIST, current.toList())
        }
    }

    fun clearLoginSkipKeys() {
        synchronized(lock) { writeStringList(KEY_LOGIN_SKIP_KEYS, emptyList()) }
    }

    fun orphanIncognitoProfiles(): List<String> = synchronized(lock) {
        readStringList(KEY_ORPHAN_INCOGNITO_PROFILES)
    }

    fun addOrphanIncognitoProfile(name: String) {
        if (name.isBlank()) return
        synchronized(lock) {
            val current = readStringList(KEY_ORPHAN_INCOGNITO_PROFILES)
            if (name !in current) {
                writeStringList(KEY_ORPHAN_INCOGNITO_PROFILES, current + name)
            }
        }
    }

    fun removeOrphanIncognitoProfile(name: String) {
        synchronized(lock) {
            writeStringList(
                KEY_ORPHAN_INCOGNITO_PROFILES,
                readStringList(KEY_ORPHAN_INCOGNITO_PROFILES).filterNot { it == name },
            )
        }
    }

    override fun list(): List<UserScript> = synchronized(lock) { readUserScripts() }

    override fun upsert(script: UserScript) {
        synchronized(lock) {
            val current = readUserScripts()
            val next = if (current.any { it.id == script.id }) {
                current.map { if (it.id == script.id) script else it }
            } else {
                current + script
            }
            writeUserScripts(next)
        }
    }

    override fun delete(id: String) {
        synchronized(lock) { writeUserScripts(readUserScripts().filterNot { it.id == id }) }
    }

    override fun setEnabled(id: String, enabled: Boolean) {
        synchronized(lock) {
            writeUserScripts(readUserScripts().map {
                if (it.id == id) it.copy(enabled = enabled) else it
            })
        }
    }

    private fun readUserScripts(): List<UserScript> =
        UserScripts.decode(prefs.getString(KEY_USER_SCRIPTS, null))

    private fun writeUserScripts(scripts: List<UserScript>) {
        prefs.edit().putString(KEY_USER_SCRIPTS, UserScripts.encode(scripts)).apply()
    }

    fun grantMigrationAt(): Long = synchronized(lock) {
        prefs.getLong(KEY_GRANT_MIGRATION_AT, 0L)
            .takeIf { it > 0 } ?: System.currentTimeMillis()
    }

    private fun readGrantTimestamps(): MutableMap<String, Long> {
        val raw = prefs.getString(KEY_GRANT_TIMESTAMPS, null)
            ?: return mutableMapOf()
        val obj = runCatching { JSONObject(raw) }.getOrNull()
            ?: return mutableMapOf()
        val result = mutableMapOf<String, Long>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = obj.optLong(key, 0L)
            if (value > 0) result[key] = value
        }
        return result
    }

    private fun writeGrantTimestamps(map: Map<String, Long>) {
        val obj = JSONObject()
        for ((key, value) in map) obj.put(key, value)
        prefs.edit().putString(KEY_GRANT_TIMESTAMPS, obj.toString()).apply()
    }

    private fun grantKey(kind: GrantKind, host: String): String =
        kind.key + "|" + host.lowercase().trimEnd('.')

    fun recordGrant(kind: GrantKind, hosts: Collection<String>) {
        if (hosts.isEmpty()) return
        synchronized(lock) {
            val map = readGrantTimestamps()
            val now = System.currentTimeMillis()
            hosts.forEach { map[grantKey(kind, it)] = now }
            writeGrantTimestamps(map)
        }
    }

    fun removeGrant(kind: GrantKind, hosts: Collection<String>) {
        if (hosts.isEmpty()) return
        synchronized(lock) {
            val map = readGrantTimestamps()
            hosts.forEach { map.remove(grantKey(kind, it)) }
            writeGrantTimestamps(map)
        }
    }

    fun grantEntries(kind: GrantKind, hosts: Set<String>): List<TimedGrant> =
        synchronized(lock) {
            val timestamps = readGrantTimestamps()
            val byHost = hosts.associateWith { host ->
                timestamps[grantKey(kind, host)] ?: 0L
            }.filterValues { it > 0 }
            GrantExpiry.activeGrants(
                hosts, byHost, grantMigrationAt(),
                System.currentTimeMillis(),
            )
        }

    fun activeGrantHosts(kind: GrantKind, hosts: Set<String>): Set<String> =
        grantEntries(kind, hosts).map { it.host }.toSet()

    fun strictWhitelistHosts(): Set<String> = synchronized(lock) {
        readStringList(KEY_STRICT_WHITELIST).toSet()
    }

    fun setStrictWhitelistHost(host: String, enabled: Boolean) {
        val root = HostFamily.bare(host.trim())
        if (root.isBlank()) return
        synchronized(lock) {
            val current = readStringList(KEY_STRICT_WHITELIST).toMutableSet()
            if (enabled) current.add(root) else current.remove(root)
            writeStringList(KEY_STRICT_WHITELIST, current.toList())
        }
    }

    fun clearBrowsingData(history: Boolean, cookiesNote: Boolean = false) {
        synchronized(lock) {
            if (history) writeHistory(emptyList())
        }
    }

    fun clearDownloadsList() {
        synchronized(lock) { writeDownloads(emptyList()) }
    }

    private fun readArray(key: String): JSONArray {
        val raw = prefs.getString(key, null) ?: return JSONArray()
        return runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
    }

    private fun writeArray(key: String, array: JSONArray) {
        prefs.edit().putString(key, array.toString()).apply()
    }

    private fun readStringList(key: String): List<String> {
        val array = readArray(key)
        val result = mutableListOf<String>()
        for (i in 0 until array.length()) {
            val value = array.optString(i)
            if (value.isNotBlank() && value !in result) result.add(value)
        }
        return result
    }

    private fun writeStringList(key: String, values: List<String>) {
        val array = JSONArray()
        for (value in values) array.put(value)
        writeArray(key, array)
    }

    private fun readTabs(): List<PersistedTab> {
        val array = readArray(KEY_SESSION_TABS)
        val result = mutableListOf<PersistedTab>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val tab = runCatching {
                val id = o.optString("id")
                val url = o.optString("url")
                if (id.isBlank() || url.isBlank()) return@runCatching null
                val mode = runCatching { TabMode.valueOf(o.optString("mode")) }.getOrNull()
                    ?: return@runCatching null
                PersistedTab(
                    id = id,
                    url = url,
                    title = o.optString("title"),
                    mode = mode,
                    order = o.optInt("order", i),
                    lastUsedAt = o.optLong("lastUsedAt", 0L),
                    desktopSite = o.optBoolean("desktopSite", false),
                    isActive = o.optBoolean("isActive", false),
                    ownerConversationId = o.optString("ownerConversationId").ifBlank { null },
                    stateBase64 = o.optString("stateBase64")
                        .takeIf { TabStateBounds.decodeStateBytes(it) != null },
                    scrollX = o.optInt("scrollX", 0),
                    scrollY = o.optInt("scrollY", 0),
                    openerTabId = o.optString("openerTabId")
                        .ifBlank { null },
                )
            }.getOrNull() ?: continue
            result.add(tab)
        }
        return persistableTabs(result)
    }

    private fun writeTabs(tabs: List<PersistedTab>) {
        val array = JSONArray()
        for (tab in tabs) {
            array.put(
                JSONObject()
                    .put("id", tab.id)
                    .put("url", tab.url)
                    .put("title", tab.title)
                    .put("mode", tab.mode.name)
                    .put("order", tab.order)
                    .put("lastUsedAt", tab.lastUsedAt)
                    .put("desktopSite", tab.desktopSite)
                    .put("isActive", tab.isActive)
                    .put("ownerConversationId", tab.ownerConversationId ?: "")
                    .put("stateBase64", tab.stateBase64 ?: "")
                    .put("scrollX", tab.scrollX)
                    .put("scrollY", tab.scrollY)
                    .put("openerTabId", tab.openerTabId ?: "")
            )
        }
        writeArray(KEY_SESSION_TABS, array)
    }

    private fun readHistory(): List<HistoryEntry> {
        val array = readArray(KEY_HISTORY)
        val result = mutableListOf<HistoryEntry>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val url = o.optString("url")
            if (url.isBlank()) continue
            result.add(
                HistoryEntry(
                    url = url,
                    title = o.optString("title"),
                    visitedAt = o.optLong("visitedAt", 0L),
                )
            )
        }
        return result
    }

    private fun writeHistory(entries: List<HistoryEntry>) {
        val array = JSONArray()
        for (entry in entries) {
            array.put(
                JSONObject()
                    .put("url", entry.url)
                    .put("title", entry.title)
                    .put("visitedAt", entry.visitedAt)
            )
        }
        writeArray(KEY_HISTORY, array)
    }

    private fun readBookmarks(): List<BookmarkEntry> {
        val array = readArray(KEY_BOOKMARKS)
        val result = mutableListOf<BookmarkEntry>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val url = o.optString("url")
            if (url.isBlank()) continue
            result.add(
                BookmarkEntry(
                    url = url,
                    title = o.optString("title"),
                    createdAt = o.optLong("createdAt", 0L),
                )
            )
        }
        return result
    }

    private fun writeBookmarks(entries: List<BookmarkEntry>) {
        val array = JSONArray()
        for (entry in entries) {
            array.put(
                JSONObject()
                    .put("url", entry.url)
                    .put("title", entry.title)
                    .put("createdAt", entry.createdAt)
            )
        }
        writeArray(KEY_BOOKMARKS, array)
    }

    private fun readShortcuts(): List<ShortcutEntry> {
        val array = readArray(KEY_SHORTCUTS)
        val result = mutableListOf<ShortcutEntry>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val id = o.optString("id")
            val url = o.optString("url")
            if (id.isBlank() || url.isBlank()) continue
            if (result.any { it.url == url }) continue
            result.add(
                ShortcutEntry(
                    id = id,
                    name = o.optString("name"),
                    url = url,
                    createdAt = o.optLong("createdAt", 0L),
                ),
            )
        }
        return result
    }

    private fun writeShortcuts(entries: List<ShortcutEntry>) {
        val array = JSONArray()
        for (entry in entries) {
            array.put(
                JSONObject()
                    .put("id", entry.id)
                    .put("name", entry.name)
                    .put("url", entry.url)
                    .put("createdAt", entry.createdAt),
            )
        }
        writeArray(KEY_SHORTCUTS, array)
    }

    private data class LegacyFavicon(
        val host: String,
        val pngBase64: String,
        val updatedAt: Long,
    )

    private fun migrateLegacyFaviconsLocked() {
        if (legacyFaviconsMigrated) return
        if (!prefs.contains(LEGACY_KEY_FAVICONS)) {
            legacyFaviconsMigrated = true
            return
        }
        var allWritten = true
        for (entry in readLegacyFavicons()) {
            val png = runCatching {
                Base64.decode(entry.pngBase64, Base64.NO_WRAP)
            }.getOrNull() ?: continue
            if (!FaviconFiles.isAcceptable(entry.host, png.size)) continue
            if (!faviconFiles.saveMigrated(entry.host, png, entry.updatedAt)) {
                allWritten = false
            }
        }
        faviconFiles.prune()
        if (allWritten) {
            prefs.edit().remove(LEGACY_KEY_FAVICONS).apply()
            legacyFaviconsMigrated = true
        }
    }

    private fun readLegacyFavicons(): List<LegacyFavicon> {
        val array = readArray(LEGACY_KEY_FAVICONS)
        val result = mutableListOf<LegacyFavicon>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val host = o.optString("host")
            val data = o.optString("png")
            if (host.isBlank() || data.isBlank() ||
                data.length > MAX_LEGACY_BASE64_CHARS
            ) {
                continue
            }
            if (result.any { it.host == host }) continue
            result.add(LegacyFavicon(host, data, o.optLong("updatedAt", 0L)))
        }
        return result.take(FaviconFiles.CAP)
    }

    private fun writeLegacyFavicons(entries: List<LegacyFavicon>) {
        if (entries.isEmpty()) {
            prefs.edit().remove(LEGACY_KEY_FAVICONS).apply()
            legacyFaviconsMigrated = true
            return
        }
        val array = JSONArray()
        for (entry in entries) {
            array.put(
                JSONObject()
                    .put("host", entry.host)
                    .put("png", entry.pngBase64)
                    .put("updatedAt", entry.updatedAt),
            )
        }
        writeArray(LEGACY_KEY_FAVICONS, array)
    }

    private fun readDownloads(): List<DownloadEntry> {
        val array = readArray(KEY_DOWNLOADS)
        val result = mutableListOf<DownloadEntry>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val entry = runCatching {
                val id = o.optString("id")
                val url = o.optString("url")
                if (id.isBlank() || url.isBlank()) return@runCatching null
                val status = runCatching { DownloadStatus.valueOf(o.optString("status")) }
                    .getOrNull() ?: return@runCatching null
                DownloadEntry(
                    id = id,
                    url = url,
                    fileName = o.optString("fileName"),
                    status = status,
                    path = o.optString("path"),
                    createdAt = o.optLong("createdAt", 0L),
                    totalBytes = o.optLong("totalBytes", -1L),
                    downloadedBytes = o.optLong("downloadedBytes", 0L),
                    mimeType = o.optString("mimeType"),
                    error = o.optString("error"),
                    owner = runCatching {
                        DownloadOwner.valueOf(o.optString("owner"))
                    }.getOrDefault(DownloadOwner.USER),
                )
            }.getOrNull() ?: continue
            result.add(entry)
        }
        return result
    }

    private fun writeDownloads(entries: List<DownloadEntry>) {
        val array = JSONArray()
        for (entry in entries) {
            array.put(
                JSONObject()
                    .put("id", entry.id)
                    .put("url", entry.url)
                    .put("fileName", entry.fileName)
                    .put("status", entry.status.name)
                    .put("path", entry.path)
                    .put("createdAt", entry.createdAt)
                    .put("totalBytes", entry.totalBytes)
                    .put("downloadedBytes", entry.downloadedBytes)
                    .put("mimeType", entry.mimeType)
                    .put("error", entry.error)
                    .put("owner", entry.owner.name)
            )
        }
        writeArray(KEY_DOWNLOADS, array)
    }

    private fun readPermissions(): List<SitePermissionEntry> {
        val array = readArray(KEY_SITE_PERMISSIONS)
        val result = mutableListOf<SitePermissionEntry>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val entry = runCatching {
                val host = normalizeHost(o.optString("host"))
                if (host.isBlank()) return@runCatching null
                val kind = runCatching { SitePermissionKind.valueOf(o.optString("kind")) }
                    .getOrNull() ?: return@runCatching null
                SitePermissionEntry(
                    host = host,
                    kind = kind,
                    allowed = o.optBoolean("allowed", false),
                    profile = normalizeProfile(o.optString("profile", PROFILE_NORMAL)),
                    grantedAt = o.optLong("grantedAt", 0L),
                )
            }.getOrNull() ?: continue
            result.add(entry)
        }
        return result
    }

    private fun writePermissions(entries: List<SitePermissionEntry>) {
        val array = JSONArray()
        for (entry in entries) {
            array.put(
                JSONObject()
                    .put("host", entry.host)
                    .put("kind", entry.kind.name)
                    .put("allowed", entry.allowed)
                    .put("profile", entry.profile)
                    .put("grantedAt", entry.grantedAt)
            )
        }
        writeArray(KEY_SITE_PERMISSIONS, array)
    }

    private fun readSettings(): BrowserSettings {
        val defaults = BrowserSettings()
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return defaults
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return defaults
        val engine = runCatching { SearchEngine.valueOf(o.optString("searchEngine")) }
            .getOrDefault(defaults.searchEngine)
        val textZoom = o.optInt("textZoom", defaults.textZoom)
        return BrowserSettings(
            searchEngine = engine,
            restoreTabs = o.optBoolean("restoreTabs", defaults.restoreTabs),
            homePage = o.optString("homePage", defaults.homePage),
            textZoom = if (textZoom > 0) textZoom else defaults.textZoom,
            desktopDefault = o.optBoolean("desktopDefault", defaults.desktopDefault),
            forceEnableZoom = o.optBoolean("forceEnableZoom", defaults.forceEnableZoom),
            blockThirdPartyCookies = ThirdPartyCookieSetting.blockFromStored(
                if (o.has("blockThirdPartyCookies")) {
                    o.optBoolean("blockThirdPartyCookies")
                } else {
                    null
                },
                if (o.has("thirdPartyCookies")) {
                    o.optBoolean("thirdPartyCookies")
                } else {
                    null
                },
            ),
            blockPopups = o.optBoolean("blockPopups", defaults.blockPopups),
            blockTabUnderRedirects = o.optBoolean(
                "blockTabUnderRedirects", defaults.blockTabUnderRedirects,
            ),
            backgroundPlayback = o.optBoolean("backgroundPlayback", defaults.backgroundPlayback),
            youtubeAdBlock = o.optBoolean("youtubeAdBlock", defaults.youtubeAdBlock),
            adBlock = o.optBoolean("adBlock", defaults.adBlock),
            hideNotices = o.optBoolean("hideNotices", defaults.hideNotices),
            videoAutoplay = o.optBoolean("videoAutoplay", defaults.videoAutoplay),
            scriptScope = ScriptScopeLevel.fromName(o.optString("scriptScope")),
            userAgent = UserAgentChoice.fromName(o.optString("userAgent")),
            typingSimulationEnabled = o.optBoolean(
                "typingSimulationEnabled", defaults.typingSimulationEnabled,
            ),
            autoTypingGapSpeedMultiplier = TypingPlanner.normalizeSpeedMultiplier(
                o.optDouble(
                    "autoTypingGapSpeedMultiplier",
                    o.optDouble(
                        "autoTypingSpeedMultiplier",
                        defaults.autoTypingGapSpeedMultiplier,
                    ),
                ),
            ),
            autoTypingHesitationSpeedMultiplier =
                TypingPlanner.normalizeSpeedMultiplier(
                    o.optDouble(
                        "autoTypingHesitationSpeedMultiplier",
                        defaults.autoTypingHesitationSpeedMultiplier,
                    ),
                ),
            autoScreenshotAfterMotionEnabled = o.optBoolean(
                "autoScreenshotAfterMotionEnabled",
                defaults.autoScreenshotAfterMotionEnabled,
            ),
            autoScreenshotCheckIntervalSeconds =
                AutoScreenshotAfterMotionPolicy.normalizeIntervalSeconds(
                    o.optDouble(
                        "autoScreenshotCheckIntervalSeconds",
                        defaults.autoScreenshotCheckIntervalSeconds,
                    ),
                ),
            autoScreenshotRechecks =
                AutoScreenshotAfterMotionPolicy.normalizeRechecks(
                    o.optInt(
                        "autoScreenshotRechecks",
                        defaults.autoScreenshotRechecks,
                    ),
                ),
            quickBatchActionEnabled = o.optBoolean(
                "quickBatchActionEnabled",
                defaults.quickBatchActionEnabled,
            ),
            privacyMode = PrivacyMode.fromName(o.optString("privacyMode")),
            actionCheckerEnabled = o.optBoolean(
                "actionCheckerEnabled", defaults.actionCheckerEnabled,
            ),
            offerToSavePasswords = o.optBoolean(
                "offerToSavePasswords", defaults.offerToSavePasswords,
            ),
            passwordAutofill = o.optBoolean(
                "passwordAutofill", defaults.passwordAutofill,
            ),
        )
    }

    private fun writeSettings(s: BrowserSettings) {
        val o = JSONObject()
            .put("searchEngine", s.searchEngine.name)
            .put("restoreTabs", s.restoreTabs)
            .put("homePage", s.homePage)
            .put("textZoom", s.textZoom)
            .put("desktopDefault", s.desktopDefault)
            .put("forceEnableZoom", s.forceEnableZoom)
            .put("blockThirdPartyCookies", s.blockThirdPartyCookies)
            .put("blockPopups", s.blockPopups)
            .put("blockTabUnderRedirects", s.blockTabUnderRedirects)
            .put("backgroundPlayback", s.backgroundPlayback)
            .put("youtubeAdBlock", s.youtubeAdBlock)
            .put("adBlock", s.adBlock)
            .put("hideNotices", s.hideNotices)
            .put("videoAutoplay", s.videoAutoplay)
            .put("scriptScope", s.scriptScope.name)
            .put("userAgent", s.userAgent.name)
            .put("typingSimulationEnabled", s.typingSimulationEnabled)
            .put(
                "autoTypingGapSpeedMultiplier",
                TypingPlanner.normalizeSpeedMultiplier(s.autoTypingGapSpeedMultiplier),
            )
            .put(
                "autoTypingHesitationSpeedMultiplier",
                TypingPlanner.normalizeSpeedMultiplier(
                    s.autoTypingHesitationSpeedMultiplier,
                ),
            )
            .put(
                "autoScreenshotAfterMotionEnabled",
                s.autoScreenshotAfterMotionEnabled,
            )
            .put(
                "autoScreenshotCheckIntervalSeconds",
                AutoScreenshotAfterMotionPolicy.normalizeIntervalSeconds(
                    s.autoScreenshotCheckIntervalSeconds,
                ),
            )
            .put(
                "autoScreenshotRechecks",
                AutoScreenshotAfterMotionPolicy.normalizeRechecks(
                    s.autoScreenshotRechecks,
                ),
            )
            .put("quickBatchActionEnabled", s.quickBatchActionEnabled)
            .put("privacyMode", s.privacyMode.name)
            .put("actionCheckerEnabled", s.actionCheckerEnabled)
            .put("offerToSavePasswords", s.offerToSavePasswords)
            .put("passwordAutofill", s.passwordAutofill)
        prefs.edit().putString(KEY_SETTINGS, o.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "browser_store"

        private const val KEY_SESSION_TABS = "v1_session_tabs"
        private const val KEY_HISTORY = "v1_history"
        private const val KEY_BOOKMARKS = "v1_bookmarks"
        private const val KEY_SHORTCUTS = "v1_shortcuts"
        private const val LEGACY_KEY_FAVICONS = "v1_favicons"
        private const val MAX_LEGACY_BASE64_CHARS = 45_000
        private const val KEY_DOWNLOADS = "v1_downloads"
        private const val KEY_DOWNLOAD_FOLDER_KIND = "v1_download_folder_kind"
        private const val KEY_DOWNLOAD_FOLDER_URI = "v1_download_folder_uri"
        private const val KEY_DOWNLOAD_FOLDER_LABEL = "v1_download_folder_label"
        private const val KEY_SITE_PERMISSIONS = "v1_site_permissions"
        private const val KEY_SETTINGS = "v1_settings"
        private const val KEY_SUBDOMAIN_OPT_INS = "v1_subdomain_opt_ins"
        private const val KEY_LOGIN_SKIP_KEYS = "v1_login_skip_keys"
        private const val KEY_ORPHAN_INCOGNITO_PROFILES = "v1_orphan_incognito_profiles"
        private const val KEY_ADBLOCK_ALLOWLIST = "v1_adblock_allowlist"
        private const val KEY_DOWNLOAD_GRANT_HOSTS = "v1_download_grant_hosts"
        private const val KEY_DOWNLOAD_GRANT_SUBDOMAINS = "v1_download_grant_subdomains"
        private const val KEY_USER_SCRIPTS = "v1_user_scripts"
        private const val KEY_FILL_GRANT_HOSTS = "v1_fill_grant_hosts"
        private const val KEY_FILL_GRANT_SUBDOMAINS = "v1_fill_grant_subdomains"
        private const val KEY_SEND_GRANT_HOSTS = "v1_send_grant_hosts"
        private const val KEY_SEND_GRANT_SUBDOMAINS = "v1_send_grant_subdomains"
        private const val KEY_POPUP_ALLOW_HOSTS = "v1_popup_allow_hosts"
        private const val KEY_UPLOAD_GRANT_HOSTS = "v1_upload_grant_hosts"
        private const val KEY_UPLOAD_GRANT_SUBDOMAINS = "v1_upload_grant_subdomains"
        private const val KEY_FIELD_FILLING_RULES = "v1_field_filling_rules"
        private const val KEY_STRICT_WHITELIST = "v1_strict_whitelist_hosts"
        private const val KEY_GRANT_TIMESTAMPS = "v1_grant_timestamps"
        private const val KEY_GRANT_MIGRATION_AT = "v1_grant_migration_at"

        private val INCOGNITO_ONCE_KINDS = setOf(
            SitePermissionKind.CAMERA,
            SitePermissionKind.MICROPHONE,
            SitePermissionKind.LOCATION,
        )

        const val HISTORY_CAP = 2000
        const val PROFILE_NORMAL = "normal"
        const val PROFILE_INCOGNITO = "incognito"

        internal fun persistableTabs(tabs: List<PersistedTab>): List<PersistedTab> {
            val kept = tabs.filter { it.mode != TabMode.INCOGNITO }
            val keptIds = kept.map { it.id }.toSet()
            return kept.map { tab ->
                val opener = OpenerPolicy.validOpener(
                    tab.openerTabId, tab.id, keptIds,
                )
                val based = if (opener == tab.openerTabId) {
                    tab
                } else {
                    tab.copy(openerTabId = opener)
                }
                if (based.stateBase64 != null &&
                    based.stateBase64.length >
                    TabStateBounds.MAX_STATE_BYTES.toLong() * 4 / 3 + 8
                ) {
                    based.copy(stateBase64 = null, scrollX = 0, scrollY = 0)
                } else {
                    based
                }
            }
        }

        internal fun mergeHistory(
            existing: List<HistoryEntry>,
            url: String,
            title: String,
            now: Long,
            cap: Int = HISTORY_CAP,
        ): List<HistoryEntry> {
            val newest = existing.firstOrNull()
            val merged = if (newest != null && newest.url == url) {
                val updated = newest.copy(
                    title = if (title.isNotBlank()) title else newest.title,
                    visitedAt = now,
                )
                listOf(updated) + existing.drop(1)
            } else {
                listOf(HistoryEntry(url = url, title = title, visitedAt = now)) + existing
            }
            return merged.take(cap)
        }

        internal fun filterHistory(entries: List<HistoryEntry>, query: String): List<HistoryEntry> {
            val q = query.trim().lowercase()
            if (q.isEmpty()) return entries
            return entries.filter { q in it.url.lowercase() || q in it.title.lowercase() }
        }

        internal fun historyAfterClear(
            entries: List<HistoryEntry>,
            sinceMs: Long,
        ): List<HistoryEntry> =
            if (sinceMs <= 0L) emptyList() else entries.filter { it.visitedAt < sinceMs }

        internal fun upsertBookmark(
            existing: List<BookmarkEntry>,
            url: String,
            title: String,
            now: Long,
        ): List<BookmarkEntry> {
            if (existing.none { it.url == url }) {
                return listOf(BookmarkEntry(url = url, title = title, createdAt = now)) + existing
            }
            return existing.map {
                if (it.url == url && title.isNotBlank()) it.copy(title = title) else it
            }
        }

        internal fun upsertDownloadEntry(
            existing: List<DownloadEntry>,
            entry: DownloadEntry,
        ): List<DownloadEntry> =
            if (existing.none { it.id == entry.id }) {
                listOf(entry) + existing
            } else {
                existing.map { if (it.id == entry.id) entry else it }
            }

        internal fun downloadsAfterClearFinished(
            existing: List<DownloadEntry>,
        ): List<DownloadEntry> =
            existing.filter { it.status == DownloadStatus.RUNNING }

        internal fun normalizeHost(host: String): String =
            host.trim().lowercase().trimEnd('.')

        internal fun permissionsAfterRevoke(
            existing: List<SitePermissionEntry>,
            host: String,
            kind: SitePermissionKind,
            profile: String,
        ): List<SitePermissionEntry> {
            val h = normalizeHost(host)
            val p = normalizeProfile(profile)
            return existing.filterNot {
                normalizeHost(it.host) == h && it.kind == kind &&
                    normalizeProfile(it.profile) == p
            }
        }

        internal fun normalizeProfile(profile: String): String =
            profile.trim().lowercase().ifBlank { PROFILE_NORMAL }

        internal fun upsertPermission(
            existing: List<SitePermissionEntry>,
            entry: SitePermissionEntry,
        ): List<SitePermissionEntry> {
            val normalized = entry.copy(
                host = normalizeHost(entry.host),
                profile = normalizeProfile(entry.profile),
            )
            val kept = existing.filterNot {
                it.host == normalized.host &&
                    it.kind == normalized.kind &&
                    it.profile == normalized.profile
            }
            return kept + normalized
        }
    }
}
