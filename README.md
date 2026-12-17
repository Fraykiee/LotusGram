<p align="center">
  <img src="TMessagesProj/src/main/res/drawable-xxxhdpi/ic_lotus_logo_round.png" width="100" height="100" alt="">
</p>
<h1 align="center">LotusGram</h1>
<p align="center">
  An independent fork of <a href="https://github.com/TelegramMessenger/Telegram-Android">Telegram for Android</a><br>
  <sub>Android 7.0 and up &nbsp; · &nbsp; ARMv7 and ARM64</sub>
</p>
<p align="center">
  <a href="https://github.com/Fraykiee/LotusGram/releases"><strong>Releases</strong></a> &nbsp; / &nbsp;
  <a href="PLUGINS_GUIDE.md">Plugins</a> &nbsp; / &nbsp;
  <a href="ICONPACKS_GUIDE.md">Icon packs</a> &nbsp; / &nbsp;
  <a href="#developers">Developers</a> &nbsp; / &nbsp;
  <a href="#build-from-source">Build</a>
</p>
<p align="center">
  <a href="https://t.me/LotusGramUpdates"><strong>Telegram updates</strong></a> &nbsp; · &nbsp;
  <a href="https://t.me/+2zMCU8aX9CNmMTYy"><strong>Community chat</strong></a>
</p>

## Inside LotusGram

**Music**<br>
Follow synced lyrics, share the current track on your profile or turn your phone sideways to see the artwork and playback controls side by side.

**Chats and privacy**<br>
Set read receipts, typing indicators and story views per account in Ghost Mode. Spy Mode keeps a searchable local history of edits and deleted messages, with exclusions for individual chats.

**Appearance and gestures**<br>
Preview chat bubbles, avatars and stickers as you adjust them. Set different swipe and double-tap actions for incoming and outgoing messages. Export settings to JSON to carry them over to another device.

**Camera**<br>
Choose a camera engine, set the resolution and frame rate for video messages, and turn on microphone noise reduction.

## Developers

<p align="center">
  <a href="https://github.com/Fraykiee"><img src="docs/team/Fraykiee.svg" alt="Fraykiee — Lead developer"></a>
  <a href="https://github.com/Merestik"><img src="docs/team/Merestik.svg" alt="Merestik — Developer"></a>
  <a href="https://github.com/slowenjoyshow"><img src="docs/team/slowenjoyshow.svg" alt="Ivan Krastcev — Developer"></a>
</p>

## Extensions

- [Plugin SDK v3](PLUGINS_GUIDE.md) covers JavaScript plugins running on QuickJS-NG and Python plugins using a subset of the exteraGram API. Choose limited JavaScript translation or trusted CPython 3.11 when importing Python code.
- [Icon pack guide](ICONPACKS_GUIDE.md) explains how to package replacement icons for chats, tabs and menus as `.lotusicons` or `.zip` files.

> [!IMPORTANT]
> Trusted Python plugins run with the app’s permissions. They can access files, the network and account data outside the Lotus SDK. Review the source before granting trust.

## Build from source

<details>
<summary>Android Studio and command-line instructions</summary>

Use **JDK 17**, Android SDK **36**, Build Tools **36.0.0**, NDK **27.2.12479018** and CMake **3.22.1**. For Android Studio, use a version compatible with Android Gradle Plugin **9.5.2**.

### 1. Get the sources

```bash
git clone --recursive --shallow-submodules https://github.com/Fraykiee/LotusGram.git
cd LotusGram
```

For an existing checkout, run `git submodule update --init --recursive --depth=1`.

### 2. Configure the app

- Obtain your own [Telegram API credentials](https://core.telegram.org/api/obtaining_api_id). Add **LOTUS_APP_ID** and **LOTUS_APP_HASH** to the root local.properties file alongside sdk.dir. Environment variables with the same names take precedence.
- Register your package names (including the .beta and .web variants) in [Firebase](https://console.firebase.google.com/). Put the matching google-services.json in each application module, TMessagesProj_App and TMessagesProj_AppStandalone. Variant-specific files go under src/debug or src/release. Follow [Telegram’s FCM setup](https://core.telegram.org/api/push-updates#configuring-the-application).
- Debug builds use the Android debug key. Release and standalone builds are unsigned unless you supply LOTUS_RELEASE_STORE_FILE (absolute keystore path), LOTUS_RELEASE_STORE_PASSWORD, LOTUS_RELEASE_KEY_ALIAS and LOTUS_RELEASE_KEY_PASSWORD locally or in the environment. Keep the keystore outside the checkout.
- Optional client settings are LOTUS_GOOGLE_AUTH_CLIENT_ID, LOTUS_SAFETYNET_KEY, LOTUS_HUAWEI_APP_ID and LOTUS_SUPPORT_CARD (16 digits). Leaving the card empty hides the transfer panel.

Values compiled into the APK are readable by users. Never embed server credentials or private signing keys. Keep local.properties and service configuration files out of commits.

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

</details>

## Community

[Report an issue](https://github.com/Fraykiee/LotusGram/issues) with your device model, Android version, LotusGram build and steps to reproduce. Remove private information from screenshots and logs.

LotusGram ships its own [English](TMessagesProj/src/main/res/values/strings.xml) and [Russian](TMessagesProj/src/main/res/values-ru/strings.xml) strings. Upstream translations are maintained on [Telegram’s translation platform](https://translations.telegram.org/en/android/).

### Credits and license

Built on [Telegram for Android](https://github.com/TelegramMessenger/Telegram-Android), with inspiration from [exteraGram](https://github.com/exteraSquad/exteraGram). Camera and playback features use [CameraX](https://developer.android.com/training/camerax) and [Media3](https://github.com/androidx/media).

[GNU GPL v3.0](LICENSE) &nbsp; · &nbsp; [Telegram API Terms of Service](https://core.telegram.org/api/terms)
