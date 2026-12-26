package com.example.byokchat.browser

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * On-device persistence for the browser: session tabs, history, bookmarks,
 * downloads list, per-site permissions, settings, and a few small key sets.
 *
 * Everything lives in one SharedPreferences file ("browser_store") as JSON
 * strings under versioned keys ("v1_..."), so a future format change can
 * migrate by reading the old keys and writing new ones.
 *
 * Rules that matter:
 * - Incognito tabs are NEVER persisted. [saveSessionTabs] filters them out
 *   defensively, and [loadSessionTabs] filters again in case bad data was
 *   written by an older build.
 * - Parsing is defensive: a corrupt value or entry is skipped, never a crash.
 * - All writes use apply() (async disk write, immediate in-memory update).
 * - Read-modify-write cycles are synchronized, so concurrent callers cannot
 *   lose each other's updates.
 *
 * This store only owns the data above. Cookies, cache, and downloaded files
 * live in WebView / on disk and are cleared by the caller, not here.
 */
class BrowserStore(context: Context) : UserScriptStore {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val lock = Any()

    init {
        synchronized(lock) {
            // First run of the expiry version: grants saved
            // before grantedAt existed count their 90 days from
            // now. Persisted once, never moved afterwards.
            if (prefs.getLong(KEY_GRANT_MIGRATION_AT, 0L) <= 0L) {
                prefs.edit()
                    .putLong(KEY_GRANT_MIGRATION_AT, System.currentTimeMillis())
                    .apply()
            }
            // Incognito camera/microphone/location decisions are
            // allow-once only and are never stored; drop any an
            // older version saved.
            val kept = readPermissions().filterNot {
                it.profile == PROFILE_INCOGNITO &&
                    it.kind in INCOGNITO_ONCE_KINDS
            }
            if (kept.size != readPermissions().size) writePermissions(kept)
        }
    }

    // ------------------------------------------------------------------ tabs

    /** Persisted session tabs, in tab order. Incognito tabs are never returned. */
    fun loadSessionTabs(): List<PersistedTab> = synchronized(lock) {
        readTabs().sortedBy { it.order }
    }

    /** Saves the session. Incognito tabs are dropped, whatever the caller passes. */
    fun saveSessionTabs(tabs: List<PersistedTab>) {
        synchronized(lock) { writeTabs(persistableTabs(tabs)) }
    }

    // --------------------------------------------------------------- history

    /**
     * Records a visit. History is newest first. Visiting the same URL as the
     * newest entry updates that entry's time (and title, when a non-blank
     * title is given) instead of adding a duplicate row. Capped at
     * [HISTORY_CAP] entries; the oldest fall off.
     */
    fun addHistory(url: String, title: String) {
        if (url.isBlank()) return
        synchronized(lock) {
            writeHistory(mergeHistory(readHistory(), url, title, System.currentTimeMillis()))
        }
    }

    /** Full history, newest first. */
    fun history(): List<HistoryEntry> = synchronized(lock) { readHistory() }

    /** Case-insensitive substring search over URL and title. Blank query = all. */
    fun searchHistory(q: String): List<HistoryEntry> = synchronized(lock) {
        filterHistory(readHistory(), q)
    }

    /** Deletes the one entry matching both [url] and [visitedAt]. */
    fun deleteHistory(url: String, visitedAt: Long) {
        synchronized(lock) {
            writeHistory(readHistory().filterNot { it.url == url && it.visitedAt == visitedAt })
        }
    }

    /** Clears entries visited at or after [sinceMs]. 0 (or negative) = everything. */
    fun clearHistory(sinceMs: Long) {
        synchronized(lock) { writeHistory(historyAfterClear(readHistory(), sinceMs)) }
    }

    /** Clears history for [hosts] only (www/bare pair). */
    fun deleteHistoryForHosts(hosts: Collection<String>) {
        if (hosts.isEmpty()) return
        synchronized(lock) {
            writeHistory(
                SiteDataPolicy.historyAfterClearingHosts(readHistory(), hosts),
            )
        }
    }

    // ------------------------------------------------------------- bookmarks

    /** Bookmarks, newest first. */
    fun bookmarks(): List<BookmarkEntry> = synchronized(lock) { readBookmarks() }

    /**
     * Adds a bookmark. If the URL is already bookmarked, its title is updated
     * (when non-blank) and no duplicate is created.
     */
    fun addBookmark(url: String, title: String) {
        if (url.isBlank()) return
        synchronized(lock) {
            writeBookmarks(upsertBookmark(readBookmarks(), url, title, System.currentTimeMillis()))
        }
    }

    fun removeBookmark(url: String) {
        synchronized(lock) { writeBookmarks(readBookmarks().filterNot { it.url == url }) }
    }

    /** Renames a bookmark. The new title is stored exactly as given. */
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


    // ------------------------------------------------------------- shortcuts

    /** Shortcuts in the user's own order. */
    fun shortcuts(): List<ShortcutEntry> = synchronized(lock) { readShortcuts() }

    /**
     * Adds a shortcut. A URL that already has one updates that
     * shortcut's name in place — never a duplicate.
     */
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

    /** Move a shortcut one step earlier (-1) or later (+1). */
    fun moveShortcut(id: String, delta: Int) {
        synchronized(lock) { writeShortcuts(Shortcuts.move(readShortcuts(), id, delta)) }
    }

    fun shortcutForUrl(url: String): ShortcutEntry? = synchronized(lock) {
        Shortcuts.byUrl(readShortcuts(), url)
    }

    // -------------------------------------------------------------- favicons

    fun faviconForUrl(url: String): FaviconEntry? = synchronized(lock) {
        FaviconCache.forUrl(readFavicons(), url)
    }

    /** Saves/refreshes one host's icon (normal tabs only; caller checks). */
    fun saveFavicon(host: String, pngBase64: String) {
        synchronized(lock) {
            writeFavicons(
                FaviconCache.upsert(
                    readFavicons(), host, pngBase64,
                    System.currentTimeMillis(),
                ),
            )
        }
    }

    fun deleteFaviconsForHosts(hosts: Collection<String>) {
        if (hosts.isEmpty()) return
        synchronized(lock) {
            writeFavicons(FaviconCache.withoutHosts(readFavicons(), hosts))
        }
    }

    fun clearFavicons() {
        synchronized(lock) { writeFavicons(emptyList()) }
    }

    // ------------------------------------------------------------- downloads

    /** Download records, newest first. This is the list only, not the files. */
    fun downloads(): List<DownloadEntry> = synchronized(lock) { readDownloads() }

    /** Inserts a download, or replaces the existing record with the same id. */
    fun upsertDownload(e: DownloadEntry) {
        synchronized(lock) { writeDownloads(upsertDownloadEntry(readDownloads(), e)) }
    }

    /** Removes the record. Deleting the downloaded file is the caller's job. */
    fun removeDownload(id: String) {
        synchronized(lock) { writeDownloads(readDownloads().filterNot { it.id == id }) }
    }

    /**
     * Removes every finished record (done, failed, cancelled),
     * keeping downloads still running. Records only — the files
     * stay where they were saved.
     */
    fun clearFinishedDownloads() {
        synchronized(lock) { writeDownloads(downloadsAfterClearFinished(readDownloads())) }
    }

    /**
     * One owner's download folder, or null when never chosen —
     * that owner's first download asks; cancelling stores
     * nothing. The user's keys are the original shared-folder
     * keys, so the old shared choice becomes the user's folder.
     */
    fun downloadFolder(owner: DownloadOwner = DownloadOwner.USER): DownloadFolder? =
        synchronized(lock) {
            val prefix = if (owner == DownloadOwner.AGENT) "agent_" else ""
            val kind = prefs.getString(prefix + KEY_DOWNLOAD_FOLDER_KIND, null)
                ?: return null
            val parsed = runCatching { DownloadFolderKind.valueOf(kind) }.getOrNull()
                ?: return null
            DownloadFolder(
                kind = parsed,
                treeUri = prefs.getString(prefix + KEY_DOWNLOAD_FOLDER_URI, "") ?: "",
                label = prefs.getString(prefix + KEY_DOWNLOAD_FOLDER_LABEL, "Downloads")
                    ?: "Downloads",
            )
        }

    fun setDownloadFolder(folder: DownloadFolder, owner: DownloadOwner = DownloadOwner.USER) {
        synchronized(lock) {
            val prefix = if (owner == DownloadOwner.AGENT) "agent_" else ""
            prefs.edit()
                .putString(prefix + KEY_DOWNLOAD_FOLDER_KIND, folder.kind.name)
                .putString(prefix + KEY_DOWNLOAD_FOLDER_URI, folder.treeUri)
                .putString(prefix + KEY_DOWNLOAD_FOLDER_LABEL, folder.label)
                .apply()
        }
    }

    // ------------------------------------------------------- site permissions

    /**
     * Saved decisions still in force: an allowed decision past
     * its 90 days is gone from the list (the site is asked
     * again), and a legacy entry reports the migration time as
     * its approval time so the expiry date shown is real.
     */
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

    /** Stores a permission decision, replacing any previous one for the same
     *  host + kind + profile. Host is normalized (lowercase, no trailing dot). */
    fun setSitePermission(e: SitePermissionEntry) {
        synchronized(lock) { writePermissions(upsertPermission(readPermissions(), e)) }
    }

    /** The stored decision, or null when the user has never been asked. */
    fun sitePermission(host: String, kind: SitePermissionKind, profile: String): Boolean? =
        synchronized(lock) {
            val h = normalizeHost(host)
            val p = normalizeProfile(profile)
            val entry = readPermissions()
                .firstOrNull { it.host == h && it.kind == kind && it.profile == p }
                ?: return null
            // An expired Always allow counts as never asked.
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

    /** Revokes ONE saved decision (host + kind + profile); every
     *  other site and kind keeps its decision. The site is asked
     *  again next time it needs that permission. */
    fun removeSitePermission(host: String, kind: SitePermissionKind, profile: String) {
        synchronized(lock) {
            writePermissions(
                permissionsAfterRevoke(readPermissions(), host, kind, profile),
            )
        }
    }

    /** Clears permissions for one profile, or all of them when [profile] is null. */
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

    // -------------------------------------------------------------- settings

    fun settings(): BrowserSettings = synchronized(lock) { readSettings() }

    fun saveSettings(s: BrowserSettings) {
        synchronized(lock) { writeSettings(s) }
    }

    // --------------------------------------------------- subdomain opt-ins

    /** Hosts where the user allowed AI access to subdomains too (bare hosts). */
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

    // --------------------------------------------------- download grants

    /** Hosts where the user always allows agent downloads (exact, www/bare). */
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

    /** Roots where the user always allows agent downloads incl. subdomains. */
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

    // ------------------------------------------------------ fill grants

    /** Hosts where the user always allows filling ordinary fields. */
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

    /** Roots where ordinary-field fill is always allowed incl. subdomains. */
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

    // ------------------------------------------------------ send grants

    /** Hosts where the user always allows sending/submitting. */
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

    /** Roots where sending/submitting is always allowed incl. subdomains. */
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

    // ------------------------------------------------- pop-up allowlist

    /** Sites always allowed to open pop-ups (www/bare pair stored). */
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

    // --------------------------------------------------- ad-block allowlist

    /** Sites where the user turned ad blocking off (bare hosts). */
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

    // ---------------------------------------------- orphan incognito profiles

    /**
     * Names of incognito WebView profiles left behind by a crash or kill, so
     * the next start can delete their on-disk data. Incognito tab state itself
     * is never stored; only these profile names are.
     */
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

    // ------------------------------------------------------- user scripts

    /** Saved user scripts, in creation order. */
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

    // ------------------------------------------- grant expiry (90 days)

    /** When this version first ran; legacy grants count from here. */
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

    /** Record (or renew) approval of [hosts] under [kind], from now. */
    fun recordGrant(kind: GrantKind, hosts: Collection<String>) {
        if (hosts.isEmpty()) return
        synchronized(lock) {
            val map = readGrantTimestamps()
            val now = System.currentTimeMillis()
            hosts.forEach { map[grantKey(kind, it)] = now }
            writeGrantTimestamps(map)
        }
    }

    /** Forget approval times for [hosts] under [kind] (revoked). */
    fun removeGrant(kind: GrantKind, hosts: Collection<String>) {
        if (hosts.isEmpty()) return
        synchronized(lock) {
            val map = readGrantTimestamps()
            hosts.forEach { map.remove(grantKey(kind, it)) }
            writeGrantTimestamps(map)
        }
    }

    /** Grants of [kind] among [hosts] still inside their 90 days. */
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

    /** Hosts of [kind] still approved (expired ones ask again). */
    fun activeGrantHosts(kind: GrantKind, hosts: Set<String>): Set<String> =
        grantEntries(kind, hosts).map { it.host }.toSet()

    // --------------------------------------------- Strict whitelist

    /** Sites that run with Normal rules while Strict mode is on. */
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

    // --------------------------------------------------------------- clearing

    /**
     * Clears browsing data this store owns, per the flags. [cookiesNote] is
     * accepted so the clear-data UI can pass its full selection through one
     * call; cookies themselves live in WebView's CookieManager and must be
     * cleared by the caller — this store holds no cookie data.
     */
    fun clearBrowsingData(history: Boolean, cookiesNote: Boolean = false) {
        synchronized(lock) {
            if (history) writeHistory(emptyList())
            // cookiesNote: nothing to clear here, see KDoc above.
        }
    }

    /** Clears ONLY the downloads list (records, not files). History
     *  and bookmarks are kept (B04). */
    fun clearDownloadsList() {
        synchronized(lock) { writeDownloads(emptyList()) }
    }

    // ------------------------------------------------------------ raw access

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

    // -------------------------------------------------------- tabs JSON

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
                    // Corrupt/oversized stored state is dropped
                    // here; the tab then loads its URL fresh.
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
        // Defensive: incognito must never come back from disk.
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

    // ----------------------------------------------------- history JSON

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

    // --------------------------------------------------- bookmarks JSON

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


    // --------------------------------------------------- shortcuts JSON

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

    private fun readFavicons(): List<FaviconEntry> {
        val array = readArray(KEY_FAVICONS)
        val result = mutableListOf<FaviconEntry>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val host = o.optString("host")
            val data = o.optString("png")
            if (host.isBlank() || data.isBlank() ||
                data.length > FaviconCache.MAX_BASE64_CHARS
            ) {
                continue
            }
            if (result.any { it.host == host }) continue
            result.add(FaviconEntry(host, data, o.optLong("updatedAt", 0L)))
        }
        return result.take(FaviconCache.CAP)
    }

    private fun writeFavicons(entries: List<FaviconEntry>) {
        val array = JSONArray()
        for (entry in entries) {
            array.put(
                JSONObject()
                    .put("host", entry.host)
                    .put("png", entry.pngBase64)
                    .put("updatedAt", entry.updatedAt),
            )
        }
        writeArray(KEY_FAVICONS, array)
    }

    // --------------------------------------------------- downloads JSON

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

    // ------------------------------------------------- permissions JSON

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

    // ---------------------------------------------------- settings JSON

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
            // Legacy single speed migrates to gap speed; hesitation starts at x1.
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

        // Versioned keys: bump the prefix if a format ever changes shape.
        private const val KEY_SESSION_TABS = "v1_session_tabs"
        private const val KEY_HISTORY = "v1_history"
        private const val KEY_BOOKMARKS = "v1_bookmarks"
        private const val KEY_SHORTCUTS = "v1_shortcuts"
        private const val KEY_FAVICONS = "v1_favicons"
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

        /** Kinds that are allow-once only inside incognito. */
        private val INCOGNITO_ONCE_KINDS = setOf(
            SitePermissionKind.CAMERA,
            SitePermissionKind.MICROPHONE,
            SitePermissionKind.LOCATION,
        )

        const val HISTORY_CAP = 2000
        const val PROFILE_NORMAL = "normal"
        const val PROFILE_INCOGNITO = "incognito"

        // ------------------------------------------------ pure list logic
        // Kept free of Android/org.json so unit tests can cover it on the JVM.

        /**
         * Tabs that may be written to disk: everything except
         * incognito. Saved history state is kept only when it
         * decodes within the bound — corrupt or oversized state
         * from an older build never reaches disk again.
         */
        internal fun persistableTabs(tabs: List<PersistedTab>): List<PersistedTab> {
            // Length check only here: this runs on every persist,
            // and full decode validation happens once at read.
            val kept = tabs.filter { it.mode != TabMode.INCOGNITO }
            val keptIds = kept.map { it.id }.toSet()
            return kept.map { tab ->
                // An opener that is not itself persisted (closed,
                // or incognito) must not reach disk: the child
                // becomes a root tab instead.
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

        /**
         * New history after a visit, newest first. A repeat of the newest URL
         * updates that entry in place (time always, title when non-blank);
         * any other visit is prepended. Result is capped at [cap].
         */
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

        /** Case-insensitive substring match on URL or title. Blank = all. */
        internal fun filterHistory(entries: List<HistoryEntry>, query: String): List<HistoryEntry> {
            val q = query.trim().lowercase()
            if (q.isEmpty()) return entries
            return entries.filter { q in it.url.lowercase() || q in it.title.lowercase() }
        }

        /** Entries left after clearing everything visited at/after [sinceMs];
         *  sinceMs <= 0 clears all. */
        internal fun historyAfterClear(
            entries: List<HistoryEntry>,
            sinceMs: Long,
        ): List<HistoryEntry> =
            if (sinceMs <= 0L) emptyList() else entries.filter { it.visitedAt < sinceMs }

        /**
         * New bookmarks after adding [url], newest first. An existing bookmark
         * for the URL keeps its position and creation time; only a non-blank
         * title overwrites the old one.
         */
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

        /** Inserts [entry] at the front, or replaces the record with its id
         *  in place so progress updates do not reshuffle the list. */
        internal fun upsertDownloadEntry(
            existing: List<DownloadEntry>,
            entry: DownloadEntry,
        ): List<DownloadEntry> =
            if (existing.none { it.id == entry.id }) {
                listOf(entry) + existing
            } else {
                existing.map { if (it.id == entry.id) entry else it }
            }

        /** Records left after "Clear finished": only running downloads. */
        internal fun downloadsAfterClearFinished(
            existing: List<DownloadEntry>,
        ): List<DownloadEntry> =
            existing.filter { it.status == DownloadStatus.RUNNING }

        /** Hosts are stored exact (www kept), just lowercased, trimmed, and
         *  without a trailing dot, so lookups match however the caller cased it. */
        internal fun normalizeHost(host: String): String =
            host.trim().lowercase().trimEnd('.')

        /** Permissions left after revoking one host + kind + profile. */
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

        /** Stores [entry] (normalized), replacing any decision for the same
         *  host + kind + profile. Other profiles are untouched. */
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
