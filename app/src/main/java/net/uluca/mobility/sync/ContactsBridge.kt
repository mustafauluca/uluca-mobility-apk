package net.uluca.mobility.sync

import android.content.ContentProviderOperation
import android.content.Context
import android.provider.ContactsContract
import org.json.JSONArray
import org.json.JSONObject

data class DeviceContact(
    val fullName: String,
    val phone: String,
    val email: String,
    val categoryName: String
)

/**
 * Reads phone contacts for backup and writes server CardDAV/API contacts
 * directly into the Android Contacts app.
 */
object ContactsBridge {
    fun readLocalContacts(context: Context): List<DeviceContact> {
        val list = mutableListOf<DeviceContact>()
        val resolver = context.contentResolver
        val cursor = resolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            null,
            null,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
        ) ?: return list

        cursor.use { c ->
            val nameIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (c.moveToNext()) {
                val name = c.getString(nameIdx) ?: continue
                val phone = c.getString(numIdx) ?: continue
                list.add(DeviceContact(name, phone, "", "Genel"))
            }
        }
        return list
    }

    fun upsertFromServer(context: Context, contactsJson: JSONArray): Int {
        var inserted = 0
        for (i in 0 until contactsJson.length()) {
            val item: JSONObject = contactsJson.getJSONObject(i)
            val fullName = item.optString("fullName")
            val phone = item.optString("phone")
            if (fullName.isBlank() || phone.isBlank()) continue

            val ops = ArrayList<ContentProviderOperation>()
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null)
                    .build()
            )
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE
                    )
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, fullName)
                    .build()
            )
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE
                    )
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, phone)
                    .withValue(
                        ContactsContract.CommonDataKinds.Phone.TYPE,
                        ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                    )
                    .build()
            )
            context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            inserted++
        }
        return inserted
    }
}
