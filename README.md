# SkyPal

SkyPal is a voice copilot for Android. Tap the floating bot face and talk. SkyPal opens apps, sets alarms, sends messages, reads your screen, answers questions and runs multi-step tasks.

It is a small native Java app. It uses no third-party libraries. Phone actions run on the phone with no API key. Cloud AI is optional.

- **Latest version:** 1.9 (versionCode 10)
- **APK size:** 86,852 bytes
- **SHA-256:** `e9ea172ea20d898caed290905a59ccfc077478c22c1b03f455ec7eefdaa1ce45`
- **Minimum Android:** 8.0 (API 26)
- **Target Android:** 16 (API 36)

## Download the APK

| Link | What it is |
| --- | --- |
| [SkyPal-v1.9.apk](https://skydive-mini-apk-download-pto95h-preview.freebuff.site/SkyPal-v1.9.apk) | The latest APK. Open this link on your phone. |
| [Download page](https://skydive-mini-apk-download-pto95h-preview.freebuff.site/) | The same file on a simple page with the install steps. |

Older APKs (v1.0 to v1.8) are on the download page too.

## Free stores

SkyPal is free for users. We target stores that cost no money to join: Samsung Galaxy Store, Huawei AppGallery and F-Droid. The app is not listed there yet. For now, download it from this page. See [STORES.md](STORES.md) for the steps and ready listing text.

## Install the APK

1. Open the download link on your Android phone.
2. Download `SkyPal-v1.9.apk`.
3. Open the file. Your phone may ask for permission to install unknown apps. Allow it for your browser or file manager.
4. Tap **Install**.
5. Open **SkyPal** and allow the microphone permission.

To update from an older version, install the new APK over the old one. The signing key is the same. Your settings stay.

## Set up SkyPal

### 1. Floating bot face

The bot face floats over other apps, so you can talk from any screen.

1. On the main screen, tap the big bot face.
2. Allow the microphone permission and the notification permission when the phone asks.
3. Turn on **Allow display over other apps** for SkyPal.
4. The bot face appears at the top centre of the screen.

Use the bot face:

- **Tap** it to talk.
- **Drag** it to move it.
- **Red Stop button** stops the current task or speech.
- **Eye button** hides the bot. It becomes a small dot. Tap the dot to show it again.
- **Hold** the bot to close it.

### 2. Screen control (optional)

Screen control lets SkyPal read the screen and tap items for you.

1. Open **Settings** in SkyPal and tap **Open Accessibility settings**.
2. Find **SkyPal screen control** under Installed apps or Downloaded apps.
3. Turn it on and tap **Allow**.
4. Go back to SkyPal. Say "What's on my screen?" or "Tap Send".

If the switch is greyed out on Android 13 or newer: open **App info** in SkyPal Settings, tap the three dots, then tap **Allow restricted settings**.

If Android turns the service off by itself: open **App info** and set **Battery** to **Unrestricted**.

The service only reads or taps the screen when you give a command. It does not watch your screen in the background.

### 3. AI brain key (optional)

Phone actions work without a key. For questions and AI tasks, add a free API key in **Settings** under **AI BRAIN**.

| Provider | Base URL | Model | Where to get a key |
| --- | --- | --- | --- |
| Groq | `https://api.groq.com/openai/v1` | `openai/gpt-oss-120b` | console.groq.com/keys |
| Google Gemini | `https://generativelanguage.googleapis.com/v1beta/openai/` | `gemini-3.8-flash` | aistudio.google.com/apikey |
| OpenRouter | `https://openrouter.ai/api/v1` | `openrouter/free` | openrouter.ai/keys |
| Custom | Your OpenAI-compatible URL | Your model name | Your provider |

Tap **Load models from my key** to pick a model from the provider list. Tap **Test connection** to check the key. Tap **Save**.

Notes:

- Free plans have limits. Groq gives 10 requests a minute and 100 requests a day on its free plan since 14 December 2026.
- For a free OpenAI-compatible endpoint, pick a fast model that supports tool calls, for example `nemotron-3.5-lightning-free` or `beam-contributor`. Avoid reasoning models for normal tasks; they take more time.
- Your key is stored only on the phone. SkyPal sends it only to the provider you set.

### 4. Cloud speech (optional)

The phone's built-in speech recognizer is used by default. For better voice input in noise, add a **Groq** key in **Settings** under **CLOUD SPEECH (OPTIONAL)**.

SkyPal uses this key only for speech (Whisper, model `whisper-large-v3-turbo`). It is separate from the AI brain key. The key stays on the phone.

### 5. Voice and speech

In **Settings** you can set:

- **Voice language:** English (US), English (UK), English (India), or phone language.
- **Speak replies:** read answers aloud with the phone's text-to-speech.
- **Speech rate:** from 0.5× to 1.5×.

## What SkyPal can do

**On the phone, no key needed:**

- Open apps: "Open WhatsApp", "Open Chrome"
- Open web pages and search: "Open youtube.com", "Search for weather today"
- Alarms and timers: "Set an alarm for 7:30 am", "Set a timer for 5 minutes"
- Calls and texts: "Call 555 1234", "Text 555 1234 saying I am on my way"
- WhatsApp by contact name: "Message Alex on WhatsApp saying Hi"
- Flashlight: "Turn on the flashlight"
- Volume and music: "Volume up", "Set volume to 40", "Pause", "Next song"
- Settings pages: "Open Wi-Fi settings"
- Time, date and math: "What time is it?", "What is 12 times 8?", "15 percent of 200"
- Search on YouTube: "Search for cats on YouTube"

**With screen control:**

- Read the screen: "What's on my screen?"
- Tap by text: "Tap Send", "Click Sign in"
- Type text and press Enter
- Scroll up or down
- Go back, go home, show recent apps
- Run steps on screen: "Open calculator and 12 times 8"

**With an AI key:**

- Ask questions and get spoken answers
- Run multi-step tasks that mix apps and screen steps

## Limitations

- Voice input needs the phone's speech recognizer and usually a network connection. You can always type.
- Calls and SMS open the messaging app with the number and text ready. You tap send.
- Screen control is step-by-step automation. Layouts differ per app and per phone, so some steps can fail. Games and secure screens (banking, password fields) cannot be read or tapped.
- Free AI plans have rate limits and can change their model names. If the AI says 429, wait a minute or switch provider.
- The app has no auto-update. Install the newer APK over the old one.

## Build from source

You need:

- JDK 17
- Android SDK Platform 36 and Build-Tools 36.0.0
- Gradle 8.11.1 (the project uses Android Gradle Plugin 8.10.1 and has no Gradle wrapper)

Steps:

```bash
git clone https://github.com/Armstrong24/SkyPal.git
cd SkyPal/android
export ANDROID_HOME=/path/to/android-sdk
export JAVA_HOME=/path/to/jdk17
gradle assembleRelease --no-daemon
```

The APK is written to `android/app/build/outputs/apk/release/app-release.apk`.

For the Google Play App Bundle:

```bash
gradle bundleRelease --no-daemon
```

The AAB is written to `android/app/build/outputs/bundle/release/app-release.aab`.

For a quick debug build with no keystore:

```bash
cd SkyPal/android
gradle assembleDebug --no-daemon
```

The debug APK is written to `android/app/build/outputs/apk/debug/app-debug.apk`.

### Signing a release build

Do not commit your keystore or its passwords. Create `android/keystore.properties` on your machine:

```properties
storeFile=signing/my-release.jks
storePassword=your-store-password
keyAlias=your-key-alias
keyPassword=your-key-password
```

`storeFile` is relative to the `android/` folder. If `keystore.properties` is missing, the release build is unsigned.

Important: Android only installs an update over an old APK when both APKs use the same signing key. Keep your keystore safe.

## Project layout

```
android/                       Android app (Java, no libraries)
  app/build.gradle             App config and signing
  app/src/main/AndroidManifest.xml
  app/src/main/java/com/skydive/mini/
    MainActivity.java          Main screen, big bot button, speech
    OverlayService.java        Floating bot, Stop/Hide buttons, TTS
    Brain.java                 Local fast paths and AI tool loop
    LocalCommands.java         Local command router (regex)
    MathEval.java              Local math evaluator
    LlmClient.java             OpenAI-compatible chat client
    CloudStt.java              Groq Whisper speech-to-text
    ActionExecutor.java        Phone actions and AI tool schema
    ScreenService.java         Accessibility screen control
    SettingsActivity.java      Settings screen
    Prefs.java                 Saved settings
  app/src/main/res/            Layouts, colors, icons, bot face
STORES.md                      Free store steps and listing text
site/index.html                Download page
apk-site/                      Download page deploy files (worker, manifest, assets)
```

## How it works

1. You speak or type.
2. `Brain` first tries local fast paths: phone commands, math, time, WhatsApp by name. These need no network and no key.
3. If the request needs AI, `LlmClient` calls your OpenAI-compatible provider with a short system prompt and a small tool list.
4. The AI picks tools. `ActionExecutor` runs them. The loop stops after at most 12 tool steps.
5. Replies are shown on screen and spoken with the phone's text-to-speech.

## Version history

- **1.9** – Targets Android 16 (API 36). Settings screen now avoids the status bar on Android 15 and 16. Bot face replaces the mic everywhere: floating bubble, hidden dot, main button, app icon. Faster cloud tasks: shorter system prompt, history capped at 8 messages, low reasoning effort for Groq `gpt-oss` models, shorter replies.
- **1.8** – New name SkyPal. Glass UI. New icon. Floating bubble with red Stop and eye Hide buttons.
- **1.7** – Better voice in noise: optional Groq Whisper speech input with a separate key.
- **1.6** – Auto-retry when speech is not caught. AI tool-step limit raised to 12.
- **1.5** – WhatsApp to a contact by name runs on the phone. Better speech catching.
- **1.4** – "Load models from my key" model picker.
- **1.3** – Voice language setting. AI retries and clear error messages.
- **1.2** – Floating mic bubble, screen control tools, math on the phone.
- **1.1** – Multi-step AI tasks.
- **1.0** – First version.

## License

No license file is added yet. All rights reserved by the author.
