package com.aksonocr.receipt.model

import kotlinx.serialization.Serializable

@Serializable
data class ReceiptItem(
    val name: String,
    val qty: Double? = null,
    /** Weight or pack unit printed with the quantity: "กก", "ชิ้น". */
    val unit: String? = null,
    val unitPrice: Double? = null,
    val amount: Double,
    /** The printed line the item was read from — the evidence used to verify an AI answer. */
    val sourceLine: String? = null,
)

@Serializable
data class Receipt(
    val merchant: String? = null,
    val date: String? = null,
    val time: String? = null,
    val currency: String = DEFAULT_CURRENCY,
    val items: List<ReceiptItem> = emptyList(),
    val subtotal: Double? = null,
    val vat: Double? = null,
    val discount: Double? = null,
    val serviceCharge: Double? = null,
    val total: Double? = null,
    val taxId: String? = null,
    val paymentMethod: String? = null,
    val source: String = SOURCE_UNKNOWN,
    val rawText: String? = null,
    /** Printed rows whose meaning could not be settled — the gate keeps these a draft. */
    val ambiguousLines: List<String> = emptyList(),
) {
    companion object {
        const val DEFAULT_CURRENCY = "THB"
        const val SOURCE_AI = "ai"
        const val SOURCE_LOCAL = "local"
        const val SOURCE_UNKNOWN = "unknown"
    }
}
