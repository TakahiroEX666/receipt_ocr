package com.aksonocr.receipt.ai

/** Prompt sent with the cropped receipt image. Kept in one place so local/AI agree on fields. */
object ReceiptPrompt {

    val TEXT = """
You are a receipt extraction engine for Thai shop and restaurant receipts.

Read the attached cropped receipt image and return ONE JSON object, nothing else.
Do not use markdown fences, do not add commentary.

Schema:
{
  "merchant": string,            // shop / company name as printed
  "date": string|null,           // ISO "YYYY-MM-DD" (Buddhist year -> subtract 543), or null
  "time": string|null,           // "HH:MM" 24h, or null
  "currency": string,            // "THB" unless the receipt says otherwise
  "items": [                     // every purchased line, in printed order
    {"name": string, "qty": number|null, "unitPrice": number|null, "amount": number}
  ],
  "subtotal": number|null,       // before VAT / discount / service charge
  "vat": number|null,
  "discount": number|null,
  "serviceCharge": number|null,
  "total": number,               // the amount actually paid
  "taxId": string|null,          // 13-digit tax id if printed
  "paymentMethod": string|null   // "cash" | "card" | "QR" | ... if printed
}

Rules:
- Copy numbers exactly as printed (no rounding, no currency symbols, "." as decimal separator).
- Never invent an item, a price or a total. If something is unreadable, omit the item or use null.
- "amount" of an item is the line total after its own discount.
- If the receipt prints "VAT included", still report the VAT amount printed and the subtotal printed.
- A line that is only a discount, a service charge, a rounding line or a payment line is NOT an item.
""".trimIndent()
}
