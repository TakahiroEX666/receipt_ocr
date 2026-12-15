# STATUS — receipt_ocr (handoff)

> อ่านไฟล์นี้ก่อนทำงานต่อ (โดยเฉพาะหลัง context ถูก compact)
> อัปเดตล่าสุด: **P0–P5 เขียนครบแล้ว (ยังไม่ผ่าน CI build)** — P4a (core) + P1–P3 + UI + tests

## 1. สถานะปัจจุบัน

- โปรเจกต์ใหม่ `receipt_ocr/` แยกจาก `scan_ocr_akson-main/` (**ห้ามแตะแอปสลิป**)
- package `com.aksonocr.receipt` · AGP 8.7.3 · Kotlin 2.0.21 · JDK 17 · compileSdk 35 · minSdk 24
- CI: `.github/workflows/android-manual-build.yml` — **manual เท่านั้น** (workflow_dispatch)
- **ยังไม่ได้ build จริง** — ขั้นต่อไปของผู้ใช้: Save → push → Actions → Run workflow
- 41 unit tests (JVM) เขียนไว้: PaperGate 7 · Geometry/Warp 7 · Validator 9 · Parser 6 · Clients 7 · ReceiptRows 4 + validator/dedupe

## 2. สถาปัตยกรรม (ไฟล์จริง)

```
app/src/main/java/com/aksonocr/receipt/
  capture/
    GrayImage.kt         แทนภาพ 8-bit (pure) + downscaled(maxSide)
    Geometry.kt          Pt · Quad(maxSkewDegrees, scaled) · Homography.solve/apply/rectToQuad
    PaperGate.kt         Otsu → largest bright component → quad + 4 การตรวจ (pure, testable)
    PerspectiveWarp.kt   cropGray / cropArgb (bilinear) + outputSize(maxSide)
    Bitmaps.kt           Android glue: toGray/fromGray/cropToQuad/downscale/encodeJpeg/decodeJpeg(EXIF)
    ImageProxyGray.kt    Y-plane → GrayImage (ไม่ allocate Bitmap ต่อเฟรม)
  ai/
    AiSettings.kt        AiKind · AiPreset · AiPresets (gemini/openrouter/custom) · AiSettings.aiAllowed()
    ReceiptPrompt.kt     พรอมป์ต์ JSON กลาง (ใช้ทั้ง Gemini และ OpenAI-compatible)
    AiReceiptParser.kt   ดึง JSON จากคำตอบ + alias ต่อฟิลด์ + parseNumber/date/time
    HttpTransport.kt     interface + AiOutcome + AiHttp.postJson (retry 429/5xx, ไม่ log key)
    GeminiClient.kt      generateContent + inline_data + x-goog-api-key
    OpenAiCompatibleClient.kt  /chat/completions + Bearer + response_format json_object
    SecureKeyStore.kt    Android Keystore AES-GCM (key ไม่อยู่ใน APK/repo/log)
    AiSettingsStore.kt   SharedPreferences (settings ธรรมดา; key แยกใน SecureKeyStore)
    UrlConnectionTransport.kt  HttpURLConnection
  model/
    Receipt.kt           Receipt · ReceiptItem (kotlinx.serialization)
    ReceiptValidator.kt  ด่านเลข (TOTAL/ITEMS_SUM/ITEM_AMOUNT/NO_MERCHANT/NO_ITEMS/TOTAL_MISSING)
    ReceiptJson.kt       pretty JSON
  local/
    LocalReceiptOcr.kt   det.onnx + rec.onnx → lines
    ReceiptRows.kt       รวมบรรทัดเป็น row → merchant/items/subtotal/vat/total/date/taxId (pure)
  core/                  ก็อปจาก scan_ocr_akson-main (มี comment marker "copied from ...")
    capture/AutoCaptureTimer.kt  นับถอยหลัง 3 วิ (pure, inject clock) → State(ready, remaining, progress, triggered)
  ReceiptApp.kt          Application (settingsStore, keyStore, localOcr() cache)
  ReceiptPipeline.kt     AI ก่อน → fallback local → validator ทั้งสองทาง
  ui/
    MainActivity.kt      CameraX: preview + ImageAnalysis(PaperGate) + overlay + shutter
    CaptureOverlayView.kt วาดขอบกระดาษ (เขียว=พร้อม) ตาม rotation ของเฟรม
    SettingsActivity.kt  provider/URL/model/key/offline/consent
    ResultActivity.kt    แสดง JSON + issues + note + คัดลอก
```

## 3. ค่าที่ "ล็อก" แล้ว (พร้อมเหตุผล)

| เรื่อง | ค่า | เหตุผล |
|---|---|---|
| gate frame | ย่อด้านยาว **400** (`Bitmaps.GATE_MAX_SIDE`) | พอเห็นขอบกระดาษ, เบา |
| paper area | ≥ **0.12** ของเฟรม (เดิม 0.25 — สลิปยาวแคบจริงวัดได้ 0.19–0.22) | ภาพ /receipt |
| saturation | `maxSaturation = 60` (0..255) — pixel สีจัดไม่ใช่กระดาษ | แขน/ผนังเบจสว่างเท่ากระดาษ |
| paper component | **ไม่แตะขอบเฟรม** (interior) + closing **แนวตั้งเท่านั้น** (bridges text) | เดิม component ใหญ่สุดแตะขอบ → EDGE_CUT_OFF ปลอม |
| thresholds | **Otsu + percentiles 60/68/75/82/88/93** → เลือก component interior ที่ใหญ่สุด | ผนังสีเทาอ่อน (180) ใกล้กระดาษ (210) → Otsu เดียวรวมกัน แตะขอบจอ (เคสจริง 2026-12) |
| crop ส่ง AI | ด้านยาว ≤ **1600** (`Bitmaps.CROP_MAX_SIDE`), JPEG **q85** | ตามที่ตกลง: ส่งเฉพาะ crop |
| paperArea | ≥ **0.25** ของเฟรม | กันกระดาษเล็ก/ไกล |
| skew | < **10°** | ตามที่ตกลง |
| sharpness | Laplacian variance ≥ **12** (>=200 samples) | heuristic — ถ้า false → ปรับที่ PaperGate.Config |
| glare | ≥250 ≥ **12%** ของกระดาษ | แสงวาวลบตัวอักษร |
| shadow | ≤40 ≥ **35%** ของกระดาษ | เงาทำให้อ่านไม่ออก |
| edge cut | ขอบ ≤ **2%** ของด้านสั้น | ต้องเห็นขอบครบ (ใช้ทำ warp) |
| auto capture | gate ต้อง "ผ่านต่อเนื่อง" **3 วินาที** (`AutoCaptureTimer.DEFAULT_HOLD_MILLIS`) — ตั้งปิดได้ในหน้า Settings (`autoCaptureSeconds = 0`) | ถือนิ่งไม่ไหว · แต่ **เฟรมเดียวไม่พอ** (กันมือ/เงาผ่าน) |
| AI timeout | **20s** + retry 1 ครั้ง (429/5xx/network) | — |
| ยอดเงิน | เผื่อ **±1.00 บาท** | VAT เพิ่ม/รวมในยอด · ปัดเศษ |
| qty×unit | เผื่อ **±1.00** | — |
| offline default | `DEFAULT_OFFLINE_ONLY = true` | ห้ามส่งภาพออกถ้าผู้ใช้ไม่เปิด |

## 3.5 ตระกูลใบเสร็จที่รองรับ (จาก `/receipt` ตัวอย่าง 14 ใบ — 2026-12)

**หลัก: 7-Eleven / CP All** (ใบเสร็จที่ใช้ประจำ) — รูปแบบที่ต้องรองรับ (มีเทสต์ใน `ReceiptRowsTest`):

```
CP ALL,7-Eleven เพชรเกษม 110 แยก (04498)   <- merchant
TAX#0107542000011 (VAT Included)           <- taxId 13 หลัก + VAT รวมในราคา
Vat Code 04390 P08#E03026000203987
1  น้ำแข็งยูนิค                    12.00    <- คอลัมน์จำนวนนำหน้า + ชื่อ + ราคาท้ายบรรทัด
2  เจเล่บิวตี้ ลิ้นจี่ชั้นพ  @15.00   30.00    <- @unitPrice กลางบรรทัด (qty x unit = amount)
ยอดรวม                           70.00    <- subtotal
1  ส่วนลดโค้ก แฟนต้า สไปรท์          3.00    <- ส่วนลด (มีเลขจำนวนนำหน้า) → บวกสะสม
1  ส่วนลดเจเล่บิวตี้ ต.               8.00
ยอดสุทธิ  4 ชิ้น            59.00    <- total (ตัวเลข "4 ชิ้น" กลางบรรทัดไม่ใช่ยอด)
พร้อมเพย์                      59.00    <- ช่องทางจ่าย (ไม่ใช่ item)
TID#2026111000000005467653604              <- transaction id (ไม่ใช่ taxId)
R#0001942898P2 :7835740  10/11/69 21:05    <- วันที่/time (พ.ศ. 2 หลัก)
บิลนี้ประหยัด 11.00                        <- savings line (ไม่ใช่ยอด)
```

กติกาที่ encode แล้ว:
- `SAVINGS_MARKERS` (ประหยัด/savings) → ไม่เป็น item ไม่เป็น total
- `ยอดรวม` = subtotal · `ยอดสุทธิ` / `รวมทั้งหมด` / `ยอดชำระ` = total
- ส่วนลด/ค่าบริการ **บวกสะสม** (มีหลายบรรทัด)
- `@15.00` = unitPrice · เลขซ้ายสุด = qty · `2 x 45.00` = qty/unit
- ราคาแบบไม่มีทศนิยมรองรับเมื่อมี `฿` (`฿49`)
- taxId ต้องมีคำว่า TAX/ภาษี นำหน้า (กัน TID# ยาว ๆ ถูกตีเป็น taxId)
- เวลาต้องมี `:` (`12.00` คือเงิน ไม่ใช่ 12:00)
- ปี 2 หลัก: ≥ 50 = พ.ศ. (69 → 2026) · < 50 = ค.ศ. (26 → 2026)

**ยังไม่รองรับ (คุยทีหลัง)**: ใบเสร็จเฉพาะร้าน เช่น "ของกอดอร่อยเหาะ"
(ชื่อสินค้าบรรทัดหนึ่ง ราคา ฿49 ท้ายบรรทัด + "1 x ฿49" บรรทัดล่าง — parser อ่านได้roughly แต่ยังไม่มีเทสต์)

## 3.6 ชั้น B — grammar + resolver + cross-check (ทำแล้ว)

แยก **3 ชั้น** ชัดเจน (ตกลงกับ user 2026-12):

| ชั้น | ทำอะไร | ไฟล์ |
|---|---|---|
| **A อ่าน** | det+rec / crop | `core/`, `capture/` |
| **B เงิน** | แปลงบรรทัด → kind/qty/unit/price/amount และ **ตรวจว่ายอดลงตัว** | `parse/RowGrammar.kt` · `parse/MoneyResolver.kt` · `model/ReceiptValidator.kt` |
| **C หมวดหมู่** | "สินค้านี้คืออะไร" — **ยังไม่ทำ** (รอตัดสิน) | — |

### RowGrammar — ไวยากรณ์บรรทัด (6 แบบ + keyword)

```
name                    12.00
1  name                 12.00    ← คอลัมน์จำนวนซ้าย (7-Eleven)
2  name  @15.00         30.00    ← @unitPrice กลางบรรทัด
name  *2  130.00 / 260.00        ← unit / amount (Makro)
name  *3 กก 100.00 / 300.00      ← qty + หน่วย (กก.) + unit / amount
name  2 x 45.00         90.00    ← qty x unit
name  ฿49                        ← เงินจำนวนเต็ม + สัญลักษณ์
```

`RowKind` = ITEM · DISCOUNT · PROMO · FEE · PAYMENT · SAVINGS · SUBTOTAL · TOTAL · VAT · HEADER · UNKNOWN
ลำดับการตรวจ keyword (สำคัญ): SAVINGS → TOTAL → SUBTOTAL → VAT → DISCOUNT → PROMO → **PAYMENT → FEE**

**⚠ บทเรียน**: อย่าใส่ `"1+1"` ในรายการคำโปร — `ThaiText.fold` ตัด `+` ออก → กลายเป็น `"11"` → ทุกบรรทัดที่มีเลข 11 (ราคา/TID/สาขา) เป็น PROMO หมด
และ `"counter service"` มีคำว่า `service` ⇒ ห้ามมี `"service"` เดี่ยวใน FEE + ต้องเช็ค PAYMENT ก่อน FEE

### MoneyResolver — สมการ

```
Σ items + vat + serviceCharge − discount === total   (เผื่อ ±1 บาท · VAT เพิ่ม/รวมในยอด)
```

- ถ้าไม่ลงตัว → `Resolution.reconciled = false` (validator ออก `TOTALS_MISMATCH` / `ITEMS_SUM_MISMATCH`)
- **PROMO ที่มีราคา** หรือบรรทัดที่ชื่อมีคำว่า ส่วนลด/แถม/ฟรี/โปร → เข้า `ambiguousLines` ⇒ `AMBIGUOUS_ROWS` → **DRAFT** (ไม่เดา)
- `discount`/`serviceCharge` **บวกสะสม** หลายบรรทัดได้
- **detail row** (`2.000@ 12.00/PCS`, `*******`) ไม่ใช่ item — OCR มักอ่านปนกับบรรทัด Total
  (เคสจริง BCH: 184.00 ถูกนับเป็น item ที่ 5 → Σ=368 ≠ 184)
- `ReceiptVerifier` แยก `sourceLine` หลายบรรทัด (`name\n24.00\n@12.00/PCS`) เป็นรายบรรทัด
  + ตรวจข้ามบรรทัดข้างเคียงได้ (item หลายบรรทัด)

### B: ความทนทานของ grammar/resolver (รอบ "ทำ B ให้สมบูรณ์")

| เคส | กติกา |
|---|---|
| ชื่อยาวตัดบรรทัด (ชื่อบรรทัดบน ราคาบรรทัดล่าง) | `RowGrammar.joinContinuations` ต่อเป็น item เดียว (amount-only row → name row เหนือ) |
| `คืนสินค้า -12.00` / บรรทัดติดลบ | amount ติดลบ → **discount** (ไม่ใช่ item) + note |
| `ส่วนลด -3.00` | DISCOUNT ใช้ `abs` |
| วันที่เดือนไทย (`22 เม.ย. 69`, `10 พ.ย. 2569`, `1 มกราคม 2569`) | `AiReceiptParser.normaliseDate` รองรับ พ.ศ./ค.ศ. 2 หลัก |
| ยอดไม่ลงตัว | note บอกผลต่าง (`off by 5.00`) เพื่อ debug |

### ReceiptVerifier — "OCR ถูกไหม" (ไม่เชื่อ AI เอง)

- `ReceiptItem.sourceLine` = บรรทัดที่พิมพ์จริง (AI ต้องส่งมา — prompt บังคับ) และ `ReceiptItem.unit`
- `ReceiptVerifier.verify(receipt, lines)` → ต้องเจอ **ทั้งชื่อ (fuzzy ≥ 0.75) และจำนวนเงิน** บนบรรทัดเดียวกัน
- AI path: หลัง AI สำเร็จ → `app.localOcr().read(crop)` → verify → `UNVERIFIED_ITEMS` → **DRAFT**
- ถ้าไม่มี lines (OCR ล้ม) → `available=false` (ข้าม, ไม่บล็อก)

### Tests (เพิ่มในรอบนี้)

`RowGrammarTest` 10 · `MoneyResolverTest` 5 · `ReceiptVerifierTest` 3 · `ReceiptValidatorTest` +2 (AMBIGUOUS_ROWS / UNVERIFIED_ITEMS)

## 4. กติกาความปลอดภัย (ห้ามแก้)

- **AI ไม่มีสิทธิ์ข้าม validator** — `ReceiptValidator` รันทั้งสองทาง (AI และ local)
- **ห้าม log / hardcode API key** — key อยู่ใน Android Keystore (AES-GCM) เท่านั้น
- **consent ก่อนส่งภาพ** — `AiSettings.aiAllowed(hasKey)` = !offlineOnly && consentGiven && configured && hasKey
- **DeepSeek** — API ยังไม่รับรูป ⇒ ใช้ Gemini หรือ OpenRouter/OpenAI-compatible
- **ไม่แตะ `scan_ocr_akson-main`** — core ที่ก็อปมี marker `// copied from scan_ocr_akson-main`

## 5. ขั้นถัดไป (ลำดับ)

1. **build แรกใน CI** → แก้ error ที่เหลือ (คาด: nullability / import เล็กน้อย)
2. ทดสอบ PaperGate บนใบเสร็จจริง → ปรับ `PaperGate.Config` (sharpness/glare เป็น heuristic)
3. ทดสอบ Gemini 1 ใบเสร็จ (consent + key) → ดู JSON ที่Response → ตรวจ `ReceiptValidator`
4. local fallback: วัด `ReceiptRows` กับใบเสร็จจริง (column pairing ยังเรียบง่าย)
5. `Receipt` JSON schema → ตกลงกับ `openjot` import

## 6. Resume protocol (หลัง compact)

1. อ่านไฟล์นี้ + `receipt_ocr/README.md`
2. ถ้า build ล้ม: ดู error ของ `testDebugUnitTest` / `assembleDebug`
3. ก่อนแก้ 1-2 บรรทัด: บอกว่าจะทำอะไร; ถ้าไม่ชัดใช้ `ask_user_question`
4. หลังแก้: balance check (string-aware), ชื่อเทสต์ห้ามซ้ำ, ปิดท้ายด้วยรายการไฟล์ที่ต้อง **Save**
