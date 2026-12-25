package com.example.byokchat.ui

import com.example.byokchat.data.normalizeBrowserHost

sealed interface PasswordsNav {
    data object List : PasswordsNav
    data object Add : PasswordsNav
    data class Detail(val host: String) : PasswordsNav
    data class Edit(val host: String) : PasswordsNav
}

fun passwordsBackTarget(nav: PasswordsNav): PasswordsNav = when (nav) {
    PasswordsNav.List -> PasswordsNav.List
    PasswordsNav.Add -> PasswordsNav.List
    is PasswordsNav.Detail -> PasswordsNav.List
    is PasswordsNav.Edit -> PasswordsNav.Detail(nav.host)
}

fun filterPasswordHosts(hosts: List<String>, query: String): List<String> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return hosts
    return hosts.filter { needle in it.lowercase() }
}

fun passwordCountLabel(count: Int): String = when (count) {
    0 -> "None yet"
    1 -> "1 site"
    else -> "$count sites"
}

fun validateNewPassword(
    rawHost: String,
    password: String,
    existingHosts: Collection<String>,
): String? {
    val host = normalizeBrowserHost(rawHost)
    if (host.isBlank() || host.any { it.isWhitespace() }) {
        return "Enter a website, like example.com."
    }
    if (host in existingHosts) {
        return "A password is already saved for $host. " +
            "Open it in the list to edit or delete it."
    }
    if (password.isBlank()) return "Enter a password."
    return null
}

fun validateEditedPassword(password: String): String? =
    if (password.isBlank()) "Enter a password." else null
