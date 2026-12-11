package vn.vta.huskybrowser

// Luu dau trang va lich su (trong bo nho rieng cua app)

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

object Store {
    data class Item(val title: String, val url: String, val time: Long)

    private const val MAX_HISTORY = 300

    private fun read(prefs: SharedPreferences, key: String): MutableList<Item> {
        val out = mutableListOf<Item>()
        try {
            val arr = JSONArray(prefs.getString(key, "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Item(o.optString("t"), o.optString("u"), o.optLong("d")))
            }
        } catch (e: Exception) { }
        return out
    }

    private fun write(prefs: SharedPreferences, key: String, list: List<Item>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("t", it.title).put("u", it.url).put("d", it.time)) }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    fun bookmarks(prefs: SharedPreferences) = read(prefs, "bookmarks")
    fun history(prefs: SharedPreferences) = read(prefs, "history")

    fun isBookmarked(prefs: SharedPreferences, url: String) = bookmarks(prefs).any { it.url == url }

    fun toggleBookmark(prefs: SharedPreferences, title: String, url: String): Boolean {
        val list = bookmarks(prefs)
        val had = list.removeAll { it.url == url }
        if (!had) list.add(0, Item(title.ifBlank { url }, url, System.currentTimeMillis()))
        write(prefs, "bookmarks", list)
        return !had
    }

    fun removeBookmark(prefs: SharedPreferences, url: String) {
        val list = bookmarks(prefs); list.removeAll { it.url == url }; write(prefs, "bookmarks", list)
    }

    fun addHistory(prefs: SharedPreferences, title: String, url: String) {
        if (url.isBlank() || url.startsWith("about:") || url.startsWith("moz-extension:")) return
        val list = history(prefs)
        list.removeAll { it.url == url }
        list.add(0, Item(title.ifBlank { url }, url, System.currentTimeMillis()))
        while (list.size > MAX_HISTORY) list.removeAt(list.size - 1)
        write(prefs, "history", list)
    }

    fun removeHistory(prefs: SharedPreferences, url: String) {
        val list = history(prefs); list.removeAll { it.url == url }; write(prefs, "history", list)
    }

    fun clearHistory(prefs: SharedPreferences) = prefs.edit().putString("history", "[]").apply()
}
