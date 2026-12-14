package com.ukhtech.spamshield

/** Jembatan ke inti Rust (libspamshield.so). Bila .so tidak termuat, pakai fallback Kotlin. */
object NativeCore {
    val available: Boolean = try {
        System.loadLibrary("spamshield"); true
    } catch (_: Throwable) { false }

    @JvmStatic
    external fun shouldBlock(
        number: String, known: Boolean,
        prefixesCsv: String, tagsCsv: String, unknownMode: String
    ): String
}
