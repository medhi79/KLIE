<div align="center">

# KLIE — Karbi Language Intelligence Engine

**Offline-First Native Android App for Learning & Translating Hills Karbi (`mjw_Latn`)**

![Platform](https://img.shields.io/badge/Platform-Android%20(arm64--v8a)-brightgreen)
![Stack](https://img.shields.io/badge/Stack-Kotlin%20%7C%20Jetpack%20Compose%20%7C%20ONNX-7F52FF)
![Core](https://img.shields.io/badge/Core-100%25%20Offline-blue)
![Status](https://img.shields.io/badge/Release-Beta-orange)
[![Downloads](https://img.shields.io/github/downloads/medhi79/KLIE/total?label=APK%20Downloads&color=success)](https://github.com/medhi79/KLIE/releases/tag/klie-latest-apk)

</div>

> **Beta Notice:** Hills Karbi (`mjw`) is a living language with rich regional and cultural nuance. KLIE prioritizes verified linguistic datasets and user-saved corrections over raw neural output. Automated translations and companion Indic outputs can make mistakes—use the in-app **Fix** button on any reply to save verified Karbi locally and submit corrections via email.

---

## System Architecture

```text
               User Input (Text / Voice / Camera Photo)
                                  │
                                  ▼
┌────────────────────────────────────────────────────────────────┐
│ Stage 0: User-Verified Local Overrides                         │
│ • user_corrections.json (Instant In-App "Fix" Priority)        │
└────────────────────────────────┬───────────────────────────────┘
                                 │ No Local Override
                                 ▼
┌────────────────────────────────────────────────────────────────┐
│ Stage 1: Deterministic Verified Engine (Bundled Offline)       │
│ • 1,603 Tier-1 Karbi Lexicon Entries                           │
│ • 1,237 Verified Parallel Sentences                            │
│ • 232 Induced KLIE Templates + SOV Grammar Composer            │
└───────────────┬────────────────────────────────┬───────────────┘
                │ Verified Match                 │ Novel Phrase / Photo
                ▼                                ▼
         Instant Output         ┌────────────────────────────────────────┐
            (< 5 ms)            │ Stage 2: On-Demand Offline Neural AI   │
                                │ • MiniMind-3V INT8 (Camera + Karbi LM) │
                                │ • IndicTrans2 200M INT8 (9 Indic Lang) │
                                │ • Optional Gemini Hybrid English Parse │
                                └────────────────────┬───────────────────┘
                                                     ▼
┌────────────────────────────────────────────────────────────────┐
│ Speech & Self-Improving Feedback Layer                         │
│ • Native Android English TTS (en-IN / en-US / en-GB)           │
│ • On-Demand Paradee-8M (Karbi) & Indic Tiny TTS (Assamese)     │
│ • Email-Only JSON Correction Export (Zoho Mail)                │
└────────────────────────────────────────────────────────────────┘
```

---

## Core Features

| Feature | Details |
| :--- | :--- |
| **Pure Native Android UI** | Built with Kotlin, Jetpack Compose, and Material 3 (`~3 MB` APK)—no WebView or HTML wrappers. |
| **Deterministic Hills Karbi Core** | Runs 100% offline immediately using verified lexicon entries, parallel sentences, KLIE templates, and transparent **How It Built This** grammar traces. |
| **In-App Fix & Self-Improving Loop** | Tap **Fix** on any bot message to edit and save a verified Karbi translation locally (`user_corrections.json`). Saved overrides apply immediately and export as JSON strictly via email (`klie.app.feedback@zohomail.in`). |
| **Camera & Gallery Visual Scan** | Capture a photo or pick an image to identify objects offline and translate them into Hills Karbi using **MiniMind-3V INT8**. |
| **Separated Native & Neural Voices** | Uses native Android English TTS for English speech, paired with optional offline neural voices (gender & speed controls) for Karbi and Assamese. |
| **Streamlined Top Bar & Menu (`≡`)** | Keeps only **Hybrid Mode**, **Auto Speaker**, and the **Settings Menu (`≡`)** in the top bar—housing Models & Voices, 8 Chat Themes, Day/Night Mode, Saved Fixes, and Clear Chat. |

---

## On-Demand Offline Models

Models download inside the app (**Menu `≡` → Languages, Models & Voices**) so the APK stays lightweight:

| Model | Role | Approx. Size | License |
| :--- | :--- | :---: | :--- |
| **MiniMind-3V INT8** | Offline Camera Vision Scan & Karbi neural fallback | ~138 MB | Apache 2.0 |
| **IndicTrans2 200M INT8** | Companion Indic translations (Assamese, Hindi, Bengali, etc.) | ~219 MB | MIT (AI4Bharat) |
| **Paradee-8M v1.3** | Offline Karbi speech synthesis | ~8.5 MB | Apache 2.0 |
| **Indic Tiny TTS (Assamese)** | Offline Assamese Female & Male speech (`as_F` / `as_M`) | ~91 MB | CC-BY-4.0 / MIT |

---

## Installation (`arm64-v8a`)

1. Open [**KLIE Releases**](https://github.com/medhi79/KLIE/releases/tag/klie-latest-apk) on your Android device.
2. Download and install **`KLIE-arm64.apk`** (allow **Install unknown apps** for your browser if prompted).
3. Launch **KLIE**—the core Hills Karbi dictionary, verified sentences, and grammar composer work offline immediately.
4. *(Optional)* Open **Menu (`≡`) → Languages, Models & Voices** to download **MiniMind-3V INT8**, **IndicTrans2 ONNX**, or offline voices.

---

## Purpose & Licensing

KLIE is developed strictly for **educational and personal learning purposes**. Anyone learning or studying Hills Karbi may use it freely; commercial resale or redistribution for profit is not permitted.

All third-party open-source libraries and downloadable models remain governed by their respective upstream licenses—see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
