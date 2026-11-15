# Learn Karbi Language — Karbi Voice Assistant & Talk Aurelia

An educational Android and web application designed to help learners practice the **Karbi language** alongside **English** and **Assamese** through interactive translation, voice playback, and offline AI conversation.

> **Disclaimer:** This application has been developed for personal learning and educational purposes, particularly to facilitate learning the Karbi language at one's own convenience and pace. It is not intended for commercial use, promotion, or any purpose that may harm, offend, disrespect, or discriminate against any individual, community, or group.

## Download & Try

* **Android APK (Latest Release):** [Download from GitHub Releases](https://www.google.com/search?q=https://github.com/medhi79/Learn-Karbi-Language/releases/latest)
* **Web App (Browser):** [Open Live Web Version](https://www.google.com/search?q=https://medhi79.github.io/Learn-Karbi-Language/) *(requires GitHub Pages to be enabled in repository Settings)*

## Screenshots
| Real-Time Interpreter (Home) | Teach Karbi Language | Voice Playback & Thank You |
| :---: | :---: | :---: |
| [screenshots/Screenshot_20261115_224842.jpg] | [screenshots/Screenshot_20261115_224855.jpg] | [screenshots/Screenshot_20261115_224948.jpg] |
| Real-Time Interpreter (Home) | Teach Karbi Language | Voice Playback & Thank You |
| :---: | :---: | :---: |
|  |  |  |

## Features

* **Karbi, English & Assamese Support:** Translate and practice everyday phrases across all three languages.
* **Voice & Auto-Voice Mode:** Listen to spoken responses and practice pronunciation hands-free.
* **Teach Mode:** Add your own words or correct existing Karbi, English, and Assamese translations with pronunciation guides.
* **Talk Aurelia:** Conversational practice mode with local chat persistence.
* **Offline & Cloud AI Modes:** Run completely offline on Android using the `gemma-4-E2B-it.litertlm` model (downloadable directly inside the app's **Settings**), or connect a cloud model when online.

## How to Install the Android APK

1. Open the [Latest Release page](https://www.google.com/search?q=https://github.com/medhi79/Learn-Karbi-Language/releases/latest) on your Android phone.
2. Under **Assets**, tap the `.apk` file to download it.
3. Open the downloaded `.apk` file from your notifications or **Files** app.
4. If Android prompts you, tap **Settings** and enable **Allow from this source** (*Install unknown apps*), then tap **Install**.
5. *(Optional for Offline AI)* Open **Settings** inside the app and tap **Download from Official Source** to fetch the `gemma-4-E2B-it.litertlm` model.

## Repository Contents

* `index.html` — Web interface for Karbi Voice Assistant & Talk Aurelia.
* `MainActivity.kt` / `AndroidManifest.xml` / `build.gradle` — Android wrapper and native offline AI integration.
* `.github/workflows/` — Automated GitHub Actions workflow to build and publish APK releases.
* `screenshots/` — App screenshots displayed in this README (`Screenshot_20261115_224842.jpg`, `Screenshot_20261115_224855.jpg`, `Screenshot_20261115_224948.jpg`).
