package com.youtuberust.android

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** The user's own lists of saved videos, by topic. A video is in one list at most; the videos themselves stay in the saved list. */
class SavedLists(context: Context) {
    private val prefs = context.getSharedPreferences("saved_lists", Context.MODE_PRIVATE)
    private val names = mutableListOf<String>()
    private val listOf = mutableMapOf<String, String>()

    init {
        runCatching {
            val stored = JSONObject(prefs.getString(KEY, null) ?: "{}")
            stored.optJSONArray("names")?.let { a -> repeat(a.length()) { names += a.getString(it) } }
            stored.optJSONObject("of")?.let { o -> o.keys().forEach { listOf[it] = o.getString(it) } }
        }
    }

    @Synchronized
    fun names(): List<String> = names.toList()

    @Synchronized
    fun listOf(videoId: String): String = listOf[videoId].orEmpty()

    @Synchronized
    fun ofEach(): Map<String, String> = listOf.toMap()

    @Synchronized
    fun toJson(): String = JSONObject().put("names", JSONArray(names)).put("of", JSONObject(listOf.toMap())).toString()

    /** Makes the list when it is new; a name that differs only in case is the same list. Empty when the name is. */
    @Synchronized
    fun create(name: String): String {
        val clean = name.trim().replace(Regex("\\s+"), " ").take(MAX_NAME)
        if (clean.isEmpty()) return ""
        names.firstOrNull { it.equals(clean, ignoreCase = true) }?.let { return it }
        names += clean
        save()
        return clean
    }

    /** An empty [name] takes the video out of its list. */
    @Synchronized
    fun put(videoId: String, name: String) {
        val list = create(name)
        if (list.isEmpty()) listOf.remove(videoId) else listOf[videoId] = list
        save()
    }

    /** Renaming to a list that exists puts both together. */
    @Synchronized
    fun rename(from: String, to: String): String {
        val at = names.indexOf(from)
        val clean = to.trim().replace(Regex("\\s+"), " ").take(MAX_NAME)
        if (at < 0 || clean.isEmpty()) return from
        val other = names.firstOrNull { it != from && it.equals(clean, ignoreCase = true) }
        if (other == null) names[at] = clean else names.removeAt(at)
        val target = other ?: clean
        listOf.keys.filter { listOf[it] == from }.forEach { listOf[it] = target }
        save()
        return target
    }

    /** The videos stay saved, in no list. */
    @Synchronized
    fun delete(name: String) {
        names.remove(name)
        listOf.keys.filter { listOf[it] == name }.forEach(listOf::remove)
        save()
    }

    private fun save() = prefs.edit().putString(KEY, toJson()).apply()

    private companion object {
        const val KEY = "lists"
        const val MAX_NAME = 60
    }
}
