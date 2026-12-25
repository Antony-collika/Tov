package com.example.byokchat.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Chuẩn hóa host dùng cho vault + allowlist (11/12/2026, web-session MVP,
 * brief §5 layer 1 + layer 5): lowercase, bỏ scheme, bỏ dấu chấm cuối.
 * Port (nếu có) được GIỮ NGUYÊN — example.com:8443 là origin khác
 * example.com nên không được gộp chung. So khớp LUÔN exact-host, không
 * suffix matching: "evil-example.com" không bao giờ khớp "example.com".
 */
fun normalizeBrowserHost(raw: String): String {
    var host = raw.trim().lowercase()
    if (host.startsWith("https://")) host = host.removePrefix("https://")
    if (host.startsWith("http://")) host = host.removePrefix("http://")
    host = host.substringBefore('/') // bỏ path/query còn sót
    host = host.trimEnd('.')
    return host
}

/**
 * Kiểm tra host có giống một host đã duyệt tới mức đáng ngờ không
 * (11/12/2026, web-session MVP, brief §5 layer 5 — cảnh báo lookalike
 * trước khi duyệt/fill): cờ khi
 * - chỉ khác 1 ký tự (Levenshtein <= 1), ví dụ "examp1e.com" (nhờ
 *   gập confusable 1->l, 0->o, rn->m, vv->w nên vẫn bắt được),
 * - thêm/bớt dấu gạch ngang, ví dụ "example-com.com".
 * Host trùng khớp exact hoặc là subdomain hợp lệ thì KHÔNG cờ.
 * Chỉ là cảnh báo — hàm này không chặn gì, người quyết vẫn là user.
 */
fun isLookalikeHost(host: String, approvedHosts: Set<String>): Boolean {
    val norm = normalizeBrowserHost(host)
    if (norm.isBlank() || norm.length < 4) return false
    for (approvedRaw in approvedHosts) {
        val approved = normalizeBrowserHost(approvedRaw)
        if (approved.isBlank() || norm == approved) continue
        // Subdomain / domain cha hợp lệ, không phải giả mạo.
        if (norm.endsWith(".$approved") || approved.endsWith(".$norm")) continue
        if (isLookalikePair(norm, approved)) return true
    }
    return false
}

private fun isLookalikePair(a: String, b: String): Boolean {
    if (levenshtein(a, b) <= 1) return true
    // Gập confusable ASCII rồi so lại: rn->m, vv->w, 0->o, 1->l.
    val foldedA = foldConfusables(a)
    val foldedB = foldConfusables(b)
    if (foldedA != a || foldedB != b) {
        if (foldedA == foldedB || levenshtein(foldedA, foldedB) <= 1) return true
    }
    // Bỏ hết gạch ngang rồi so lại: thêm/bớt hyphen.
    val bareA = a.replace("-", "")
    val bareB = b.replace("-", "")
    if (bareA != a || bareB != b) {
        if (bareA == bareB || levenshtein(bareA, bareB) <= 1) return true
    }
    return false
}

/** Gập các cặp ký tự dễ nhầm về một dạng: "rn"->"m", "vv"->"w", "0"->"o", "1"->"l". */
fun foldConfusables(host: String): String =
    host.replace("rn", "m").replace("vv", "w").replace('0', 'o').replace('1', 'l')

/** Khoảng cách Levenshtein thuần (không phụ thuộc Android, test được trên JVM). */
fun levenshtein(a: String, b: String): Int {
    if (a == b) return 0
    if (a.isEmpty()) return b.length
    if (b.isEmpty()) return a.length
    var prev = IntArray(b.length + 1) { it }
    var curr = IntArray(b.length + 1)
    for (i in 1..a.length) {
        curr[0] = i
        for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            curr[j] = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
        }
        val tmp = prev
        prev = curr
        curr = tmp
    }
    return prev[b.length]
}

/**
 * Một tài khoản web đã lưu. toString() KHÔNG bao giờ lộ mật khẩu —
 * log/debug chỉ thấy "***" (brief §5 layer 1: mật khẩu không bao giờ
 * xuất hiện trong log).
 */
data class BrowserLogin(
    val host: String,
    val username: String,
    val password: String,
) {
    override fun toString(): String =
        "BrowserLogin(host=$host, username=$username, password=***)"
}

/** Backend lưu trữ của vault — tách riêng để unit test dùng fake trên JVM. */
interface BrowserVaultStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
    fun keys(): Set<String>
}

/** Backend thật: EncryptedSharedPreferences, cùng scheme với SettingsRepository. */
class EncryptedBrowserVaultStore(context: Context) : BrowserVaultStore {
    private val prefs: SharedPreferences = createVaultPrefs(context.applicationContext)

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    override fun keys(): Set<String> = prefs.all.keys

    companion object {
        /**
         * Cùng pattern với SettingsRepository.createSecurePrefs: AES256_SIV
         * cho key, AES256_GCM cho value, khóa master trong Keystore. Kho
         * hỏng (hiếm, thường do khôi phục máy) thì xóa và tạo lại để app
         * không treo — mật khẩu vault đã lưu sẽ mất theo (chấp nhận được,
         * user nhập lại).
         */
        fun createVaultPrefs(ctx: Context): SharedPreferences {
            fun build(): SharedPreferences {
                return EncryptedSharedPreferences.create(
                    "browser_vault",
                    "browser_vault_master_key",
                    ctx,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                )
            }
            return try {
                build()
            } catch (e: Exception) {
                ctx.deleteSharedPreferences("browser_vault")
                build()
            }
        }
    }
}

@Serializable
private data class StoredLogin(val username: String, val password: String)

@Serializable
private data class StoredLogins(val accounts: List<StoredLogin> = emptyList())

data class BrowserPasswordSite(
    val host: String,
    val usernames: List<String>,
)

class BrowserVault(private val store: BrowserVaultStore) {
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    fun saveLogin(host: String, username: String, password: String) {
        val norm = normalizeBrowserHost(host)
        if (norm.isBlank() || password.isEmpty()) return
        val accounts = readAccounts(norm).toMutableList()
        val index = accounts.indexOfFirst { it.username == username }
        if (index >= 0) {
            accounts[index] = StoredLogin(username, password)
        } else {
            accounts += StoredLogin(username, password)
        }
        writeAccounts(norm, accounts)
    }

    @Synchronized
    fun getLogins(host: String): List<BrowserLogin> {
        val norm = normalizeBrowserHost(host)
        if (norm.isBlank()) return emptyList()
        return readAccounts(norm).map {
            BrowserLogin(host = norm, username = it.username, password = it.password)
        }
    }

    @Synchronized
    fun getLogin(host: String, username: String): BrowserLogin? =
        getLogins(host).firstOrNull { it.username == username }

    @Synchronized
    fun usernames(host: String): List<String> =
        getLogins(host).map { it.username }

    @Synchronized
    fun deleteLogin(host: String, username: String) {
        val norm = normalizeBrowserHost(host)
        if (norm.isBlank()) return
        val remaining = readAccounts(norm).filterNot { it.username == username }
        if (remaining.isEmpty()) {
            store.remove(keyFor(norm))
        } else {
            writeAccounts(norm, remaining)
        }
    }

    @Synchronized
    fun deleteSite(host: String) {
        val norm = normalizeBrowserHost(host)
        if (norm.isBlank()) return
        store.remove(keyFor(norm))
    }

    @Synchronized
    fun listHosts(): List<String> =
        store.keys().filter { it.startsWith(KEY_PREFIX) }
            .map { it.removePrefix(KEY_PREFIX) }
            .filter { readAccounts(it).isNotEmpty() }
            .sorted()

    @Synchronized
    fun listSites(): List<BrowserPasswordSite> =
        listHosts().map { BrowserPasswordSite(it, usernames(it)) }

    @Synchronized
    fun isNeverSave(host: String): Boolean {
        val norm = normalizeBrowserHost(host)
        return norm.isNotBlank() && store.getString(neverKeyFor(norm)) != null
    }

    @Synchronized
    fun setNeverSave(host: String, never: Boolean) {
        val norm = normalizeBrowserHost(host)
        if (norm.isBlank()) return
        if (never) {
            store.putString(neverKeyFor(norm), "1")
        } else {
            store.remove(neverKeyFor(norm))
        }
    }

    @Synchronized
    fun neverSaveHosts(): List<String> =
        store.keys().filter { it.startsWith(NEVER_PREFIX) }
            .map { it.removePrefix(NEVER_PREFIX) }
            .sorted()

    private fun readAccounts(normalizedHost: String): List<StoredLogin> {
        val raw = store.getString(keyFor(normalizedHost)) ?: return emptyList()
        val current = runCatching {
            json.decodeFromString(StoredLogins.serializer(), raw)
        }.getOrNull()
        if (current != null && current.accounts.isNotEmpty()) {
            return current.accounts.distinctBy { it.username }
        }
        val legacy = runCatching {
            json.decodeFromString(StoredLogin.serializer(), raw)
        }.getOrNull() ?: return emptyList()
        return listOf(legacy)
    }

    private fun writeAccounts(normalizedHost: String, accounts: List<StoredLogin>) {
        store.putString(
            keyFor(normalizedHost),
            json.encodeToString(StoredLogins.serializer(), StoredLogins(accounts)),
        )
    }

    companion object {
        private const val KEY_PREFIX = "login_"
        private const val NEVER_PREFIX = "never_save_"

        private fun keyFor(normalizedHost: String): String = KEY_PREFIX + normalizedHost

        private fun neverKeyFor(normalizedHost: String): String =
            NEVER_PREFIX + normalizedHost

        fun create(context: Context): BrowserVault =
            BrowserVault(EncryptedBrowserVaultStore(context))
    }
}
