package com.example.byokchat.ui

import com.example.byokchat.browser.DirectOrderKind
import com.example.byokchat.browser.JsAssets
import com.example.byokchat.browser.PickedElement
import org.json.JSONArray
import org.json.JSONObject

internal data class BriefTarget(
    val preview: String,
    val imagePath: String?,
    val url: String,
    val tabIdentity: String = "",
    val fullContent: Boolean = false,
    val tabId: String? = null,
    val kind: DirectOrderKind = DirectOrderKind.BRIEF,
)

internal val SELECT_INSTALL_JS: String by lazy {
    JsAssets.load("js/element-picker-install.js")
}

internal val SELECT_READ_JS: String by lazy {
    JsAssets.load("js/element-picker-read.js")
}
internal val SELECT_STOP_JS: String by lazy {
    JsAssets.load("js/element-picker-stop.js")
}
internal val SELECT_CLEAR_JS: String by lazy {
    JsAssets.load("js/element-picker-clear.js")
}

internal val FOCUS_READ_JS: String by lazy {
    JsAssets.load("js/element-picker-focus-read.js")
}

internal fun pasteInsertJs(text: String): String =
    JsAssets.fill(
        "js/element-picker-paste.js",
        "text" to (JSONObject.quote(text)).toString(),
    )

internal fun parseFocusedField(json: String): Boolean = runCatching {
    JSONObject(json).optBoolean("focused")
}.getOrDefault(false)

internal fun parseSelected(json: String): List<PickedElement> {
    return runCatching {
        val arr = JSONArray(json)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            PickedElement(
                id = o.optString("id"),
                tag = o.optString("tag"),
                role = o.optString("role"),
                label = o.optString("label"),
                text = o.optString("text"),
                selector = o.optString("selector"),
                occurrence = o.optInt("occurrence", 0),
                pattern = o.optString("pattern"),
                href = o.optString("href"),
            )
        }
    }.getOrDefault(emptyList())
}
