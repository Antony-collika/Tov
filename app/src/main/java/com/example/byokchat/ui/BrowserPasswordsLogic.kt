package com.example.byokchat.ui

import com.example.byokchat.data.BrowserPasswordSite
import com.example.byokchat.data.normalizeBrowserHost

sealed interface PasswordsNav {
    data object List : PasswordsNav
    data object Add : PasswordsNav
    data class Detail(val host: String) : PasswordsNav
    data class Account(val host: String, val username: String) : PasswordsNav
    data class Edit(val host: String, val username: String) : PasswordsNav
}

fun passwordsBackTarget(nav: PasswordsNav): PasswordsNav = when (nav) {
    PasswordsNav.List -> PasswordsNav.List
    PasswordsNav.Add -> PasswordsNav.List
    is PasswordsNav.Detail -> PasswordsNav.List
    is PasswordsNav.Account -> PasswordsNav.Detail(nav.host)
    is PasswordsNav.Edit -> PasswordsNav.Account(nav.host, nav.username)
}

fun filterPasswordHosts(hosts: List<String>, query: String): List<String> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return hosts
    return hosts.filter { needle in it.lowercase() }
}

fun filterPasswordSites(
    sites: List<BrowserPasswordSite>,
    query: String,
): List<BrowserPasswordSite> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return sites
    return sites.filter { site ->
        needle in site.host.lowercase() ||
            site.usernames.any { needle in it.lowercase() }
    }
}

fun passwordCountLabel(count: Int): String = when (count) {
    0 -> "None yet"
    1 -> "1 site"
    else -> "$count sites"
}

fun accountCountLabel(count: Int): String = when (count) {
    0 -> "No accounts"
    1 -> "1 account"
    else -> "$count accounts"
}

fun validateNewPassword(
    rawHost: String,
    username: String,
    password: String,
    existingUsernames: Collection<String>,
): String? {
    val host = normalizeBrowserHost(rawHost)
    if (host.isBlank() || host.any { it.isWhitespace() }) {
        return "Enter a website, like example.com."
    }
    if (username.trim() in existingUsernames) {
        return "An account with this username is already saved for $host. " +
            "Open it in the list to edit or delete it."
    }
    if (password.isBlank()) return "Enter a password."
    return null
}

fun validateEditedPassword(
    username: String,
    password: String,
    otherUsernames: Collection<String>,
): String? {
    if (username.trim() in otherUsernames) {
        return "Another account with this username is already saved " +
            "for this site."
    }
    return if (password.isBlank()) "Enter a password." else null
}
