/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: Raycast / Vicinae Runtime Security
 * File: ExtensionPermissionManager.kt
 * Description: Per-extension capability permissions (NETWORK, CLIPBOARD, FILES, CLI_BRIDGE)
 *              enforced at the QuickJS native bridge boundary.
 */

package com.aislingheart.komorebi.raycast

import android.content.Context
import java.util.Locale

enum class ExtensionCapability(
    val key: String,
    val title: String,
    val description: String,
    val defaultAllowed: Boolean,
) {
    NETWORK(
        key = "network",
        title = "Network Access",
        description = "Allow HTTP/HTTPS requests to external servers",
        defaultAllowed = true,
    ),
    CLIPBOARD(
        key = "clipboard",
        title = "Clipboard Access",
        description = "Allow reading, copying, and pasting clipboard text",
        defaultAllowed = true,
    ),
    FILES(
        key = "files",
        title = "Sandboxed Files",
        description = "Allow reading and writing files inside extension storage",
        defaultAllowed = true,
    ),
    CLI_BRIDGE(
        key = "cli_bridge",
        title = "CLI / Shell Bridge",
        description = "Allow executing local shell commands via the CLI bridge",
        defaultAllowed = false,
    ),
    HEALTH_DATA(
        key = "health_data",
        title = "Health Data",
        description = "Allow reading Health Connect metrics such as steps, sleep, and daily summaries",
        defaultAllowed = false,
    ),
    SCREEN_CONTEXT(
        key = "screen_context",
        title = "Screen Context",
        description = "Allow reading selected text captured from the active screen",
        defaultAllowed = false,
    ),
    ANDROID_APP_DATA(
        key = "android_app_data",
        title = "Android App Data",
        description = "Allow accessing approved third-party Android ContentProviders and broadcasts",
        defaultAllowed = false,
    ),
}

data class AndroidAuthorityGrant(
    val extensionId: String,
    val authority: String,
    val write: Boolean,
)

object ExtensionPermissionManager {
    private const val PREFS_NAME = "komorebi_extension_permissions_v1"
    private const val AUTHORITY_KEY_SEGMENT = "android_authority"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun prefKey(extensionId: String, capability: ExtensionCapability): String =
        "${extensionId.trim()}::${capability.key}"

    internal fun normalizeAuthority(authority: String): String =
        authority.trim().lowercase(Locale.ROOT)

    internal fun authorityPrefKey(extensionId: String, authority: String, write: Boolean): String {
        val mode = if (write) "write" else "read"
        return "${extensionId.trim()}::$AUTHORITY_KEY_SEGMENT::${normalizeAuthority(authority)}::$mode"
    }

    /**
     * Blocks blank targets and Komorebi's own internal authorities/packages (`${applicationId}` or `${applicationId}.*`).
     */
    fun isBlockedAuthority(authority: String, applicationId: String): Boolean {
        val normalizedTarget = normalizeAuthority(authority)
        val normalizedAppId = normalizeAuthority(applicationId)
        if (normalizedTarget.isBlank() || normalizedAppId.isBlank()) return true
        return normalizedTarget == normalizedAppId || normalizedTarget.startsWith("$normalizedAppId.")
    }

    fun isAllowed(
        context: Context,
        extensionId: String,
        capability: ExtensionCapability,
    ): Boolean {
        val p = prefs(context)
        val key = prefKey(extensionId, capability)
        if (!p.contains(key)) return capability.defaultAllowed
        return p.getBoolean(key, capability.defaultAllowed)
    }

    fun setAllowed(
        context: Context,
        extensionId: String,
        capability: ExtensionCapability,
        allowed: Boolean,
    ) {
        prefs(context).edit().putBoolean(prefKey(extensionId, capability), allowed).apply()
    }

    fun isAuthorityAllowed(
        context: Context,
        extensionId: String,
        authority: String,
        write: Boolean,
        applicationId: String = context.packageName,
    ): Boolean {
        if (isBlockedAuthority(authority, applicationId)) return false
        if (!isAllowed(context, extensionId, ExtensionCapability.ANDROID_APP_DATA)) return false
        return prefs(context).getBoolean(authorityPrefKey(extensionId, authority, write), false)
    }

    fun setAuthorityAllowed(
        context: Context,
        extensionId: String,
        authority: String,
        write: Boolean,
        allowed: Boolean,
        applicationId: String = context.packageName,
    ) {
        if (allowed && isBlockedAuthority(authority, applicationId)) return
        val editor = prefs(context).edit()
        val key = authorityPrefKey(extensionId, authority, write)
        if (allowed) {
            editor.putBoolean(prefKey(extensionId, ExtensionCapability.ANDROID_APP_DATA), true)
            editor.putBoolean(key, true)
        } else {
            editor.remove(key)
        }
        editor.apply()
    }

    fun listAllowedAuthorities(
        context: Context,
        extensionId: String,
    ): List<AndroidAuthorityGrant> {
        val p = prefs(context)
        val prefix = "${extensionId.trim()}::$AUTHORITY_KEY_SEGMENT::"
        return p.all.entries.mapNotNull { (key, value) ->
            if (!key.startsWith(prefix) || value != true) return@mapNotNull null
            val remainder = key.removePrefix(prefix)
            val splitIdx = remainder.lastIndexOf("::")
            if (splitIdx <= 0) return@mapNotNull null
            val authority = remainder.substring(0, splitIdx)
            val mode = remainder.substring(splitIdx + 2)
            val write = when (mode) {
                "write" -> true
                "read" -> false
                else -> return@mapNotNull null
            }
            AndroidAuthorityGrant(
                extensionId = extensionId.trim(),
                authority = authority,
                write = write,
            )
        }
    }

    fun getAll(context: Context, extensionId: String): Map<ExtensionCapability, Boolean> =
        ExtensionCapability.entries.associateWith { cap -> isAllowed(context, extensionId, cap) }

    fun clearForExtension(context: Context, extensionId: String) {
        val p = prefs(context)
        val prefix = "${extensionId.trim()}::"
        val editor = p.edit()
        p.all.keys.filter { it.startsWith(prefix) }.forEach { editor.remove(it) }
        editor.apply()
    }

    /**
     * Pure policy helper for unit testing without Android SharedPreferences.
     */
    internal fun evaluatePolicy(
        overrides: Map<ExtensionCapability, Boolean>,
        capability: ExtensionCapability,
    ): Boolean = overrides[capability] ?: capability.defaultAllowed

    /**
     * Pure per-extension + per-authority policy helper for unit testing without Android SharedPreferences.
     */
    internal fun evaluateAuthorityPolicy(
        extensionId: String,
        capabilityOverrides: Map<ExtensionCapability, Boolean>,
        authorityAllowlist: Set<AndroidAuthorityGrant>,
        authority: String,
        write: Boolean,
        applicationId: String,
    ): Boolean {
        if (isBlockedAuthority(authority, applicationId)) return false
        if (!evaluatePolicy(capabilityOverrides, ExtensionCapability.ANDROID_APP_DATA)) return false
        val normalizedExt = extensionId.trim()
        val normalizedAuth = normalizeAuthority(authority)
        return authorityAllowlist.any {
            it.extensionId.trim() == normalizedExt &&
                normalizeAuthority(it.authority) == normalizedAuth &&
                it.write == write
        }
    }
}
