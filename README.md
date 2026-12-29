<div align="center">

# 🐱📸 Ultra 60 Fastcam

**แก้ช้า! แก้แลค! กดชัตเตอร์ปุ๊บ ติดปั๊บ — กล้อง CameraX + Camera2 `LEVEL_3` ตัวจิ๋วสำหรับ TCL NXTPAPER 60 Ultra (`MT6878`)**

<img src="./assets/promo_poster.jpg" alt="Ultra 60 Fastcam Promo Poster by MaewMao" width="440" />

[![Release](https://img.shields.io/badge/version-v1.4.1-4f8cff?style=for-the-badge)](https://github.com/Drunkatz/ultra-60-fastcam/releases/latest)
[![Size](https://img.shields.io/badge/APK-~12%20MB%20(vs%20126.5%20MB)-22c55e?style=for-the-badge)](https://github.com/Drunkatz/ultra-60-fastcam/releases/latest)
[![OTA](https://img.shields.io/badge/GitHub%20OTA-Built--in-fbbf24?style=for-the-badge)](https://github.com/Drunkatz/ultra-60-fastcam/releases/latest)
[![Follow Page](https://img.shields.io/badge/Facebook-แมวเมาเล่าเรื่อง-1877F2?style=for-the-badge&logo=facebook)](https://www.facebook.com/maewmaolao)

</div>

---

## 🔥 ทำไมต้อง Ultra 60 Fastcam?

แอพกล้องติดเครื่อง `com.tcl.camera` หนักถึง **126.5 MB** พ่วง TFLite / Style Transfer / FFmpeg / Filter หลายสิบ MB + telemetry ทำให้กดชัตเตอร์หน่วงและรอ post-process นาน...

**Ultra 60 Fastcam** ถอดของหนักออกหมด เหลือแค่ **~12 MB** วิ่งตรงเข้า **Camera2 `LEVEL_3`** ของ **TCL T951K (`mt6878`)** แบบคลีนๆ!

- ⚡ **แก้ช้า แก้แลคจริง:** กล้องหลัง (`ZSL-Reproc: NO`) บังคับ `MINIMIZE_LATENCY` + ปิด Scene AI / ตัด `NOISE_REDUCTION` & `EDGE` ส่วนเกิน พร้อมเขียนไฟล์แบบ **Async Background IO (2 Threads)** ไม่บล็อกชัตเตอร์
- 🏃 **โหมด `ACTION`:** ล็อกชัตเตอร์ไว **`1/500s`** + ปิด NR/Edge หยุดทุกความเคลื่อนไหว กดแล้วไม่เบลอ
- 🌈 **In-App `HDR` Fusion (3 เฟรม ±EV):** รวมภาพเองด้วย LUT single-pass เร็วๆ (`±4 / ±6 / ±8 EV`, Strength `60%–100%`) ไม่ง้อ TCL Vendor Extension ที่ปิดไว้
- 🌙 **In-App `NIGHT` Stack (3–4 เฟรม + OIS):** ดึง **`OIS: YES`** ของกล้องหลังมาซ้อนเฟรมลด noise พร้อม **Shadow Lift**
- 📐 **ปลดล็อก `12.6 MP` HiRes JPEG:** สลับ **`9.4M` (เร็วสุด)** ↔ **`12.6M` (`4096×3072` หลัง / `3264×2448` หน้า)** เต็มสัดส่วน 4:3
- 🧪 **โหมด `RAW (.dng)` แท้ (`LEVEL_3`):** บันทึกไฟล์ `.dng` ดิบ **`4096×3072` (12.6 MP)** / **`3264×2448` (8.0 MP)** ผ่าน `DngCreator` ไม่ผ่าน Denoise/Sharpen
- 🎛️ **PRO Mode เต็มช่วงฮาร์ดแวร์:** `ISO 100–19200` · `Shutter 1/10000s–0.40s` · `EV -12..+12` · `WB` ปรับสดไม่ต้อง re-bind
- 🎬 **VIDEO (`1080p / 4K`)** + **Burst Shot** (กดค้างชัตเตอร์) + **ปุ่มลด/เพิ่มเสียงถ่ายภาพ** + **Camera2 Probe (`i`)** + **HUD วัดความเร็วสด (`ms`)**
- 🔄 **GitHub OTA Update ในตัว:** เช็กเวอร์ชันใหม่อัตโนมัติจาก Releases และกดอัปเดตได้ในเมนู `⚙`

---

## ✨ ถ่ายไวแล้ว... อยากได้รูปสวยจัดเต็ม?

เราแยกหน้าที่กันชัดเจนเพื่อความเร็วสูงสุด:
1. **ถ่ายให้เร็วที่สุด** ด้วย **Ultra 60 Fastcam** (แก้ช้า แก้แลค ได้ไฟล์คมๆ ทันช็อต)
2. **แต่งภาพให้สวยจัดเต็ม** ด้วย 👉 **[Maewmao Photo Enhancer](https://github.com/Drunkatz/maewmao-photo-enhancer)** (Upscale 2×/4×, Auto Level, Detail-Preserving Denoise, แก้ Distortion 4 มุม, ลายน้ำ Batch!)

---

## 📥 วิธีติดตั้ง

ไปที่หน้า **[Releases ล่าสุด](https://github.com/Drunkatz/ultra-60-fastcam/releases/latest)** แล้วดาวน์โหลด `Ultra60-Fastcam-v1.4.1-signed.apk` ไปติดตั้งบนมือถือ Android 10+ ได้เลย (ติดตั้งคู่กับแอพกล้องเดิมได้ ไม่ทับกัน)

---

## 🔬 ผล Camera2 Probe จริงบน TCL T951K (`mt6878`)

| รายการ | ID 0 (BACK) | ID 1 (FRONT) |
| --- | --- | --- |
| Hardware Level | `LEVEL_3` | `LEVEL_3` |
| Standard JPEG | `3072×3072` (9.4 MP) | `2448×2448` (6.0 MP) |
| **HiRes JPEG / RAW** | **`4096×3072` (12.6 MP)** | **`3264×2448` (8.0 MP)** |
| OIS | `YES` | `NO` |
| ISO / Shutter | `100–19200` / `1/10000s–0.40s` | `100–16000` / `1/10000s–0.40s` |
| ZSL-Reproc | `NO` (`MINIMIZE_LATENCY`) | `YES` (`ZSL`) |
| Vendor Extensions | `NOT EXPOSED` | `NOT EXPOSED` |

---

<div align="center">

<img src="./assets/maewmao_credit.png" alt="8-bit tipsy orange cat holding catnip bottle" width="180" />

**ไม่ต้องการคำขอบคุณใดๆ ขอแค่ติดตามเพจ [“แมวเมาเล่าเรื่อง”](https://www.facebook.com/maewmaolao) ก็เป็นพระคุณยิ่งแล้วครับ 🐾**

</div>
