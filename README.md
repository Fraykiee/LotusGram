<p align="center">
  <img src="docs/lotusgram.svg" width="100%" alt="LotusGram — Telegram client for Android">
</p>

<p align="center">
  <a href="https://github.com/Fraykiee/LotusGram/releases"><strong>Download APK</strong></a> &nbsp; · &nbsp;
  <a href="PLUGINS_GUIDE.md">Plugin SDK</a> &nbsp; · &nbsp;
  <a href="ICONPACKS_GUIDE.md">Icon packs</a> &nbsp; · &nbsp;
  <a href="#build-from-source">Build from source</a> &nbsp; · &nbsp;
  <a href="https://github.com/Fraykiee/LotusGram/issues">Report a bug</a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-7.0%2B-96e6c3?style=flat-square&amp;logo=android&amp;logoColor=white" alt="Android 7.0 or newer">
  <img src="https://img.shields.io/badge/ARM-32%20%2F%2064%20bit-d4b4ff?style=flat-square" alt="ARMv7 and ARM64">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL%203.0-ffaad1?style=flat-square" alt="GPL 3.0"></a>
</p>

**LotusGram** is an independent Android client built on [Telegram for Android](https://github.com/TelegramMessenger/Telegram-Android). Choose what each account shares, change how chats look and play music with synced lyrics. Open **LotusGram Settings** to get started.

## Make it yours

| | What you can do |
| :--- | :--- |
| 🌸 **Appearance** | Pick a Material You palette or an AMOLED theme. Preview bubble corners, avatar shapes and sticker sizes as you adjust them. |
| 🎧 **Music** | Follow synced lyrics over album colors. Rotate your phone to keep the cover or lyrics beside the playback controls. Share the current track on your profile with Music RPC. |
| 👻 **Ghost Mode** | Set read receipts, typing indicators, online status and story views separately for each account. |
| 🗂️ **Chat history** | Review edits and search locally saved deleted messages and attachments in Spy Mode. Exclude individual chats or clear their saved history. |
| 🎥 **Camera** | Choose a capture engine, adjust resolution and frame rate for video messages, and reduce microphone noise. |
| 💬 **Chats** | Assign swipe and double-tap actions, filter messages by keyword or regular expression, and tap a user ID to open a profile. |

**Moving to another device?** Export your LotusGram settings to JSON and import them on the new device.

## Plugins and icon packs

| Format | How it works | Guide |
| --- | --- | --- |
| JavaScript · `.lplugin`, `.lotus.js` | QuickJS-NG with Lotus SDK v3, promises and async functions | [Plugin SDK](PLUGINS_GUIDE.md) |
| Python · `.plugin`, `.py` | CPython 3.11 for trusted code or limited JavaScript translation. Supports a subset of the exteraGram API. | [Python compatibility](PLUGINS_GUIDE.md) |
| Icons · `.lotusicons`, `.zip` | Replace icons in chats, menus and tabs without rebuilding the app. | [Icon pack guide](ICONPACKS_GUIDE.md) |

> [!IMPORTANT]
> Trusted Python plugins run with the app’s permissions and can access files, the network and account data outside the Lotus SDK. Review the source before granting trust.

## Build from source

Use **JDK 17**, Android SDK **36**, Build Tools **36.0.0**, NDK **27.2.12479018** and CMake **3.22.1**. For Android Studio, use a version compatible with Android Gradle Plugin **9.5.2**.

### 1. Get the sources

```bash
git clone --recursive --shallow-submodules https://github.com/Fraykiee/LotusGram.git
cd LotusGram
```

For an existing checkout, run `git submodule update --init --recursive --depth=1`.

### 2. Configure the app

- Obtain your own [Telegram API credentials](https://core.telegram.org/api/obtaining_api_id) and set `APP_ID` and `APP_HASH` in [BuildVars.java](TMessagesProj/src/main/java/org/telegram/messenger/BuildVars.java).
- For release builds, set `LOTUS_RELEASE_STORE_FILE` to an absolute path in `local.properties`. Add `LOTUS_RELEASE_STORE_PASSWORD`, `LOTUS_RELEASE_KEY_ALIAS` and `LOTUS_RELEASE_KEY_PASSWORD` there as well. See the [signing configuration](TMessagesProj_App/build.gradle). Keep your keystore and passwords out of Git.
- If you change `APP_PACKAGE`, generate matching `google-services.json` files in [Firebase](https://console.firebase.google.com/). For push notifications, follow [Telegram’s FCM setup](https://core.telegram.org/api/push-updates#configuring-the-application) for your [app ID](https://my.telegram.org/).

### 3. Choose a build

| Target | Application ID | Gradle task |
| --- | --- | --- |
| Debug | `org.fraykiee.lotusgram.beta` | `:TMessagesProj_App:assembleAfatDebug` |
| Release | `org.fraykiee.lotusgram` | `:TMessagesProj_App:assembleAfatRelease` |
| Standalone | `org.fraykiee.lotusgram.web` | `:TMessagesProj_AppStandalone:assembleAfatStandalone` |

Run the wrapper from the repository root. Replace the debug task with any target above.

```powershell
# Windows
.\gradlew.bat :TMessagesProj_App:assembleAfatDebug
```

```bash
# Linux or macOS
./gradlew :TMessagesProj_App:assembleAfatDebug
```

Find the APK under `<module>/build/outputs/apk/`.

## Community

[Report an issue](https://github.com/Fraykiee/LotusGram/issues) with your device model, Android version, LotusGram build and steps to reproduce. Remove private information from screenshots and logs.

LotusGram ships its own [English](TMessagesProj/src/main/res/values/strings.xml) and [Russian](TMessagesProj/src/main/res/values-ru/strings.xml) strings. Upstream translations are maintained on [Telegram’s translation platform](https://translations.telegram.org/en/android/).

### Team

| [Fraykiee](https://github.com/Fraykiee) | [Merestik](https://github.com/Merestik) | [Ivan Krastcev](https://github.com/slowenjoyshow) |
| :---: | :---: | :---: |
| Lead developer | Developer | Developer |

### Credits and license

Built on [Telegram for Android](https://github.com/TelegramMessenger/Telegram-Android), with inspiration from [exteraGram](https://github.com/exteraSquad/exteraGram). Camera and playback features use [CameraX](https://developer.android.com/training/camerax) and [Media3](https://github.com/androidx/media).

[GNU GPL v3.0](LICENSE) &nbsp; · &nbsp; [Telegram API Terms of Service](https://core.telegram.org/api/terms)
