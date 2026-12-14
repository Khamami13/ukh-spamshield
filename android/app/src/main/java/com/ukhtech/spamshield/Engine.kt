package com.ukhtech.spamshield

data class Verdict(val decision: String, val reason: String, val normalized: String)

/** Normalisasi nomor Indonesia: +62/62 -> 0, buang pemisah. Cerminan spamshield-core. */
fun normalizeNumber(raw: String): String {
    var s = raw.filter { it.isDigit() || it == '+' }
    s = when {
        s.startsWith("+62") -> "0" + s.removePrefix("+62")
        s.startsWith("62") && s.length - 2 >= 8 -> "0" + s.removePrefix("62")
        else -> s
    }
    return s.filter { it.isDigit() }
}

object Engine {
    fun evaluate(number: String, known: Boolean, store: Store): Verdict {
        if (NativeCore.available) {
            try {
                val out = NativeCore.shouldBlock(
                    number, known,
                    store.prefixes.joinToString(","),
                    store.tags.entries.joinToString(";") { "${it.key}=${it.value.replace(";", " ").replace("=", " ")}" },
                    store.unknownMode
                )
                val p = out.split("|", limit = 3)
                if (p.size == 3) return Verdict(p[0], p[1], p[2])
            } catch (_: Throwable) { /* jatuh ke fallback */ }
        }
        return evaluateKotlin(number, known, store)
    }

    /** Fallback murni Kotlin — logika sama dengan inti Rust. */
    fun evaluateKotlin(number: String, known: Boolean, store: Store): Verdict {
        val n = normalizeNumber(number)
        if (n.isEmpty()) return Verdict("SILENCE", "nomor kosong/tersembunyi", n)
        if (known) return Verdict("ALLOW", "daftar putih/kontak", n)
        store.tags[n]?.let { label ->
            val l = label.trim().lowercase()
            return when (l) {
                "aman", "hrd", "keluarga", "kerja", "penting" ->
                    Verdict("ALLOW", "tag lokal: $label", n)
                "penipuan", "telemarketing", "spam", "pinjol", "asuransi", "scam" ->
                    Verdict("REJECT", "tag lokal: $label", n)
                else -> Verdict("SILENCE", "tag lokal (netral): $label", n)
            }
        }
        store.prefixes.map { normalizeNumber(it) }.firstOrNull { it.isNotEmpty() && n.startsWith(it) }
            ?.let { return Verdict("REJECT", "awalan diblokir: $it", n) }
        return when (store.unknownMode) {
            "REJECT" -> Verdict("REJECT", "nomor tak dikenal (mode tolak)", n)
            "ALLOW" -> Verdict("ALLOW", "nomor tak dikenal (mode lewat)", n)
            else -> Verdict("SILENCE", "nomor tak dikenal (mode bisukan)", n)
        }
    }
}
