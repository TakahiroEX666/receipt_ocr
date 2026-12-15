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
| crop ส่ง AI | ด้านยาว ≤ **1600** (`Bitmaps.CROP_MAX_SIDE`), JPEG **q85** | ตามที่ตกลง: ส่งเฉพาะ crop |
| paperArea | ≥ **0.25** ของเฟรม | กันกระดาษเล็ก/ไกล |
| skew | < **10°** | ตามที่ตกลง |
| sharpness | Laplacian variance ≥ **12** (>=200 samples) | heuristic — ถ้า false → ปรับที่ PaperGate.Config |
| glare | ≥250 ≥ **12%** ของกระดาษ | แสงวาวลบตัวอักษร |
| shadow | ≤40 ≥ **35%** ของกระดาษ | เงาทำให้อ่านไม่ออก |
| edge cut | ขอบ ≤ **2%** ของด้านสั้น | ต้องเห็นขอบครบ (ใช้ทำ warp) |
| AI timeout | **20s** + retry 1 ครั้ง (429/5xx/network) | — |
| ยอดเงิน | เผื่อ **±1.00 บาท** | VAT เพิ่ม/รวมในยอด · ปัดเศษ |
| qty×unit | เผื่อ **±1.00** | — |
| offline default | `DEFAULT_OFFLINE_ONLY = true` | ห้ามส่งภาพออกถ้าผู้ใช้ไม่เปิด |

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
