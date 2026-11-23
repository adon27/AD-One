package com.adone.app.feature.bills.data

import android.content.Context
import com.adone.app.core.util.JsonFileStore
import com.adone.app.feature.bills.domain.BillJson
import com.adone.app.feature.bills.domain.BillsData

/**
 * Storage of Bills & Subscriptions: one JSON file, `files/bills/bills.json` (no database table).
 * "Erase all data" calls [forget]; a backup only has to copy the folder ([FOLDER]) and, after a restore,
 * call [reload] so open screens show the restored data.
 */
object BillsStore {
    /** Folder under the app's files directory that holds everything this feature stores. */
    const val FOLDER = "bills"

    val store = JsonFileStore(
        folder = FOLDER, fileName = "bills.json", empty = BillsData(),
        maxBytes = 4L * 1024 * 1024, decode = BillJson::decode, encode = BillJson::encode,
    )

    /** Erases every bill and payment. Never throws. */
    fun forget(context: Context) = store.forget(context)

    suspend fun reload(context: Context) { store.reload(context) }
}
