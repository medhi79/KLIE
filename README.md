<div align="center">

# 🏔️ Native Karbi LL-Bot (KLIE)
### Offline Hills Karbi (`mjw`) AI Translator, Visual Scanner & Language Learning App

[![Total Downloads](https://img.shields.io/github/downloads/medhi79/Learn-Karbi-Language/total?style=for-the-badge&logo=android&color=2E7D32&label=Total%20Downloads)](https://github.com/medhi79/Learn-Karbi-Language/releases)
[![Latest APK Downloads](https://img.shields.io/github/downloads/medhi79/Learn-Karbi-Language/klie-latest-apk/total?style=for-the-badge&logo=github&color=1565C0&label=APK%20Downloads)](https://github.com/medhi79/Learn-Karbi-Language/releases/tag/klie-latest-apk)
[![Release Status](https://img.shields.io/github/v/release/medhi79/Learn-Karbi-Language?include_prereleases&style=for-the-badge&color=EF6C00&label=Beta%20Release)](https://github.com/medhi79/Learn-Karbi-Language/releases)
[![Offline ONNX](https://img.shields.io/badge/Runtime-ONNX%20INT8%20%2B%20SQLite-6A1B9A?style=for-the-badge)](#system-architecture)

[**⬇️ Download Latest Android APK (`arm64-v8a`)**](https://github.com/medhi79/Learn-Karbi-Language/releases/tag/klie-latest-apk) • [**👍 React & Leave Feedback on Releases**](https://github.com/medhi79/Learn-Karbi-Language/releases)

</div>

---

> ### ⚠️ Beta Development & Cultural Respect Notice
> * **Beta Stage:** **Native Karbi LL-Bot (KLIE)** is currently in active **Beta development**. Because Hills Karbi (`mjw`) is a rich, low-resource language, automated translations, word breakdowns, and visual descriptions **can make mistakes**.
> * **No Harm or Discrimination:** This project has **no intention to cause any harm, offense, or discrimination** against any individual, dialect, or community.
> * **Purpose — One Family:** This app is built solely to help learners and native speakers understand each other, bridge communication gaps, and enjoy warm, respectful, and friendly conversations together with good health—as one family.
> * **Help Improve Accuracy:** If you spot an inaccurate translation, use the in-app **Fix (`✏️`)** button to save the verified Karbi phrase locally and send corrections directly via the top-bar **Feedback** button.

---

## ✨ Key Features

| Module | Capability | Offline Engine |
| :--- | :--- | :--- |
| **💬 Hybrid Translator** | Bidirectional English (`en`) ⇄ Hills Karbi (`mjw`) translation following **Subject–Object–Verb (SOV)** grammar order. | Instant `<5 ms` SQLite lookup + `MiniMind-3V` INT8 neural fallback |
| **📷 Visual Scan** | Select photos of everyday objects, food, or signs to identify and describe them in Hills Karbi. | `SigLIP2` (`256×256`) + `MiniMind-3V` multimodal ONNX |
| **📚 SOV Drills** | Interactive sentence flashcards and practice drills with audio pronunciation. | `klie_linguistic.db` (`parallel_sentences`) + Android TTS |
| **📖 Offline Lexicon** | Fast prefix and keyword dictionary search across curated Karbi vocabulary and user-verified overrides. | Indexed SQLite (`lexicon` & `user_corrections`) |
| **✏️ Direct Feedback Loop** | Edit any translation inside the app and send `karbi_corrections.json` directly via Email/Chat or GitHub Issues. | Local SQLite + `FileProvider` exporter |

---

## 🏗️ System Architecture

~~~mermaid
flowchart TD
    A[User Input: Text / Image] --> B{Input Type?}

    B -->|English or Karbi Text| C[Stage 1: SQLite Lookup<br/>klie_linguistic.db]
    C --> D{Exact Match in<br/>user_corrections / parallel_sentences / lexicon?}
    D -->|Yes - < 5 ms| E[Return Verified EN + MJW Output]

    D -->|No - Novel Phrase| F[Stage 2: Pure Kotlin BPE Tokenizer<br/>tokenizer.json]
    F --> G[embed_tokens_int8.onnx]

    B -->|Gallery Image 256x256| H[vision_encoder_int8.onnx<br/>SigLIP2 + Projection]
    H --> I[Concatenate Image + Prompt Embeddings]
    G --> I

    I --> J[minimind_lm_int8.onnx<br/>Autoregressive INT8 Decoder]
    J --> K[Structured Output: EN + Hills Karbi MJW]

    E --> L[Android UI: Card + TTS Audio]
    K --> L
    L -->|User Taps Fix ✏️| M[(Save to user_corrections<br/>& Send karbi_corrections.json)]
    M -.-> C
~~~

### Bundled On-Device Assets (`app/src/main/assets/`)

| File Path | Role | Format |
| :--- | :--- | :--- |
| `klie_linguistic.db` | Unified lexicon, parallel sentences, and user corrections | SQLite 3 |
| `models/minimind_3v/embed_tokens_int8.onnx` | Token embedding lookup graph | INT8 Quantized ONNX |
| `models/minimind_3v/minimind_lm_int8.onnx` | Fine-tuned Hills Karbi language decoder (`~65M` params) | INT8 Quantized ONNX |
| `models/minimind_3v/vision_encoder_int8.onnx` | `SigLIP2-base-patch32-256` visual feature encoder | INT8 Quantized ONNX |
| `models/minimind_3v/tokenizer.json` | BPE vocabulary and special chat tokens | Hugging Face JSON |

---

## 📲 Installation (Android)

1. Open the [**Releases Page**](https://github.com/medhi79/Learn-Karbi-Language/releases/tag/klie-latest-apk).
2. Download **`KLIE-Karbi-LLBot-arm64.apk`** on your Android device (`Android 8.0+`, `arm64-v8a`).
3. Allow **Install from Unknown Sources** when prompted and open **KLIE**.
4. No internet connection or API key is required after installation—all models and databases run 100% offline on your device.
5. Enjoyed testing the Beta? Leave a **`👍`**, **`😄`**, or **`🎉`** reaction on the [**Release Page**](https://github.com/medhi79/Learn-Karbi-Language/releases)!
