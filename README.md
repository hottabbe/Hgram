<div align="center">

<img src="docs/images/hgram-banner.svg" alt="Логотип Hgram" width="720">

# Hgram

**Неофициальный клиент Telegram для Android — форк [Nagram](https://github.com/NextAlone/Nagram).**

[![Последний релиз](https://img.shields.io/github/v/release/hottabbe/Hgram?style=flat-square&label=release)](https://github.com/hottabbe/Hgram/releases/latest)
[![Скачивания](https://img.shields.io/github/downloads/hottabbe/Hgram/total?style=flat-square)](https://github.com/hottabbe/Hgram/releases)
[![Android](https://img.shields.io/badge/Android-6%2B-3ddc84?style=flat-square&logo=android&logoColor=white)](#совместимость)
[![Лицензия](https://img.shields.io/badge/license-GPL--3.0-blue?style=flat-square)](LICENSE)

[![RU](https://img.shields.io/badge/RU-Русский-2f81f7?style=flat-square)](README.md)
[![EN](https://img.shields.io/badge/EN-English-2f81f7?style=flat-square)](README.en.md)

[**Скачать APK**](https://github.com/hottabbe/Hgram/releases/latest) ·
[Все релизы](https://github.com/hottabbe/Hgram/releases) ·
[Канал обновлений](https://t.me/hgram_updates) ·
[Сообщить об ошибке](https://github.com/hottabbe/Hgram/issues) ·
[English](README.en.md)

</div>

> [!IMPORTANT]
> Для установки берите подписанный APK из **Releases**. Выберите `arm64-v8a` для большинства современных телефонов или `armeabi-v7a` для старых 32-битных устройств, если этот APK есть в релизе.

Hgram добавляет к Nagram локальное распознавание голоса и текста на фото, компактные альбомы и отдельные настройки чатов, ленты, сети и приватности. Свои функции собраны в разделе **Настройки → Настройки N → Настройки Hgram**.

## Отличия от Nagram

| Раздел | Что добавляет Hgram |
|---|---|
| **Чаты** | Склейка коротких сообщений в раскрываемый пузырь с сохранением оригиналов. Пересказ длинных сообщений в личных чатах через OpenRouter: ключ API, выбор модели, порог по числу слов и свой промпт. |
| **Лента и альбомы** | Компактные альбомы с параллаксом для фото, видео и GIF: свайп листает кадры, тап открывает текущий кадр в штатном просмотрщике. Сворачивание похожих постов, явной рекламы и кликбейта; список своих ключевых слов. |
| **Звук и голос** | Выравнивание громкости во встроенном плеере. Офлайн-расшифровка голосовых сообщений и видеокружков: Vosk (русский и английский), sherpa‑onnx (Zipformer RU) или GigaAM v3 (INT8). Модели скачиваются отдельно, аудио распознаётся на устройстве. |
| **Фото и файлы** | Долгое нажатие на фото в просмотрщике распознаёт и выделяет русский и английский текст на устройстве. При отправке файлом можно удалять метаданные JPEG, PNG и WebP и менять имя на нейтральное. У HEIC и видео меняется только имя, метаданные сохраняются. |
| **Приватность** | Анти-подглядывание: переворот телефона экраном вниз скрывает содержимое интерфейса. Для входа в скрытое пространство используется ложный PIN, который можно задать после основного код-пароля. Есть настройка разрешения скриншотов в чатах и каналах. |
| **Сеть и загрузки** | Режим слабой сети с приоритетом текста, отдельное число потоков скачивания и отправки, быстрое переподключение при смене сети. |
| **Уведомления и интерфейс** | Выбор стиля превью уведомлений, бесшумное обновление повторных уведомлений от одного отправителя, ограничение тяжёлых анимаций при прокрутке, максимальная частота обновления экрана и отдельные настройки вибрации для разных действий. |

Пересказ через OpenRouter использует внешний сервис: текст сообщения передаётся выбранной модели. Распознавание речи и текста на фото после загрузки моделей выполняется локально.

## Быстрый старт

1. Скачайте подходящий APK из [последнего релиза](https://github.com/hottabbe/Hgram/releases/latest), установите Hgram и войдите в Telegram.
2. Откройте **Настройки → Настройки N → Настройки Hgram**.
3. Чтобы расшифровывать голосовые, в разделе **Распознавание** включите **Распознавать голосовые**, выберите движок и скачайте нужную модель.
4. Чтобы листать медиа прямо в чате, в разделе **Лента** включите **Компактные альбомы**.

## Сборка

Нужны JDK 17 или 21, Android SDK 36, Build Tools 36.0.0, NDK `27.2.12479018`, CMake `3.22.1` и Gradle Wrapper из репозитория.

```bash
git submodule update --init --recursive
curl -fL https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.1/sherpa-onnx-2.0.1-rknn.aar \
  -o TMessagesProj/lib/sherpa-onnx-2.0.1-rknn.aar
echo '9725a94b6d605dc072d20462ef0b7dc8ae743e4d16dedffe625eaf5cbc722019  TMessagesProj/lib/sherpa-onnx-2.0.1-rknn.aar' | sha256sum -c
NATIVE_TARGET=arm64-v8a ./gradlew :TMessagesProj:assembleRelease \
  --build-cache --no-configuration-cache -PunsignedHgram
```

Этот вариант собирает **неподписанный** APK. В [GitHub Actions](https://github.com/hottabbe/Hgram/actions) подписанный APK доступен в артефактах запусков, настроенных с ключом проекта.

## Совместимость

- Android 6.0 (API 23) и новее. Доступные ABI указаны в именах APK.
- Для обновления поверх установленного Hgram подписи обеих сборок должны совпадать.
- Для локального распознавания нужны скачанная модель и поддерживаемое устройство; доступность ускорения зависит от оборудования.

## Лицензия

Исходный код распространяется по [GNU GPL v3](LICENSE). Hgram — самостоятельный форк [Nagram](https://github.com/NextAlone/Nagram), который исторически основан на NekoX. Это не официальный клиент Telegram или Nagram. Правила использования бренда Nagram описаны в [BRANDING.md](BRANDING.md).
