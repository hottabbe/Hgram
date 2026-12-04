<div align="center">

<img src="docs/images/hgram-banner.svg" alt="Hgram logo" width="720">

# Hgram

**An unofficial Telegram client for Android, forked from [Nagram](https://github.com/NextAlone/Nagram).**

[![Latest release](https://img.shields.io/github/v/release/hottabbe/Hgram?style=flat-square&label=release)](https://github.com/hottabbe/Hgram/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/hottabbe/Hgram/total?style=flat-square)](https://github.com/hottabbe/Hgram/releases)
[![Android](https://img.shields.io/badge/Android-6%2B-3ddc84?style=flat-square&logo=android&logoColor=white)](#compatibility)
[![License](https://img.shields.io/badge/license-GPL--3.0-blue?style=flat-square)](LICENSE)

[![RU](https://img.shields.io/badge/RU-Русский-2f81f7?style=flat-square)](README.md)
[![EN](https://img.shields.io/badge/EN-English-2f81f7?style=flat-square)](README.en.md)

[**Download APK**](https://github.com/hottabbe/Hgram/releases/latest) ·
[All releases](https://github.com/hottabbe/Hgram/releases) ·
[Update channel](https://t.me/hgram_updates) ·
[Report an issue](https://github.com/hottabbe/Hgram/issues) ·
[Русский](README.md)

</div>

> [!IMPORTANT]
> Install a signed APK from **Releases**. Choose `arm64-v8a` for most modern phones, or `armeabi-v7a` for an older 32-bit device if the release includes it.

Hgram adds on-device voice transcription and photo OCR, compact albums, and separate controls for chats, feeds, networking, and privacy. These features are grouped under **Settings → N settings → Hgram settings**.

## What Hgram adds to Nagram

| Section | What Hgram adds |
|---|---|
| **Chats** | Merge sequences of short messages into an expandable bubble while keeping the originals. Summarize long messages in private chats through OpenRouter with your own API key, model, word-count threshold, and system prompt. |
| **Feed and albums** | Compact parallax albums for photos, videos, and GIFs. Swipe to change items or tap to open the current item in the native media viewer. Collapse similar posts, obvious ads, and clickbait, and set your own keyword list. |
| **Audio and voice** | Volume leveling in the built-in player. Offline transcription for voice and round video messages using Vosk (Russian and English), sherpa‑onnx (Zipformer RU), or GigaAM v3 (INT8). Models are downloaded separately and audio is processed on-device. |
| **Photos and files** | Long-press a photo in the viewer to recognize and select Russian or English text on-device. When sending files, Hgram can remove metadata from JPEG, PNG, and WebP files and assign neutral filenames. For HEIC and video, only the filename changes; metadata is retained. |
| **Privacy** | Flip the phone face down to hide the interface content. Open the hidden space with a decoy PIN that you can set after enabling the main passcode. Screenshots in chats and channels are configurable. |
| **Network and transfers** | Weak network mode prioritizes text. Set separate upload and download concurrency, and enable faster reconnection when changing networks. |
| **Notifications and interface** | Choose a notification preview style, silently update repeated notifications from the same sender, limit heavy animations during scrolling, use the display’s maximum refresh rate, and tune haptic feedback per action. |

OpenRouter summaries use an external service: message text is sent to the selected model. Speech recognition and photo OCR run locally once their models are downloaded.

## Quick start

1. Download the matching APK from the [latest release](https://github.com/hottabbe/Hgram/releases/latest), install Hgram, and sign in to Telegram.
2. Open **Settings → N settings → Hgram settings**.
3. To transcribe voice messages, open **Recognition**, enable voice transcription, select an engine, and download the model.
4. To swipe through media in chats, enable **Compact albums** under **Feed**.

## Build

Install JDK 17 or 21, Android SDK 36, Build Tools 36.0.0, NDK `27.2.12479018`, and CMake `3.22.1`. Use the repository’s Gradle Wrapper.

```bash
git submodule update --init --recursive
curl -fL https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.1/sherpa-onnx-2.0.1-rknn.aar \
  -o TMessagesProj/lib/sherpa-onnx-2.0.1-rknn.aar
echo '9725a94b6d605dc072d20462ef0b7dc8ae743e4d16dedffe625eaf5cbc722019  TMessagesProj/lib/sherpa-onnx-2.0.1-rknn.aar' | sha256sum -c
NATIVE_TARGET=arm64-v8a ./gradlew :TMessagesProj:assembleRelease \
  --build-cache --no-configuration-cache -PunsignedHgram
```

This builds an **unsigned** APK. Signed APKs are available as [GitHub Actions](https://github.com/hottabbe/Hgram/actions) artifacts from runs configured with the project’s signing key.

## Compatibility

- Android 6.0 (API 23) or later. Available ABIs are shown in the APK filenames.
- The new APK must have the same signing certificate as the installed copy of Hgram to update it in place.
- On-device recognition requires a downloaded model and a supported device. Hardware acceleration depends on the device.

## License

The source code is licensed under the [GNU GPL v3](LICENSE). Hgram is an independent fork of [Nagram](https://github.com/NextAlone/Nagram), which has its roots in NekoX. Hgram is not an official Telegram or Nagram client. See [BRANDING.md](BRANDING.md) for the Nagram brand policy.
