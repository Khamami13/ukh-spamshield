package com.ukhtech.spamshield

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.CallScreeningService

class SpamCallScreeningService : CallScreeningService() {
    override fun onScreenCall(callDetails: Call.Details) {
        val number = callDetails.handle?.schemeSpecificPart ?: ""
        val known = isInContacts(number)
        val store = Store(this)
        val verdict = Engine.evaluate(number, known, store)
        store.log(number, verdict)
        val response = CallResponse.Builder()
        when (verdict.decision) {
            "REJECT" -> response.setDisallowCall(true).setRejectCall(true)
                .setSkipCallLog(false).setSkipNotification(true)
            "SILENCE" -> response.setSilenceCall(true)
            else -> { /* ALLOW: biarkan lewat */ }
        }
        respondToCall(callDetails, response.build())
    }

    /** Daftar putih kontak; tanpa izin READ_CONTACTS kembalikan false (tidak crash). */
    private fun isInContacts(number: String): Boolean {
        if (number.isBlank()) return false
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED)
            return false
        return try {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup._ID), null, null, null)
                ?.use { it.moveToFirst() } ?: false
        } catch (_: Throwable) { false }
    }
}
