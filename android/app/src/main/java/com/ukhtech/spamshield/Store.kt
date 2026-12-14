package com.ukhtech.spamshield

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Penyimpanan lokal: awalan terblokir, tag nomor, mode tak dikenal, log keputusan. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("spamshield", Context.MODE_PRIVATE)

    var prefixes: MutableList<String>
        get() = (prefs.getString("prefixes", "021308155") ?: "")
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        set(v) = prefs.edit().putString("prefixes", v.joinToString(",")).apply()

    /** nomor ternormalisasi -> label */
    var tags: MutableMap<String, String>
        get() {
            val raw = prefs.getString("tags", "") ?: ""
            val map = mutableMapOf<String, String>()
            raw.split(";").forEach { pair ->
                val i = pair.indexOf('=')
                if (i > 0) map[pair.substring(0, i)] = pair.substring(i + 1)
            }
            return map
        }
        set(v) = prefs.edit()
            .putString("tags", v.entries.joinToString(";") { "${it.key}=${it.value}" }).apply()

    var unknownMode: String
        get() = prefs.getString("unknown_mode", "SILENCE") ?: "SILENCE"
        set(v) = prefs.edit().putString("unknown_mode", v).apply()

    fun log(number: String, verdict: Verdict) {
        val entry = "${System.currentTimeMillis()}|${verdict.normalized.ifEmpty { number }}|${verdict.decision}|${verdict.reason}"
        val old = prefs.getString("log", "") ?: ""
        val lines = (listOf(entry) + old.split("\n")).filter { it.isNotBlank() }.take(200)
        prefs.edit().putString("log", lines.joinToString("\n")).apply()
    }

    fun logLines(): List<String> =
        (prefs.getString("log", "") ?: "").split("\n").filter { it.isNotBlank() }

    fun exportJson(): String {
        val root = JSONObject()
        root.put("app", "UKH SpamShield"); root.put("version", 1)
        root.put("blocked_prefixes", JSONArray(prefixes.map { normalizeNumber(it) }))
        val arr = JSONArray()
        tags.forEach { (n, l) -> arr.put(JSONObject().put("number", n).put("label", l)) }
        root.put("tags", arr)
        return root.toString(2)
    }

    /** Impor JSON hasil ekspor; menggabungkan (union), tidak menghapus yang ada. */
    fun importJson(json: String): String {
        val root = JSONObject(json)
        val p = prefixes
        val pa = root.optJSONArray("blocked_prefixes")
        if (pa != null) for (i in 0 until pa.length()) {
            val v = normalizeNumber(pa.optString(i)); if (v.isNotEmpty() && v !in p) p.add(v)
        }
        prefixes = p
        val t = tags
        val ta = root.optJSONArray("tags")
        if (ta != null) for (i in 0 until ta.length()) {
            val o = ta.optJSONObject(i) ?: continue
            val n = normalizeNumber(o.optString("number"))
            if (n.isNotEmpty()) t[n] = o.optString("label")
        }
        tags = t
        return "Impor selesai: ${p.size} awalan, ${t.size} tag."
    }
}
