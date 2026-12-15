package com.aksonocr.receipt

import android.app.Application
import com.aksonocr.receipt.ai.AiSettingsStore
import com.aksonocr.receipt.ai.SecureKeyStore
import com.aksonocr.receipt.local.LocalReceiptOcr

class ReceiptApp : Application() {

    val settingsStore: AiSettingsStore by lazy { AiSettingsStore(this) }
    val keyStore: SecureKeyStore by lazy { SecureKeyStore(this) }

    @Volatile
    private var localOcr: LocalReceiptOcr? = null

    /** The local OCR sessions cost a few hundred ms to open, so they are opened once. */
    @Synchronized
    fun localOcr(): LocalReceiptOcr = localOcr ?: LocalReceiptOcr(this).also { localOcr = it }
}
