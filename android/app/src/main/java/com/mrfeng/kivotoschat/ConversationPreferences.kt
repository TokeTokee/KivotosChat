package com.mrfeng.kivotoschat

import android.content.Context

internal class ConversationPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("role-directory-order-v1", Context.MODE_PRIVATE)

    fun pinned(): Set<String> = prefs.getStringSet("pinned", emptySet()).orEmpty().toSet()
    fun archived(): Set<String> = prefs.getStringSet("archived", emptySet()).orEmpty().toSet()
    fun isMuted(id: String): Boolean = id in prefs.getStringSet("muted", emptySet()).orEmpty()

    fun setPinned(id: String, enabled: Boolean) = update("pinned", id, enabled)
    fun setArchived(ids: Set<String>, enabled: Boolean) {
        val current = archived()
        prefs.edit().putStringSet("archived", if (enabled) current + ids else current - ids).apply()
    }
    fun setMuted(id: String, enabled: Boolean) = update("muted", id, enabled)

    private fun update(key: String, id: String, enabled: Boolean) {
        val ids = prefs.getStringSet(key, emptySet()).orEmpty()
        prefs.edit().putStringSet(key, if (enabled) ids + id else ids - id).apply()
    }
}
