package com.aksonocr.receipt.model

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object ReceiptJson {
    private val pretty = Json {
        prettyPrint = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun encode(receipt: Receipt): String = pretty.encodeToString(receipt)
}
