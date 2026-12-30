<div align="center">

# 🐱📸 Ultra 60 Fastcam

**แก้ช้า! แก้แลค! กดชัตเตอร์ปุ๊บ ติดปั๊บ — กล้อง CameraX + Camera2 `LEVEL_3` ตัวจิ๋วสำหรับ TCL NXTPAPER 60 Ultra (`MT6878`)**
*Zero-lag CameraX + Camera2 `LEVEL_3` camera app (~12 MB) built to eliminate shutter lag on TCL NXTPAPER 60 Ultra (`MT6878`).*

<img src="./assets/promo_poster.jpg" alt="Ultra 60 Fastcam Promo Poster by MaewMao (Catnip Edition)" width="440" />

[![Release](https://img.shields.io/badge/version-v1.8.3%20%7C%201.8.3--en-4f8cff?style=for-the-badge)](https://github.com/Drunkatz/ultra-60-fastcam/releases/latest)
[![Size](https://img.shields.io/badge/APK-~13%20MB%20(vs%20126.5%20MB)-22c55e?style=for-the-badge)](https://github.com/Drunkatz/ultra-60-fastcam/releases/latest)
[![OTA](https://img.shields.io/badge/GitHub%20OTA-Built--in-fbbf24?style=for-the-badge)](https://github.com/Drunkatz/ultra-60-fastcam/releases/latest)
[![Follow Page](https://img.shields.io/badge/Facebook-แมวเมาเล่าเรื่อง-1877F2?style=for-the-badge&logo=facebook)](https://www.facebook.com/maewmaolao)

</div>

---

## 📥 ดาวน์โหลด & ติดตั้ง / Download & Install

ไปที่หน้า **[Releases ล่าสุด / Latest Release](https://github.com/Drunkatz/ultra-60-fastcam/releases/latest)** และเลือกไฟล์ติดตั้งตามภาษาที่ต้องการ (Android 10+, ติดตั้งคู่กับแอพกล้องเดิมได้ไม่ทับกัน):

| ภาษา / Language | เวอร์ชัน / Version | ไฟล์ติดตั้ง / Installer |
| --- | --- | --- |
| 🇹🇭 **ภาษาไทย (Thai)** | `v1.8.3` | [`Ultra60-Fastcam-v1.8.3-signed.apk`](https://github.com/Drunkatz/ultra-60-fastcam/releases/download/v1.8.3/Ultra60-Fastcam-v1.8.3-signed.apk) |
| 🇬🇧 **English (Forced EN UI)** | `v1.8.3-en` | [`Ultra60-Fastcam-v1.8.3-en-signed.apk`](https://github.com/Drunkatz/ultra-60-fastcam/releases/download/v1.8.3/Ultra60-Fastcam-v1.8.3-en-signed.apk) |

---

## 🔥 ฟีเจอร์เด่น / Key Features

แอพกล้องติดเครื่อง `com.tcl.camera` หนักถึง **126.5 MB** พ่วง TFLite / Style Transfer / FFmpeg / telemetry ทำให้กดชัตเตอร์หน่วงและรอ post-process นาน — **Ultra 60 Fastcam** ตัดของหนักออกหมด เหลือแค่ **~13 MB** วิ่งตรงเข้า Camera2 `LEVEL_3` แบบคลีนๆ!
*Stock `com.tcl.camera` is 126.5 MB with TFLite, Style Transfer, FFmpeg, and telemetry. Ultra 60 Fastcam strips all bloat down to ~13 MB talking straight to Camera2 `LEVEL_3`.*

- ⚡ **FAST Mode (แก้ช้า แก้แลค):** บังคับ `MINIMIZE_LATENCY` บนกล้องหลัง (`ZSL-Reproc: NO`) และ `ZSL` บนกล้องหน้า + ปิด Scene AI + บันทึกไฟล์แบบ **Async Background IO (2 Threads)** / *Non-blocking async saves with tuned ISP modes.*
- ⭐ **`LONG⭐` Mode (Long Exposure, ∞ Focus, สูงสุด 60 นาที):** เปิดหน้ากล้องจำลองได้นาน **`10s / 30s / 1m / 5m / 15m / 30m / 60m`** แบบ constant-memory + ล็อกโฟกัส ∞ อัตโนมัติ + เลือก 4 อัลกอริทึม **`STARS / TRAILS / SMOOTH / FIREWORKS`** + Hot-Pixel NR + บันทึก **Time-Lapse MP4** ในตัว! / *Streaming bulb stacker up to 1 hour with 4 composition algorithms, infinity focus lock, hot-pixel NR, and built-in H.264 Time-Lapse MP4.*
- 🧬 **`MULTIEXP` Mode (Multiple Exposure + เส้นกะ `9×9`):** ถ่ายซ้อน `2–5` ช็อต พร้อม 4 โหมดผสมภาพ **`SCREEN / LIGHTEN / AVERAGE / MULTIPLY`**, Ghost Overlay ปรับความโปร่งแสงได้, ปุ่ม `UNDO / SAVE`, และอัปเกรดเส้นตารางเป็น **`OFF / 3×3 / 9×9`**! / *Multi-shot double exposure with live ghost overlay and 9×9 composition grid.*
- 🌄 **`PANO` Mode (Multi-Shot Panorama, ↔ / ↕):** ถ่ายหลายช็อตแล้วประกอบภาพด้วยไปป์ไลน์จาก **[`samuelesm/Panorama-Algorithm`](https://github.com/samuelesm/Panorama-Algorithm)** — **Spherical Projection Warp + BRIEF-like Feature Matching + RANSAC Translation Alignment + Linear Drift Correction + 4-Channel Float Accumulator Feather Blending (`blendWidth=50`)** + Ghost Edge Guide (ซูมได้ก่อนเริ่ม, **ล็อกซูมอัตโนมัติ**ระหว่างถ่าย)
- 🌀 **`SWEEP` Mode (Sweep Panorama, ↔ / ↕):** กวาดกล้องต่อเนื่องแบบ keyframe-gated (ตัดเฟรมซ้ำอัตโนมัติ) แล้วประกอบภาพด้วยไปป์ไลน์ Spherical Warp + Feature/RANSAC + Drift Correction + Auto-Crop แบบ pure Java ไม่มี OpenCV บวม! (ซูมได้ก่อนเริ่ม, **ล็อกซูมอัตโนมัติ**ระหว่างกวาด)
- 🎚️ **Continuous Zoom Dial (`1.0× – 6.0×`):** หมุน/เลื่อนซูมละเอียด `0.01×` ซิงก์กับปุ่ม `1× / 2× / 3× / 6×` และ Pinch-to-Zoom ครบทุกโหมด (คงค่าระยะซูมข้ามโหมดไม่ดีดกลับ!) / *Smooth 0.01× zoom dial preserved across mode switches.*
- 🏃 **ACTION Mode:** ล็อกชัตเตอร์ไว **`1/500s`** + ปิด NR/Edge หยุดทุกความเคลื่อนไหว / *Freezes fast motion with minimal processing lag.*
- 🔬 **SUPER MACRO Mode:** สไลเดอร์ปรับระยะโฟกัสใกล้สุด พร้อมปุ่มลัด `CLOSE / 15cm / 30cm / AF / 🔦` + OIS / *Manual close-focus control with quick distance presets and torch.*
- 🌈 **In-App HDR Fusion (3-Frame ±EV):** รวมภาพ 3 เฟรม (`±4 / ±6 / ±8 EV`) ด้วย LUT single-pass เร็วๆ ไม่ง้อ OEM Extension / *Fast LUT-based exposure fusion with configurable strength.*
- 🌙 **In-App Night Stack (3–4 Frames + OIS):** ซ้อนเฟรมลด noise พร้อม Shadow Lift / *Handheld multi-frame low-light stacking using hardware OIS.*
- 📐 **HiRes JPEG (`12.6 MP` / `8.0 MP`):** สลับ **`9.4M` (เร็วสุด)** ↔ **`12.6M` (`4096×3072` หลัง / `3264×2448` หน้า)** / *Unlocks full 4:3 HiRes stream.*
- 🧪 **RAW (`.dng`) Mode (`LEVEL_3`):** ถ่ายไฟล์ `.dng` ดิบ `4096×3072` (12.6 MP) / `3264×2448` (8.0 MP) ผ่าน `DngCreator` ไม่ผ่าน Denoise/Sharpen / *True uncompressed DNG capture.*
- 🎛️ **PRO MANUAL (+ MF):** `ISO 100–19200` · `Shutter 1/10000s–0.40s` · `EV -12..+12` · `WB` · **Manual Focus (`MF` cm/m/∞)** ปรับสดไม่ต้อง re-bind / *Full live manual controls.*
- 💧 **Custom Watermark + Timestamp:** อัปโหลดโลโก้ PNG/JPG/WebP, ตั้งข้อความเอง, **8 รูปแบบ DMY/YMD**, **6 ฟอนต์**, **6 ตำแหน่งวาง** (0 overhead เมื่อปิด) / *Logo, text, date formats, fonts, placement, opacity, dark backing.*
- 🎬 **VIDEO (`1080p / 4K`)** + **Burst Shot** + **Volume Shutter** + **Camera2 Probe (`i`)** + **Speed Telemetry HUD (`ms`)**
- 🔄 **GitHub OTA Update:** เช็กเวอร์ชันใหม่อัตโนมัติ (ตัว `-en.apk` เลือกโหลด `-en.apk` ให้อัตโนมัติ!) / *Built-in flavor-aware GitHub Releases update checker.*

---

## ✨ ถ่ายไวแล้ว... อยากรูปสวยจัดเต็ม? / Want Enhanced Photos?

1. **ถ่ายให้เร็วที่สุด / Shoot with zero lag:** **Ultra 60 Fastcam**
2. **แต่งภาพให้สวยจัดเต็ม / Enhance with AI & Detail-Preserving Pipeline:** 👉 **[Maewmao Photo Enhancer](https://github.com/Drunkatz/maewmao-photo-enhancer)** (Upscale 2×/4×, Auto Level, Denoise, 4-Corner Lens Distortion Fix, Batch Watermark!)

---

## 🔬 ผล Camera2 Probe จริงบน TCL T951K (`mt6878`)

| รายการ / Spec | ID 0 (BACK) | ID 1 (FRONT) |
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
*No thanks needed — just follow our page **MaewMao Lao Ruang** on Facebook!*

*(หมายเหตุ: **แมวเมา** = เมา **Catnip** แคทนิปแมว 100% 🐱)*

</div>
