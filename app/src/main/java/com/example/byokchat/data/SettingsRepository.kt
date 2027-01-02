package com.example.byokchat.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import com.example.byokchat.ai.MetadataParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray

enum class ThemeMode(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark"), OCEAN("Ocean"), FOREST("Forest"), EMBER("Ember") }

const val MAX_TOOL_ROUNDS_DEFAULT = 12
const val MIN_TOOL_ROUNDS = 1
const val MAX_TOOL_ROUNDS_LIMIT = 50

fun clampMaxToolRounds(rounds: Int): Int = rounds.coerceIn(MIN_TOOL_ROUNDS, MAX_TOOL_ROUNDS_LIMIT)

const val MAX_CONSECUTIVE_TOOL_ERRORS_DEFAULT = 3
const val MIN_CONSECUTIVE_TOOL_ERRORS = 1
const val MAX_CONSECUTIVE_TOOL_ERRORS_LIMIT = 10

fun clampMaxConsecutiveToolErrors(errors: Int): Int =
    errors.coerceIn(MIN_CONSECUTIVE_TOOL_ERRORS, MAX_CONSECUTIVE_TOOL_ERRORS_LIMIT)

const val MAX_TOOL_ROUND_TIMEOUT_DEFAULT = 3
const val MIN_TOOL_ROUND_TIMEOUT_MINUTES = 1

fun clampMaxToolRoundTimeoutMinutes(minutes: Int): Int =
    minutes.coerceAtLeast(MIN_TOOL_ROUND_TIMEOUT_MINUTES)

const val MAX_TEXT_FILE_SIZE_DEFAULT = 100 * 1024
const val MIN_TEXT_FILE_SIZE_BYTES = 1
const val MAX_TEXT_FILE_SIZE_LIMIT = 2 * 1024 * 1024

fun clampMaxTextFileSizeBytes(bytes: Int): Int =
    bytes.coerceIn(MIN_TEXT_FILE_SIZE_BYTES, MAX_TEXT_FILE_SIZE_LIMIT)

fun normalizeWriteSubfolder(raw: String): String =
    raw.trim().replace('\\', '/').trim('/').replace(Regex("/+"), "/")

private const val HISTORY_EDITING_ENABLED_KEY = "history_editing_enabled"

class SettingsRepository(context: Context) {
    private val appContext = context.applicationContext
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val listSer = ListSerializer(ProviderConfig.serializer())

    private val secure: SharedPreferences by lazy { createSecurePrefs(appContext) }
    private val plain: SharedPreferences = appContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _providers = MutableStateFlow<List<ProviderConfig>>(emptyList())
    val providers: StateFlow<List<ProviderConfig>> = _providers.asStateFlow()

    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private val _theme = MutableStateFlow(
        runCatching { ThemeMode.valueOf(plain.getString("theme", "LIGHT")!!) }.getOrDefault(ThemeMode.LIGHT)
    )
    val themeMode: StateFlow<ThemeMode> = _theme.asStateFlow()

    private val _defaultPrompt = MutableStateFlow(plain.getString("default_prompt", "") ?: "")
    val defaultSystemPrompt: StateFlow<String> = _defaultPrompt.asStateFlow()

    private val _activeProviderId = MutableStateFlow(plain.getString("active_provider", null))
    val activeProviderId: StateFlow<String?> = _activeProviderId.asStateFlow()

    private val _currentModelProviderId = MutableStateFlow(plain.getString("current_model_provider", null))
    val currentModelProviderId: StateFlow<String?> = _currentModelProviderId.asStateFlow()

    private val _currentModel = MutableStateFlow(plain.getString("current_model", null))
    val currentModel: StateFlow<String?> = _currentModel.asStateFlow()

    fun setCurrentModel(providerId: String?, model: String?) {
        _currentModelProviderId.value = providerId
        _currentModel.value = model
        plain.edit().putString("current_model_provider", providerId).putString("current_model", model).apply()
        if (plain.getString("metadata_json", null) == null) {
            _metadata.value = MetadataParams.defaultFor(provider(providerId)?.type)
        }
    }

    fun currentModelProvider(): ProviderConfig? = currentModelProviderId.value?.let { provider(it) }

    private val _keyboardHeightPx = MutableStateFlow(plain.getInt("keyboard_height_px", 0))
    val keyboardHeightPx: StateFlow<Int> = _keyboardHeightPx.asStateFlow()

    fun setKeyboardHeightPx(px: Int) {
        if (px <= 0 || _keyboardHeightPx.value == px) return
        _keyboardHeightPx.value = px
        plain.edit().putInt("keyboard_height_px", px).apply()
    }

    private val _playgroundUris = MutableStateFlow(loadPlaygroundUris())
    val playgroundUris: StateFlow<List<String>> = _playgroundUris.asStateFlow()

    private fun loadPlaygroundUris(): List<String> = runCatching {
        plain.getString("playground_uris", null)?.let {
            json.decodeFromString(ListSerializer(String.serializer()), it)
        }
    }.getOrNull() ?: emptyList()

    fun setPlaygroundUris(uris: List<String>) {
        _playgroundUris.value = uris
        plain.edit().putString("playground_uris", json.encodeToString(ListSerializer(String.serializer()), uris)).apply()
    }

    private val _sessionStorageUri = MutableStateFlow(plain.getString("session_storage_uri", null))
    val sessionStorageUri: StateFlow<String?> = _sessionStorageUri.asStateFlow()

    fun setSessionStorageUri(uri: String?) {
        _sessionStorageUri.value = uri
        plain.edit().putString("session_storage_uri", uri).apply()
    }

    private val _allowedWriteSubfolder = MutableStateFlow(
        normalizeWriteSubfolder(plain.getString("allowed_write_subfolder", "") ?: ""),
    )
    val allowedWriteSubfolder: StateFlow<String> = _allowedWriteSubfolder.asStateFlow()

    fun setAllowedWriteSubfolder(subfolder: String) {
        val normalized = normalizeWriteSubfolder(subfolder)
        _allowedWriteSubfolder.value = normalized
        plain.edit().putString("allowed_write_subfolder", normalized).apply()
    }

    private val _searchProvider = MutableStateFlow(plain.getString("search_provider", "BRAVE") ?: "BRAVE")
    val searchProvider: StateFlow<String> = _searchProvider.asStateFlow()

    fun setSearchProvider(p: String) {
        ensureSecureLoaded()
        val old = _searchProvider.value
        if (old != p) {
            if (old in searchKeys) {
                searchKeys[old] = _searchKey.value
                secure.edit().putString("search_key_${old.lowercase()}", _searchKey.value).apply()
            }
            _searchProvider.value = p
            plain.edit().putString("search_provider", p).apply()
            _searchKey.value = searchKeys[p] ?: ""
        }
    }

    private val searchKeys = mutableMapOf<String, String>()

    private val _searchKey = MutableStateFlow("")
    val searchApiKey: StateFlow<String> = _searchKey.asStateFlow()

    fun setSearchApiKey(k: String) {
        ensureSecureLoaded()
        val provider = _searchProvider.value
        if (provider in searchKeys) {
            searchKeys[provider] = k
            secure.edit().putString("search_key_${provider.lowercase()}", k).apply()
            _searchKey.value = k
        }
    }

    fun searchKeysSnapshot(): Map<String, String> {
        ensureSecureLoaded()
        return searchKeys.toMap()
    }

    fun setSearchKeyForEngine(engine: String, key: String) {
        ensureSecureLoaded()
        if (engine !in searchKeys) return
        searchKeys[engine] = key
        secure.edit().putString("search_key_${engine.lowercase()}", key).apply()
        if (_searchProvider.value == engine) _searchKey.value = key
    }

    private val _youtubeKey = MutableStateFlow("")
    val youtubeApiKey: StateFlow<String> = _youtubeKey.asStateFlow()

    fun setYoutubeApiKey(k: String) {
        ensureSecureLoaded()
        _youtubeKey.value = k
        secure.edit().putString("youtube_key", k).apply()
    }

    private val _onboardingDone = MutableStateFlow(plain.getBoolean("onboarding_done", false))
    val onboardingDone: StateFlow<Boolean> = _onboardingDone.asStateFlow()

    fun setOnboardingDone(done: Boolean) {
        _onboardingDone.value = done
        plain.edit().putBoolean("onboarding_done", done).apply()
    }

    private val _notifPermissionAsked = MutableStateFlow(plain.getBoolean("notif_permission_asked", false))
    val notifPermissionAsked: StateFlow<Boolean> = _notifPermissionAsked.asStateFlow()

    fun setNotifPermissionAsked(asked: Boolean) {
        _notifPermissionAsked.value = asked
        plain.edit().putBoolean("notif_permission_asked", asked).apply()
    }

    private val _historyEditingEnabled = MutableStateFlow(
        plain.getBoolean(HISTORY_EDITING_ENABLED_KEY, false)
    )
    val historyEditingEnabled: StateFlow<Boolean> = _historyEditingEnabled.asStateFlow()

    fun setHistoryEditingEnabled(enabled: Boolean) {
        synchronized(this) {
            _historyEditingEnabled.value = enabled
            plain.edit().putBoolean(HISTORY_EDITING_ENABLED_KEY, enabled).apply()
        }
    }

    private val _browserFabOnLeft = MutableStateFlow(plain.getBoolean("browser_fab_on_left", false))
    val browserFabOnLeft: StateFlow<Boolean> = _browserFabOnLeft.asStateFlow()

    private val _browserFabYFraction = MutableStateFlow(
        plain.getFloat("browser_fab_y_fraction", -1f)
            .let { if (it < 0f) -1f else it.coerceIn(0f, 1f) },
    )
    val browserFabYFraction: StateFlow<Float> = _browserFabYFraction.asStateFlow()

    fun setBrowserFabPosition(onLeft: Boolean, yFraction: Float) {
        val fraction = yFraction.coerceIn(0f, 1f)
        _browserFabOnLeft.value = onLeft
        _browserFabYFraction.value = fraction
        plain.edit()
            .putBoolean("browser_fab_on_left", onLeft)
            .putFloat("browser_fab_y_fraction", fraction)
            .apply()
    }

    private val _browserPipOnLeft = MutableStateFlow(
        plain.getBoolean("browser_pip_on_left", false),
    )
    val browserPipOnLeft: StateFlow<Boolean> = _browserPipOnLeft.asStateFlow()

    private val _browserPipYFraction = MutableStateFlow(
        plain.getFloat("browser_pip_y_fraction", 0f).coerceIn(0f, 1f),
    )
    val browserPipYFraction: StateFlow<Float> =
        _browserPipYFraction.asStateFlow()

    private val _browserPipWidthFraction = MutableStateFlow(
        plain.getFloat("browser_pip_width_fraction", -1f)
            .let { if (it < 0f) -1f else it.coerceIn(0.2f, 0.9f) },
    )
    val browserPipWidthFraction: StateFlow<Float> =
        _browserPipWidthFraction.asStateFlow()

    fun setBrowserPipPosition(onLeft: Boolean, yFraction: Float) {
        val fraction = yFraction.coerceIn(0f, 1f)
        _browserPipOnLeft.value = onLeft
        _browserPipYFraction.value = fraction
        plain.edit()
            .putBoolean("browser_pip_on_left", onLeft)
            .putFloat("browser_pip_y_fraction", fraction)
            .apply()
    }

    fun setBrowserPipWidthFraction(widthFraction: Float) {
        val fraction = widthFraction.coerceIn(0.2f, 0.9f)
        _browserPipWidthFraction.value = fraction
        plain.edit()
            .putFloat("browser_pip_width_fraction", fraction)
            .apply()
    }

    private val _autoNameConversations = MutableStateFlow(plain.getBoolean("auto_name_conversations", false))
    val autoNameConversations: StateFlow<Boolean> = _autoNameConversations.asStateFlow()

    fun setAutoNameConversations(enabled: Boolean) {
        _autoNameConversations.value = enabled
        plain.edit().putBoolean("auto_name_conversations", enabled).apply()
    }

    private val _namingModel = MutableStateFlow<Pair<String, String>?>(
        run {
            val pid = plain.getString("naming_model_provider", null)
            val model = plain.getString("naming_model", null)
            if (pid.isNullOrBlank() || model.isNullOrBlank()) null else pid to model
        },
    )
    val namingModel: StateFlow<Pair<String, String>?> = _namingModel.asStateFlow()

    fun setNamingModel(providerId: String?, model: String?) {
        val value = if (providerId.isNullOrBlank() || model.isNullOrBlank()) null else providerId to model
        _namingModel.value = value
        plain.edit().apply {
            if (value == null) {
                remove("naming_model_provider")
                remove("naming_model")
            } else {
                putString("naming_model_provider", value.first)
                putString("naming_model", value.second)
            }
        }.apply()
    }

    fun effectiveNamingModel(): Pair<String, String>? =
        _namingModel.value ?: run {
            val pid = _currentModelProviderId.value
            val model = _currentModel.value
            if (pid.isNullOrBlank() || model.isNullOrBlank()) null else pid to model
        }

    private val _requestLogEnabled = MutableStateFlow(plain.getBoolean("request_log_enabled", true))
    val requestLogEnabled: StateFlow<Boolean> = _requestLogEnabled.asStateFlow()

    fun setRequestLogEnabled(enabled: Boolean) {
        _requestLogEnabled.value = enabled
        plain.edit().putBoolean("request_log_enabled", enabled).apply()
    }

    private val _maxToolRounds = MutableStateFlow(
        clampMaxToolRounds(plain.getInt("max_tool_rounds", MAX_TOOL_ROUNDS_DEFAULT)),
    )
    val maxToolRounds: StateFlow<Int> = _maxToolRounds.asStateFlow()

    fun setMaxToolRounds(rounds: Int) {
        val clamped = clampMaxToolRounds(rounds)
        _maxToolRounds.value = clamped
        plain.edit().putInt("max_tool_rounds", clamped).apply()
    }

    private val _maxConsecutiveToolErrors = MutableStateFlow(
        clampMaxConsecutiveToolErrors(plain.getInt("max_consecutive_tool_errors", MAX_CONSECUTIVE_TOOL_ERRORS_DEFAULT)),
    )
    val maxConsecutiveToolErrors: StateFlow<Int> = _maxConsecutiveToolErrors.asStateFlow()

    fun setMaxConsecutiveToolErrors(errors: Int) {
        val clamped = clampMaxConsecutiveToolErrors(errors)
        _maxConsecutiveToolErrors.value = clamped
        plain.edit().putInt("max_consecutive_tool_errors", clamped).apply()
    }

    private val _maxToolRoundTimeoutMinutes = MutableStateFlow(
        clampMaxToolRoundTimeoutMinutes(plain.getInt("max_tool_round_timeout_minutes", MAX_TOOL_ROUND_TIMEOUT_DEFAULT)),
    )
    val maxToolRoundTimeoutMinutes: StateFlow<Int> = _maxToolRoundTimeoutMinutes.asStateFlow()

    fun setMaxToolRoundTimeoutMinutes(minutes: Int) {
        val clamped = clampMaxToolRoundTimeoutMinutes(minutes)
        _maxToolRoundTimeoutMinutes.value = clamped
        plain.edit().putInt("max_tool_round_timeout_minutes", clamped).apply()
    }

    private val _maxTextFileSizeBytes = MutableStateFlow(
        clampMaxTextFileSizeBytes(plain.getInt("max_text_file_bytes", MAX_TEXT_FILE_SIZE_DEFAULT)),
    )
    val maxTextFileSizeBytes: StateFlow<Int> = _maxTextFileSizeBytes.asStateFlow()

    fun setMaxTextFileSizeBytes(bytes: Int) {
        val clamped = clampMaxTextFileSizeBytes(bytes)
        _maxTextFileSizeBytes.value = clamped
        plain.edit().putInt("max_text_file_bytes", clamped).apply()
    }

    init {
        plain.edit().remove("approved_browser_hosts").apply()
    }

    private val _contextWindowTokens = MutableStateFlow(
        ContextLimits.snapToStop(plain.getInt("context_window_tokens", ContextLimits.DEFAULT_GLOBAL)),
    )
    val contextWindowTokens: StateFlow<Int> = _contextWindowTokens.asStateFlow()

    fun setContextWindowTokens(tokens: Int) {
        val snapped = ContextLimits.snapToStop(tokens)
        _contextWindowTokens.value = snapped
        plain.edit().putInt("context_window_tokens", snapped).apply()
    }

    private val metadataJson = Json { ignoreUnknownKeys = true }
    private val _metadata = MutableStateFlow(
        runCatching {
            plain.getString("metadata_json", null)?.let {
                metadataJson.decodeFromString(MetadataParams.serializer(), it)
            }
        }.getOrNull() ?: MetadataParams()
    )
    val metadata: StateFlow<MetadataParams> = _metadata.asStateFlow()

    fun setMetadata(params: MetadataParams) {
        _metadata.value = params
        plain.edit().putString(
            "metadata_json",
            metadataJson.encodeToString(MetadataParams.serializer(), params),
        ).apply()
    }

    fun provider(id: String?): ProviderConfig? = _providers.value.firstOrNull { it.id == id }

    fun saveProvider(p: ProviderConfig, makeDefault: Boolean = false) {
        ensureSecureLoaded()
        val list = _providers.value.toMutableList()
        val idx = list.indexOfFirst { it.id == p.id }
        if (idx >= 0) list[idx] = p else list.add(p)
        _providers.value = list
        secure.edit().putString("providers", json.encodeToString(listSer, list)).apply()
        if (makeDefault || _activeProviderId.value == null) setActiveProvider(p.id)
    }

    fun deleteProvider(id: String) {
        ensureSecureLoaded()
        val list = _providers.value.filter { it.id != id }
        _providers.value = list
        secure.edit().putString("providers", json.encodeToString(listSer, list)).apply()
        if (_activeProviderId.value == id) setActiveProvider(list.firstOrNull()?.id)
        if (_currentModelProviderId.value == id) setCurrentModel(null, null)
    }

    fun setActiveProvider(id: String?) {
        _activeProviderId.value = id
        plain.edit().putString("active_provider", id).apply()
    }

    fun setThemeMode(mode: ThemeMode) {
        _theme.value = mode
        plain.edit().putString("theme", mode.name).apply()
    }

    private val _cardTransparency = MutableStateFlow(
        plain.getFloat("card_transparency", 0.88f).coerceIn(0.6f, 1f),
    )
    val cardTransparency: StateFlow<Float> = _cardTransparency.asStateFlow()

    fun setCardTransparency(alpha: Float) {
        val clamped = alpha.coerceIn(0.6f, 1f)
        _cardTransparency.value = clamped
        plain.edit().putFloat("card_transparency", clamped).apply()
    }

    fun setDefaultSystemPrompt(text: String) {
        _defaultPrompt.value = text
        plain.edit().putString("default_prompt", text).apply()
    }

    private fun migrateIncludeUsage(list: List<ProviderConfig>): List<ProviderConfig> {
        if (!plain.contains("openai_include_usage")) return list
        val global = plain.getBoolean("openai_include_usage", true)
        plain.edit().remove("openai_include_usage").apply()
        val migrated = list.map {
            if (it.type == ProviderType.OPENAI || it.type == ProviderType.CUSTOM) it.copy(includeUsage = global) else it
        }
        if (migrated != list) {
            secure.edit().putString("providers", json.encodeToString(listSer, migrated)).apply()
        }
        return migrated
    }

    private var migrationConvertedDeepSeek = 0
    private var migrationRemovedAnthropic = 0
    private var migrationRemovedIds: Set<String> = emptySet()

    private fun loadProviders(): List<ProviderConfig> {
        val raw = secure.getString("providers", null) ?: return emptyList()
        val arr = runCatching { json.parseToJsonElement(raw).jsonArray }.getOrNull() ?: return emptyList()
        val out = mutableListOf<ProviderConfig>()
        val removedIds = mutableSetOf<String>()
        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            fun str(key: String): String? = (obj[key] as? JsonPrimitive)?.contentOrNull
            when (str("type")) {
                "CLAUDE" -> {
                    migrationRemovedAnthropic++
                    str("id")?.let { removedIds += it }
                }
                "DEEPSEEK" -> {
                    val base = str("baseUrl").orEmpty()
                    var fixed: Map<String, JsonElement> = obj + ("type" to JsonPrimitive(ProviderType.CUSTOM.name))
                    if (base.isBlank()) fixed = fixed + ("baseUrl" to JsonPrimitive("https://api.deepseek.com"))
                    runCatching { json.decodeFromJsonElement(ProviderConfig.serializer(), JsonObject(fixed)) }
                        .getOrNull()?.let { out += it; migrationConvertedDeepSeek++ }
                }
                else -> runCatching { json.decodeFromJsonElement(ProviderConfig.serializer(), el) }
                    .getOrNull()?.let { out += it }
            }
        }
        migrationRemovedIds = removedIds
        return out
    }

    @Synchronized
    private fun ensureSecureLoaded() {
        if (_ready.value) return
        _providers.value = migrateIncludeUsage(loadProviders())
        for (engine in listOf("BRAVE", "TAVILY", "SERPER")) {
            searchKeys[engine] = secure.getString("search_key_${engine.lowercase()}", "") ?: ""
        }
        _searchKey.value = searchKeys[_searchProvider.value] ?: ""
        _youtubeKey.value = secure.getString("youtube_key", "") ?: ""
        if (migrationRemovedIds.isNotEmpty()) {
            if (_currentModelProviderId.value in migrationRemovedIds) {
                setCurrentModel(null, null)
            }
            if (_activeProviderId.value in migrationRemovedIds) {
                setActiveProvider(_providers.value.firstOrNull()?.id)
            }
        }
        if (migrationConvertedDeepSeek > 0 || migrationRemovedAnthropic > 0) {
            secure.edit().putString("providers", json.encodeToString(listSer, _providers.value)).apply()
        }
        if (plain.getString("metadata_json", null) == null) {
            _metadata.value = MetadataParams.defaultFor(currentModelProvider()?.type)
        }
        _ready.value = true
    }

    init {
        CoroutineScope(Dispatchers.IO).launch { ensureSecureLoaded() }
    }

    private companion object {
        fun createSecurePrefs(ctx: Context): SharedPreferences {
            fun build(): SharedPreferences {
                return EncryptedSharedPreferences.create(
                    "secure_prefs",
                    "secure_prefs_master_key",
                    ctx,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                )
            }
            return try {
                build()
            } catch (e: Exception) {
                ctx.deleteSharedPreferences("secure_prefs")
                build()
            }
        }
    }
}
