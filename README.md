# receipt_ocr — ใบเสร็จ (AI-first, local fallback)

แอปสแกนใบเสร็จ/ใบกำกับภาษีแยกจากสลิป **โดยเจตนา** (คนละ permission profile, คนละ flow)

## แนวคิด

1. **ตรวจการวางกระดาษก่อน** — `PaperGate` ตรวจ 4 อย่างจากเฟรมย่อ 400px (ไม่ OCR):
   ขอบกระดาษครบ · เอียง < 10° · เบลอ (Laplacian variance) · แสงจ้า/เงา (อัตราส่วนพิกเซล)
2. **ถ่าย → ตัดขอบ (perspective warp) → ย่อด้านยาว ≤1600 → JPEG q85**
3. **AI ก่อน** (Gemini / OpenAI-compatible เช่น OpenRouter) — ส่งเฉพาะ crop
4. **Local fallback** — det.onnx + rec.onnx (Akson) แล้ว `ReceiptRows` จับคู่บรรทัด→รายการ
5. **ด่านเลข**: `ReceiptValidator` — ยอดไม่ลงตัว = DRAFT (AI ไม่มีสิทธิ์ข้ามด่าน)

## โครงสร้าง

```
app/src/main/java/com/aksonocr/receipt/
  capture/  GrayImage · Geometry(Quad/Homography) · PaperGate · PerspectiveWarp · Bitmaps
  ai/       AiSettings(AiPresets) · GeminiClient · OpenAiCompatibleClient · AiReceiptParser
            SecureKeyStore (Keystore AES-GCM) · AiSettingsStore · UrlConnectionTransport
  model/    Receipt · ReceiptValidator · ReceiptJson
  local/    LocalReceiptOcr · ReceiptRows
  core/     ก็อปจาก scan_ocr_akson-main (det / rec / domain / text / util)
  ui/       MainActivity · CaptureOverlayView · SettingsActivity · ResultActivity
```

## ตั้งค่า AI

- หน้า **ตั้งค่า AI**: เลือก provider (Gemini / OpenRouter / Custom) → Base URL + Model → ใส่ API key
- API key เก็บแบบเข้ารหัสด้วย Android Keystore (AES-GCM) — ไม่อยู่ใน APK, repo หรือ log
- ค่าเริ่มต้น: **ออฟไลน์เท่านั้น** (ยังไม่ส่งภาพออก) — ต้องติ๊กยินยอม + ใส่คีย์ก่อน
- ⚠ DeepSeek API (`deepseek-chat`) ยังไม่รับรูป → ใช้ OpenRouter ไปโมเดล vision หรือ Gemini

## Build

CI: Actions → **Android Manual Build (receipt)** → Run workflow (เหมือนแอปสลิป: manual เท่านั้น)

## Tests

```bash
gradle testDebugUnitTest
```

ครอบ: PaperGate (otsu/sharpness/geometrii), Homography/Warp, ReceiptValidator, AI parser/client,
ReceiptRows
