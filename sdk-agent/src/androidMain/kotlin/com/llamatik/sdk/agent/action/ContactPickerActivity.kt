package com.llamatik.sdk.agent.action

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.ContactsContract
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

data class PickedContact(val name: String, val number: String)

/**
 * Transparent activity that shows the system contact picker and returns the one contact the
 * user chose. Reading the returned URI works without READ_CONTACTS because the picker grants
 * temporary access to it.
 */
class ContactPickerActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return // picker already launched; result arrives below
        val intent = Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)
        runCatching { startActivityForResult(intent, REQUEST_PICK) }
            .onFailure { complete(null) }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        val contact = if (resultCode == RESULT_OK && uri != null) {
            runCatching {
                contentResolver.query(
                    uri,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ),
                    null, null, null,
                )?.use {
                    if (it.moveToFirst()) PickedContact(it.getString(0).orEmpty(), it.getString(1).orEmpty()) else null
                }
            }.getOrNull()
        } else null
        complete(contact)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) complete(null) // no-op when already completed
    }

    private fun complete(contact: PickedContact?) {
        pending?.complete(contact)
        finish()
    }

    companion object {
        private const val REQUEST_PICK = 1
        private const val TIMEOUT_MS = 120_000L

        @Volatile
        private var pending: CompletableDeferred<PickedContact?>? = null

        suspend fun pick(context: Context): PickedContact? {
            val deferred = CompletableDeferred<PickedContact?>()
            pending = deferred
            context.startActivity(
                Intent(context, ContactPickerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return try {
                withTimeoutOrNull(TIMEOUT_MS) { deferred.await() }
            } finally {
                if (pending === deferred) pending = null
            }
        }
    }
}
