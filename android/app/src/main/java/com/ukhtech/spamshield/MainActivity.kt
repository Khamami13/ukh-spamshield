package com.ukhtech.spamshield

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private lateinit var store: Store
    private lateinit var status: TextView
    private lateinit var prefixList: TextView
    private lateinit var tagList: TextView
    private lateinit var logList: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        val root = ScrollView(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(48, 48, 48, 48)
        }
        root.addView(col)
        fun label(t: String) = TextView(this).apply { text = t; textSize = 18f; setPadding(0, 32, 0, 8) }
        fun btn(t: String, fn: () -> Unit) = Button(this).apply { text = t; setOnClickListener { fn() } }

        col.addView(TextView(this).apply { text = "UKH SpamShield"; textSize = 26f })
        status = TextView(this); col.addView(status)
        col.addView(btn("Jadikan aplikasi penyaring panggilan default") { requestRole() })
        col.addView(btn("Minta izin kontak (daftar putih)") {
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 1)
        })

        col.addView(label("Mode nomor tak dikenal"))
        val modes = arrayOf("SILENCE (bisukan)", "REJECT (tolak)", "ALLOW (lewat)")
        val spinner = Spinner(this)
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, modes)
        spinner.setSelection(listOf("SILENCE", "REJECT", "ALLOW").indexOf(store.unknownMode).coerceAtLeast(0))
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: android.view.View?, i: Int, id: Long) {
                store.unknownMode = listOf("SILENCE", "REJECT", "ALLOW")[i]
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        col.addView(spinner)

        col.addView(label("Awalan nomor diblokir"))
        prefixList = TextView(this); col.addView(prefixList)
        val prefixInput = EditText(this).apply { hint = "mis. 021308155" }
        col.addView(prefixInput)
        col.addView(btn("Tambah awalan") {
            val v = normalizeNumber(prefixInput.text.toString())
            if (v.isNotEmpty()) { val p = store.prefixes; if (v !in p) p.add(v); store.prefixes = p }
            prefixInput.text.clear(); refresh()
        })
        col.addView(btn("Hapus awalan terakhir") {
            val p = store.prefixes; if (p.isNotEmpty()) p.removeAt(p.lastIndex); store.prefixes = p; refresh()
        })

        col.addView(label("Tag lokal (label komunitas versi lokal)"))
        tagList = TextView(this); col.addView(tagList)
        val tagNumber = EditText(this).apply { hint = "nomor, mis. 02135540646" }
        val tagLabel = EditText(this).apply { hint = "label: telemarketing/penipuan/HRD/aman" }
        col.addView(tagNumber); col.addView(tagLabel)
        col.addView(btn("Simpan tag") {
            val n = normalizeNumber(tagNumber.text.toString())
            if (n.isNotEmpty() && tagLabel.text.isNotBlank()) {
                val t = store.tags; t[n] = tagLabel.text.toString().trim(); store.tags = t
            }
            refresh()
        })

        col.addView(label("Impor / ekspor (JSON)"))
        val jsonBox = EditText(this).apply { hint = "JSON awalan+tag"; minLines = 3 }
        col.addView(jsonBox)
        col.addView(btn("Ekspor ke kotak di atas") { jsonBox.setText(store.exportJson()) })
        col.addView(btn("Impor dari kotak di atas") {
            Toast.makeText(this, try { store.importJson(jsonBox.text.toString()) }
                catch (e: Exception) { "JSON tidak valid: ${e.message}" }, Toast.LENGTH_LONG).show()
            refresh()
        })
        col.addView(btn("Bagikan JSON ekspor") {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "application/json"; putExtra(Intent.EXTRA_TEXT, store.exportJson())
            }, "Bagikan daftar SpamShield"))
        })

        col.addView(label("Log keputusan (ketuk nomor = cek di GetContact)"))
        logList = TextView(this); col.addView(logList)
        val checkInput = EditText(this).apply { hint = "nomor untuk dicek di GetContact" }
        col.addView(checkInput)
        col.addView(btn("Cek di GetContact") { openGetContact(checkInput.text.toString()) })
        col.addView(btn("Muat ulang") { refresh() })
        setContentView(root)
        refresh()
    }

    override fun onResume() { super.onResume(); if (::store.isInitialized) refresh() }

    private fun refresh() {
        val roleManager = getSystemService(RoleManager::class.java)
        val isDefault = roleManager?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true
        status.text = "Penyaring default: ${if (isDefault) "YA" else "BELUM"} | " +
            "Inti Rust: ${if (NativeCore.available) "aktif" else "tidak termuat (fallback Kotlin)"}"
        prefixList.text = store.prefixes.joinToString("\n").ifEmpty { "(kosong)" }
        tagList.text = store.tags.entries.joinToString("\n") { "${it.key} — ${it.value}" }
            .ifEmpty { "(belum ada tag)" }
        val fmt = SimpleDateFormat("dd MMM HH:mm", Locale("id", "ID"))
        logList.text = store.logLines().joinToString("\n") { line ->
            val p = line.split("|", limit = 4)
            if (p.size == 4) "${fmt.format(Date(p[0].toLongOrNull() ?: 0))}  ${p[1]}  ${p[2]}  (${p[3]})"
            else line
        }.ifEmpty { "(belum ada panggilan tersaring)" }
    }

    private fun requestRole() {
        val roleManager = getSystemService(RoleManager::class.java)
        if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) &&
            !roleManager.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)) {
            @Suppress("DEPRECATION")
            startActivityForResult(
                roleManager.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING), 2)
        } else {
            Toast.makeText(this, "Sudah jadi penyaring default / peran tidak tersedia",
                Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Buka GetContact dengan nomor terisi; user melihat sendiri hasilnya.
     * Aplikasi ini TIDAK mengambil/men-scrape data GetContact (tidak ada API publik, melanggar ToS).
     */
    private fun openGetContact(raw: String) {
        val n = normalizeNumber(raw)
        if (n.isEmpty()) {
            Toast.makeText(this, "Isi nomor dulu", Toast.LENGTH_SHORT).show(); return
        }
        val intl = if (n.startsWith("0")) "+62" + n.drop(1) else n
        val web = Intent(Intent.ACTION_VIEW,
            Uri.parse("https://www.getcontact.com/search?phoneNumber=" + Uri.encode(intl)))
        try { startActivity(web) } catch (_: Exception) {
            Toast.makeText(this, "Tidak ada aplikasi/browser untuk membuka GetContact",
                Toast.LENGTH_LONG).show()
        }
    }
}
