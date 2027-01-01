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

Hgram adds on-device voice transcription and photo OCR, compact albums, a local archive of deleted messages and edits, HSF drawings and effects over messages, and separate controls for chats, feeds, networking, privacy, and haptics. These features are grouped under **Settings → N-Config → Hgram settings**.

Repository state: **Hgram 1325**, based on **Telegram 13.4.6**.

## What Hgram adds to Nagram

| Section | What Hgram adds |
|---|---|
| **Chats** | Merge sequences of short messages into an expandable bubble while keeping the originals. Summarize long messages in private chats through OpenRouter with your own API key, model, word-count threshold, and system prompt. |
| **Hgram Script Feature (HSF)** | A module-based extensible format for drawings and effects on ordinary messages under **paperclip → Hgram effects**. Chat drawing: pen, highlighter, dotted brush, eraser, and purple-glow pen, plus a palette, custom RGB color and eyedropper, undo, and add space; the drawing is anchored to a message and scrolls with it. 14 animated bubble effects: Hearts, Gift, Confetti, Fire, Meteor shower, Ice, Ink, Laughter, Ghost, Clown, Popcorn, Peek, Stone, and Hug — with a preview in the picker. Effects last 3–4.5 seconds; Ice, Ink, Peek, and Stone leave a lasting design on the bubble, and an opened Gift leaves a gold outline. Tapping a message plays its effect. The chat list and TalkBack use a readable effect preview; Gift stays wrapped until opened. Recipients on clients without HSF support see the fallback text “Please install latest Hgram to view this feature from @hgram_updates”. |
| **Feed and albums** | Compact parallax albums for photos, videos, and GIFs. Swipe to change items or tap to open the current item in the native media viewer. Collapse similar posts, obvious ads, and clickbait, and set your own keyword list. |
| **Audio and voice** | Volume leveling in the built-in player. Offline transcription for voice and round video messages using Vosk (Russian and English), sherpa‑onnx (Zipformer RU), or GigaAM v3 (INT8). Models are downloaded separately and audio is processed on-device. |
| **Photos and files** | Long-press a photo in the viewer to recognize and select Russian or English text on-device; the OCR models are downloaded separately. When sending files, Hgram can remove metadata from JPEG, PNG, and WebP files and assign neutral filenames. For HEIC and video, only the filename changes; metadata is retained. |
| **History and privacy** | A local archive of deleted messages and edit history for each account, copies of media and files from deleted messages, and saving of view-once photos, videos, and voice messages; clearing history older than 30 days. Anti-peek by flipping the phone, a decoy PIN for the hidden space after the main passcode, and a screenshot allowance for chats and channels. |
| **Network and transfers** | Weak network mode prioritizes text. Set separate upload and download concurrency, and enable faster reconnection when changing networks. |
| **Telegram ads** | Privacy and history settings can hide built-in ads in channels, bot chats, the News feed, search, and the video player. |
| **Notifications and interface** | Choose a notification preview style, silently update repeated notifications from the same sender, limit heavy animations during scrolling, and use the display’s maximum refresh rate. |
| **Haptics** | Gentle, Balanced, and Sharp presets, per-action pulse strength and shape, and Tactile Studio with an oscilloscope, a 2D pad, and tracks of up to six effects. Each step has its own strength, duration, and pause; Echo, Wave, and Accent presets are included. |
| **Settings** | Hgram settings are organized into nine topic pages with icons and descriptions. N and Hgram settings include message and album style previews and section navigation on long pages. |

Optional features are enabled separately in settings. OpenRouter summaries use an external service: message text is sent to the selected model. Speech recognition and photo OCR run locally once their models are downloaded; saved history also stays on the device.

## Quick start

1. Download the matching APK from the [latest release](https://github.com/hottabbe/Hgram/releases/latest), install Hgram, and sign in to Telegram.
2. Open **Settings → N-Config → Hgram settings**.
3. To transcribe voice messages, open **Recognition**, enable voice transcription, select an engine, and download the model.
4. To swipe through media in chats, enable **Compact albums** under **Feed**.
5. To send a drawing or effect, open **paperclip → Hgram effects**, choose chat drawing or a bubble effect, and send the message. Tap a message to play its effect; a gift must be opened first.

## Build

Install JDK 17 or 21, Android SDK 36, Build Tools 36.0.0, NDK `27.2.12479018` (app) and `28.2.13676358` (Media3), and CMake `3.22.1`; use the repository’s Gradle Wrapper 9.9.2.

```bash
git submodule update --init --recursive
curl -fL --create-dirs https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.1/sherpa-onnx-2.0.1-rknn.aar \
  -o TMessagesProj/lib/sherpa-onnx-2.0.1-rknn.aar
echo '9725a94b6d605dc072d20462ef0b7dc8ae743e4d16dedffe625eaf5cbc722019  TMessagesProj/lib/sherpa-onnx-2.0.1-rknn.aar' | sha256sum -c
./gradlew :TMessagesProj:assembleRelease \
  --build-cache --no-configuration-cache -PunsignedHgram
```

By default the build produces APKs for `arm64-v8a` and `armeabi-v7a`. Run Gradle with `NATIVE_TARGET=arm64-v8a` to produce only the ARM64 APK. The command above produces **unsigned** APKs. Signed APKs are available as [GitHub Actions](https://github.com/hottabbe/Hgram/actions) artifacts from runs configured with the project’s signing key.

## Compatibility

- Android 6.0 (API 23) or later. The default build includes `arm64-v8a` and `armeabi-v7a`; available ABIs are shown in the APK filenames.
- The new APK must have the same signing certificate as the installed copy of Hgram to update it in place.
- On-device voice and photo recognition require downloaded models and a supported device. Hardware acceleration depends on the device.

## License

The source code is licensed under the [GNU GPL v3](LICENSE). Hgram is an independent fork of [Nagram](https://github.com/NextAlone/Nagram), which has its roots in NekoX. Hgram is not an official Telegram or Nagram client. See [BRANDING.md](BRANDING.md) for the Nagram brand policy.
