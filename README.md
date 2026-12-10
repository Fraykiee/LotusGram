<p align="center">
  <img src="TMessagesProj/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" width="108" alt="LotusGram">
</p>

<h1 align="center">LotusGram</h1>

<p align="center">
  A privacy-focused, expressive third-party Telegram client for Android,<br>
  built on the <a href="https://github.com/TelegramMessenger/Telegram-Android">official Telegram for Android sources</a>.
</p>

<p align="center">
  <a href="https://github.com/TelegramMessenger/Telegram-Android"><img src="https://img.shields.io/badge/Telegram_Base-13.4.4_(7407)-2AABEE?style=flat-square&logo=telegram&logoColor=white" alt="Telegram Base"></a>
  <a href="https://developer.android.com"><img src="https://img.shields.io/badge/Android-6.0%2B_(API_23--36)-2EB88B?style=flat-square&logo=android&logoColor=white" alt="Android"></a>
  <a href="https://github.com/Fraykiee/LotusGram/releases"><img src="https://img.shields.io/badge/Releases-GitHub-E974B4?style=flat-square&logo=github&logoColor=white" alt="Releases"></a>
  <a href="https://github.com/Fraykiee/LotusGram/issues"><img src="https://img.shields.io/badge/Issues-Report-9C5BFF?style=flat-square" alt="Issues"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-5D7DF5?style=flat-square" alt="License"></a>
</p>

---

## What it adds

LotusGram extends the official client with a dedicated settings hub (`LotusGram Settings`) featuring live status chips and modular enhancements across privacy, media, and interface design:

- **Ghost Mode** — granular stealth controls (global or per-account overrides) to suppress message read receipts, story views, online presence, and typing indicators. Supports per-option state locking, scheduled delayed send to mask online activity, silent-by-default messaging, and pre-open story prompts.
- **Spy Mode** — local preservation of deleted messages, full chat-style message edit history, and event-driven media attachment prefetching with a dedicated **Saved Deleted Items** archive viewer (search, media category tabs, preview, jump-to-chat, and one-tap chat purge), exact outgoing read timestamps, cached last-seen times, and per-dialog exclusions.
- **Filters & Local Shadowban** — client-side keyword and regex message filtering in private and group chats, automatic Zalgo/combining-mark stripping, hiding messages from blocked users, and one-tap local sender shadowbans.
- **Expressive Appearance & Modern Player** — Material You (Monet) dynamic palettes, pure AMOLED theme, spring-physics screen transitions, predictive card swipe-back, customizable bubble/avatar/sticker geometry, and a fullscreen music player with ambient cover glow, beat-reactive effects, and synced lyrics.
- **Camera & Round Video** — selectable capture engine (`Camera2`, `CameraX`, or `Camera1`), seamless front/back crossfade switching during circular video recording, floating `1x / 2x / 5x` zoom presets, video stabilization, configurable resolution/FPS/bitrate, and bundled RNNoise microphone suppression.
- **Chats, Speed & Utilities** — separate incoming/outgoing double-tap and swipe actions, compact horizontal quick-action message dock, parallel download/upload speed boost (`Fast` / `Ultra`), default HD media sending, profile Peer ID / Datacenter / estimated registration date, server-side community badges (`dev` / `test` / `sup`), persistent background connection daemon, and portable JSON settings backup/restore.

## Build Targets

| Module | Application ID | Description | Flavors & ABIs |
|--------|----------------|-------------|----------------|
| `:TMessagesProj_App` | `org.fraykiee.lotusgram` | Standard client build with Firebase Cloud Messaging (`.beta` suffix in debug) | `afat`, `bundleAfat` (`armeabi-v7a`, `arm64-v8a`) |
| `:TMessagesProj_AppStandalone` | `org.fraykiee.lotusgram.web` | Direct standalone distribution build without Play Store restrictions | `afat` (`armeabi-v7a`, `arm64-v8a`) |

## Building

### Requirements

- Android Studio (compatible with Android Gradle Plugin `9.5.2`) or JDK 17+ from the command line
- Android SDK `36` (`buildToolsVersion 36.0.0`)
- Android NDK `27.2.12479018` and CMake `3.22.1`

### Steps

1. Clone the repository with shallow submodules:
   ```bash
   git clone --recursive --shallow-submodules https://github.com/Fraykiee/LotusGram.git
   ```
   If you cloned without `--recursive`, initialize submodules inside the project directory:
   ```bash
   git submodule update --init --recursive --depth=1
   ```
2. Obtain your own `APP_ID` and `APP_HASH` at <https://core.telegram.org/api/obtaining_api_id> and fill out your credentials in [`TMessagesProj/src/main/java/org/telegram/messenger/BuildVars.java`](TMessagesProj/src/main/java/org/telegram/messenger/BuildVars.java). Do not distribute public builds using third-party API keys.
3. Place your signing keystore at `TMessagesProj/config/release.keystore` and configure `RELEASE_KEY_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_STORE_PASSWORD` in [`gradle.properties`](gradle.properties). If you change `APP_PACKAGE`, generate matching `google-services.json` files in the [Firebase Console](https://console.firebase.google.com/).

   For Telegram to deliver FCM pushes, configure the matching Firebase sender credentials for the app's Telegram API ID in [Telegram application settings](https://my.telegram.org/). See [Telegram's push API setup](https://core.telegram.org/api/push-updates#configuring-the-application).
4. Build the APK from Android Studio or via Gradle:
   ```bash
   ./gradlew :TMessagesProj_App:assembleAfatDebug
   ```
   For release or standalone builds:
   ```bash
   ./gradlew :TMessagesProj_App:assembleAfatRelease
   ./gradlew :TMessagesProj_AppStandalone:assembleAfatStandalone
   ```
   Compiled APKs (`app.apk`) are placed under `<module>/build/outputs/apk/`.

## Localization

Upstream strings are maintained on the [official Telegram translation platform](https://translations.telegram.org/en/android/). LotusGram-specific strings ship with built-in English (`values`) and Russian (`values-ru`) localizations under `TMessagesProj/src/main/res/`.

## Developers

| | Developer | Role |
|:-:|-----------|------|
| <a href="https://github.com/Fraykiee"><img src="https://wsrv.nl/?url=avatars.githubusercontent.com/u/237289911%3Fv%3D4&w=128&h=128&fit=cover&mask=circle&output=png" width="36" height="36" alt="Fraykiee"></a> | [**Fraykiee**](https://github.com/Fraykiee) (`@Fraykiee`) | Lead Developer |
| <a href="https://github.com/Merestik"><img src="https://wsrv.nl/?url=avatars.githubusercontent.com/u/215521892%3Fv%3D4&w=128&h=128&fit=cover&mask=circle&output=png" width="36" height="36" alt="Merestik"></a> | [**Merestik**](https://github.com/Merestik) (`@Merestik`) | Developer |
| <a href="https://github.com/slowenjoyshow"><img src="https://wsrv.nl/?url=avatars.githubusercontent.com/u/302188375%3Fv%3D4&w=128&h=128&fit=cover&mask=circle&output=png" width="36" height="36" alt="Ivan Krastcev"></a> | [**Ivan Krastcev**](https://github.com/slowenjoyshow) (`@slowenjoyshow`) | Developer |

## Credits

- [Telegram for Android](https://github.com/TelegramMessenger/Telegram-Android) — official base client, MTProto implementation, and native modules
- [exteraGram](https://github.com/exteraSquad/exteraGram) — ecosystem and design inspiration
- [AndroidX CameraX](https://developer.android.com/training/camerax) & [Media3](https://github.com/androidx/media) — camera and media pipelines

## License

Licensed under the [GNU General Public License v3.0](LICENSE) in accordance with the [Telegram API Terms of Service](https://core.telegram.org/api/terms).
