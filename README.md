<div align="center">

# KLIE — Karbi Language Intelligence Engine

**Offline-First Native Android App for Learning & Translating Hills Karbi (`mjw_Latn`)**

![Platform](https://img.shields.io/badge/Platform-Android%20(arm64--v8a)-brightgreen)
![Stack](https://img.shields.io/badge/Stack-Kotlin%20%7C%20Jetpack%20Compose%20%7C%20ML%20Kit%20%7C%20ONNX-7F52FF)
![Core](https://img.shields.io/badge/Core-100%25%20Offline-blue)
![Status](https://img.shields.io/badge/Release-Beta-orange)
[![Downloads](https://img.shields.io/github/downloads/medhi79/KLIE/total?label=APK%20Downloads&color=success)](https://github.com/medhi79/KLIE/releases/tag/klie-latest-apk)

</div>

> **Beta Notice:** Hills Karbi (`mjw`) is a living language with rich regional and cultural nuance. KLIE prioritizes verified linguistic datasets, symbolic SLEEP consolidation, and rule-based grammar over hallucination-prone neural guesses. Use the in-app **Fix** button on any reply to save verified Karbi locally, export/import your JSON database directly on-device, or submit corrections via email.

---

## System Architecture

```text
           User Input (Text / Voice / Offline ML Kit Camera OCR & Objects)
                                        │
                                        ▼
┌─────────────────────────────────────────────────────────────────────────┐
│ Stage 0: Wake Memory — User-Verified Local Overrides                    │
│ • user_corrections.json (Instant In-App "Fix" Priority)                 │
└───────────────────────────────────────┬─────────────────────────────────┘
                                        │ No Exact Override
                                        ▼
┌─────────────────────────────────────────────────────────────────────────┐
│ Stage 1A: Symbolic SLEEP Consolidated Memory                            │
│ • consolidated_memory.json (Auto-induced {SLOT} patterns & roots)     │
│ • Frozen Tier-1 base remains permanently untouched                      │
└───────────────────────────────────────┬─────────────────────────────────┘
                                        │ No Pattern Match
                                        ▼
┌─────────────────────────────────────────────────────────────────────────┐
│ Stage 1B: Deterministic Frozen Core (Bundled Offline)                   │
│ • 1,603 Tier-1 Karbi Lexicon Entries                                    │
│ • 1,237 Verified Parallel Sentences                                     │
│ • 232 Induced KLIE Templates + SOV Grammar Composer                     │
└──────────────────┬───────────────────────────────────┬──────────────────┘
                   │ Verified Match                    │ Unseen Word / Novel Clause
                   ▼                                   ▼
            Instant Output          ┌──────────────────────────────────────────┐
               (< 5 ms)             │ Stage 2: Last-Option Grammar Pipeline    │
                                    │ • English Syntax Proof (POS First)       │
                                    │ • Hills Karbi SOV + Tense / Light-Verb   │
                                    │ • Inline Disclaimer for Unseen Loanwords │
                                    │ • Optional Gemini Hybrid English Parse   │
                                    └────────────────────┬─────────────────────┘
                                                         ▼
┌─────────────────────────────────────────────────────────────────────────┐
│ Companion Indic, Speech & Corrections DB Layer                          │
│ • On-Demand IndicTrans2 200M INT8 (9 Companion Indic Languages)         │
│ • Native Android English TTS + Optional Paradee-8M & Assamese TTS       │
│ • Direct On-Device JSON Export/Import + Email Feedback (Zoho Mail)      │
└─────────────────────────────────────────────────────────────────────────┘
```

---

## Core Features

| Feature | Details |
| :--- | :--- |
| **Pure Native Android UI** | Built with Kotlin, Jetpack Compose, and Material 3—no WebView or HTML wrappers. |
| **Frozen Verified Core + Last-Option Grammar** | Translates offline using verified lexicon entries, sentences, and templates. For unseen words (like place names or modern loanwords), English syntax proves each word's role first, applies Hills Karbi SOV + light-verb morphology, and shows a compact inline disclaimer. |
| **Symbolic SLEEP Consolidation** | Inspired by Wake/Sleep continual learning, KLIE keeps your Tier-1 database permanently frozen while consolidating saved **Fix** edits into reusable `{SLOT}` templates and learned vocabulary (`consolidated_memory.json`). |
| **Offline ML Kit Camera Scan** | Captures printed text (OCR) or identifies objects offline via Google ML Kit and passes clean English directly into KLIE's verified Karbi grammar pipeline. |
| **Direct Corrections DB Access** | View, edit, delete, **Save JSON** to your device, **Import JSON** from storage, or email corrections strictly to `klie.app.feedback@zohomail.in`. |
| **Separated Native & Neural Voices** | Uses native Android English TTS for English bubbles, paired with optional offline neural voices (gender & speed controls) for Karbi and Assamese. |
| **Streamlined Top Bar & Menu (`≡`)** | Keeps only **Hybrid Mode**, **Auto Speaker**, and **`≡`** in the top bar—housing Languages/Voices, 8 Chat Themes, Day/Night Mode, Corrections DB & SLEEP, and Clear Chat. |

---

## On-Demand Optional Models

Core Hills Karbi translation, grammar fallback, SLEEP memory, and ML Kit Camera OCR/Object Scan work offline out of the box. Optional companion modules download inside **Menu (`≡`) → Languages, Models & Voices**:

| Model | Role | Approx. Size | License |
| :--- | :--- | :---: | :--- |
| **IndicTrans2 200M INT8** | Companion Indic translations (Assamese, Hindi, Bengali, etc.) | ~219 MB | MIT (AI4Bharat) |
| **Paradee-8M v1.3** | Offline Karbi speech synthesis | ~8.5 MB | Apache 2.0 |
| **Indic Tiny TTS (Assamese)** | Offline Assamese Female & Male speech (`as_F` / `as_M`) | ~91 MB | CC-BY-4.0 / MIT |

---

## Installation (`arm64-v8a`)

1. Open [**KLIE Releases**](https://github.com/medhi79/KLIE/releases/tag/klie-latest-apk) on your Android device.
2. Download and install **`KLIE-arm64.apk`** (allow **Install unknown apps** if prompted).
3. Launch **KLIE**—offline Karbi translation, grammar fallback, SLEEP consolidation, and Camera OCR/Object Scan work immediately.
4. *(Optional)* Open **Menu (`≡`) → Languages, Models & Voices** to download **IndicTrans2 ONNX** or offline neural voices.

---

## Purpose & Licensing

KLIE is developed strictly for **educational and personal learning purposes**. Anyone learning or studying Hills Karbi may use it freely; commercial resale or redistribution for profit is not permitted.

All third-party open-source libraries and downloadable models remain governed by their respective upstream licenses—see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
