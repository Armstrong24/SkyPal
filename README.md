# SkyPal

SkyPal is a voice copilot for Android. Tap the glass orb in the app to turn on the floating bot, then talk. SkyPal opens apps, sets alarms, sends messages, reads your screen, answers questions and runs multi-step tasks. A pearl pointer shows each tap, type, scroll and swipe on the screen.

It is a native Java Android app. Voice input uses your phone’s built-in voice recogniser in the language you pick in Settings (English (India) by default, which handles Indian English accents well), with Groq Whisper as a fallback when you add a free Groq key. The **"Hey SkyPal"** wake word works while the floating bot is on. Phone actions and screen tasks run on the phone. Your API keys are the fallback for open questions and hard tasks.

- **Latest version:** 2.14 (versionCode 25)
- **APK size:** see the release asset for this version (arm64 phones only; no bundled speech model, so the APK is much smaller than v2.11)
- **Minimum Android:** 8.0 (API 26)
- **Target Android:** 16 (API 36)
- **Signing key:** same key as v1.x (certificate SHA-256 `b3a00d80474745d7098262eaac53f5c8bb8245a705462ffe1981b2e2546ae435`)

## What's new in 2.14

- **No more flickering "voice too low".** In 2.13 the level label was reclassified on
  every recogniser callback with fixed thresholds, and on phones whose
  `SpeechRecognizer` RMS barely moves it kept saying "Too quiet" while you spoke
  close to the mic. 2.14 replaces that with a smoothed level `Tracker` (exponential
  smoothing, a learned ambient noise floor, hysteresis and ~700 ms debounce), so
  the state cannot flip frame to frame. "Too quiet" now appears only after a
  sustained window of genuinely near-floor energy — and only with evidence the
  meter actually responds. The main screen also shows a live level bar/percent
  and the partial transcript, so you can see SkyPal hearing you.
- **Listen until you stop, then act.** A tap-to-talk session keeps taking partial
  results while you talk. After about 900 ms of silence following your last words
  it finalises the transcript, shows/beeps a clear "Got it — doing it…" transition,
  and only then runs the command. Tap the orb/mic while speaking to finish now;
  the red Stop button cancels without executing.
- **Gemini Live streaming speech (optional, your own key).** Settings → **Voice
  engine** can now use Google's Gemini Live transcription
  (`gemini-transcribe-live-1`) over a WebSocket: 16 kHz PCM streams up, interim and
  final transcripts come back while you talk, with server voice-activity detection
  plus a client end-of-speech signal, so the same listen-until-stop → execute flow
  applies. It is opt-in and BYOK: paste your own free Gemini API key (or reuse a
  saved Gemini AI key), nothing is bundled. Audio goes to Google only while a
  tapped session runs. Any failure falls back automatically to the phone
  recogniser, then to Groq Whisper if you saved that key. Wake-word listening
  never uses Gemini Live. See the 2.14 section below for documented limits.
- **Everything from 2.13 stays:** noisy-room level prompts, locale retries
  (en-IN → en-US), processed-audio Whisper fallback, screen-change polling for
  faster verified taps, and the MIT LICENSE.

## Download the APK

| Link | What it is |
| --- | --- |
| [SkyPal-v2.11.apk](https://skydive-mini-apk-download-pto95h-preview.freebuff.site/) | The latest APK. Open this link on your phone. |
| [Download page](https://skydive-mini-apk-download-pto95h-preview.freebuff.site/) | The same file on a simple page with the install steps. |

Older APKs (v1.0 to v1.9) are on the download page too.

## Free stores

SkyPal is free for users. We target stores that cost no money to join: Samsung Galaxy Store, Huawei AppGallery and F-Droid. The app is not listed there yet. For now, download it from this page. See [STORES.md](STORES.md) for the steps and ready listing text.

## Install the APK

1. Open the download link on your Android phone.
2. Download `SkyPal-v2.11.apk`.
3. Open the file. Your phone may ask for permission to install unknown apps. Allow it for your browser or file manager.
4. Tap **Install**.
5. Open **SkyPal** and allow the microphone permission.

To update from an older version, install the new APK over the old one. The signing key is the same. Your settings stay.

## Set up SkyPal

### 1. Floating glass orb

The glass orb floats over other apps in a small glass dock, so you can talk from any screen.

1. Open SkyPal. Allow the microphone permission and the notification permission when the phone asks.
2. Turn on **Allow display over other apps** for SkyPal.
3. Tap the orb in the app. The floating glass dock appears at the top centre of the screen and stays there when you open other apps. It does not turn on by itself when you open the app.

Use the orb:

- **Say "Hey SkyPal"** to start talking. Say the wake word and your command together, like "Hey SkyPal, navigate to Connaught Place". A short tone plays when it hears you, and another plays when the task ends. The wake word also works when the bot is hidden as a dot. Turn the wake word off in **Settings** to save battery.
- **Tap** the orb to talk. Its face shows the state: calm when ready, pulsing rings when listening, and a turning arc while it works.
- **Drag** it to move it.
- **Red Stop button** cancels the current task at once, drops queued taps and hides the pointer.
- **Eye button** hides the orb. It becomes a small orb dot. Tap the dot to show it again.
- **Hold** the orb to close it.

The small pill under the orb shows what SkyPal is doing, for example "Opening Amazon", "Tap Search", "Typing iPhone 16" or the reply.

### 2. Screen control and pearl pointer (optional)

Screen control lets SkyPal read the screen and tap items for you. With screen control on, a soft pearl pointer floats over other apps while SkyPal works.

- The pearl glides to the target, then ripples when it taps.
- For typing, it moves to the text box and shows the words it types, with a small caret in the pearl.
- For a swipe, it leaves a short glowing trail.
- A small glass label shows the step, such as "Tap Search", "Scroll down" or "Opening WhatsApp".
- The pointer takes no touch input. Your own touches pass through it.
- The floating orb's pill shows the same step when the floating bot is on.

1. Open **Settings** in SkyPal and tap **Open Accessibility settings**.
2. Find **SkyPal screen control** under Installed apps or Downloaded apps.
3. Turn it on and tap **Allow**.
4. Go back to SkyPal. Say "What's on my screen?", "Tap Send" or "Open calculator and 12 times 8".

If the switch is greyed out on Android 13 or newer: open **App info** in SkyPal Settings, tap the three dots, then tap **Allow restricted settings**.

If Android turns the service off by itself: open **App info** and set **Battery** to **Unrestricted**.

The service only reads, taps or shows the pointer when you give a command. It does not watch your screen in the background.

### 3. AI brain key (optional)

Phone actions work without a key. For questions and AI tasks, add a free API key in **Settings** under **AI BRAIN**.

| Provider | Base URL | Model | Where to get a key |
| --- | --- | --- | --- |
| Groq | `https://api.groq.com/openai/v1` | `openai/gpt-oss-120b` | console.groq.com/keys |
| Google Gemini | `https://generativelanguage.googleapis.com/v1beta/openai/` | `gemini-3.8-flash` | aistudio.google.com/apikey |
| OpenRouter | `https://openrouter.ai/api/v1` | `openrouter/free` | openrouter.ai/keys |
| FreeAI | `https://www.freeai.com/api/v1` | `auto/coding:free` or `subq-savant-1.4` | freeai.com/settings/api |
| Custom | Your OpenAI-compatible URL | Your model name | Your provider |

Tap **Load models from my key** to pick a model from the provider list. Tap **Test connection** to check the key. Tap **Save**. Models that cannot chat (speech, image, embedding and safety models) are hidden. If a model does not accept an optional field (`temperature`, token limit, reasoning, tools or tool choice), SkyPal retries without that field, so each chat model in the list works. For FreeAI, the app fixes common link mistakes (`www.freeai.com` and `freeai.com` both become `https://www.freeai.com/api/v1`), and `SubQ Savant 1.4` becomes `subq-savant-1.4`. App search and other screen tasks run on the phone without the AI, so the chosen model does not affect them. For chat, `subq-savant-1.4` thinks before it answers and is slower; use `auto/coding:free` or another fast chat model for quick replies.

Saved keys: each provider keeps its own saved key, model and model list on the phone. Tap **Save** to store a key for a provider, then pick another provider to add its key too. Saved keys and models do not vanish when you switch. A saved key is encrypted with the Android Keystore (AES-256-GCM) and is never shown again: the API key box stays empty and shows only a masked label like `••••abcd`. Type a new key to replace it, or leave the box empty to keep it. The separate Groq speech key is also encrypted and hidden. Old plain text keys are moved into the encrypted store on the first start.

Notes:

- Free plans have limits. Groq gives 10 requests a minute and 100 requests a day on its free plan since 14 December 2026.
- For a free OpenAI-compatible endpoint, pick a fast model that supports tool calls, for example `nemotron-3.5-lightning-free` or `beam-contributor`. Avoid reasoning models for normal tasks; they take more time.
- Your keys are stored only on the phone in encrypted form. SkyPal sends a key only to the provider that owns it.

### 4. Voice input (phone recogniser, Gemini Live option, Groq Whisper fallback)

SkyPal prefers your phone's built-in voice recogniser and falls back to Groq Whisper only when needed:

- **Phone recogniser (default, no key needed):** Android's `SpeechRecognizer` in the language chosen in **Settings** under **Speech language** (English (India) `en-IN` by default). Free-form language model, partial words show on screen while you talk. SkyPal keeps listening while you talk and, after roughly 900 ms of silence, shows "Got it — doing it…" and then executes — tap the orb/mic to finish now, or the red Stop button to cancel. The level meter is smoothed against a learned noise floor (no flicker, no false "too low").
- **Gemini Live streaming (optional, your own key):** in **Settings → Voice engine**, pick "Gemini Live streaming" and paste a Gemini API key (`AIza…`, free from Google AI Studio — the **Get a free Gemini key** button opens it). Microphone audio streams to Google over an encrypted connection only during a tapped session; interim words appear live and the server's voice-activity detection ends the turn when you stop. The free tier is rate/usage limited and those limits can change; beyond it, Google bills per token on a paid plan. If anything fails, SkyPal automatically falls back to the phone recogniser, then Groq Whisper. This recogniser is tuned by your phone maker for local accents, including Indian English, and needs no downloaded model files.
- **Groq Whisper fallback (only with your own key):** if the phone recogniser is missing or reports a network/server error, and you have saved a Groq key (the separate speech key, or a Groq AI key), SkyPal records a short clip on the phone and sends it to Groq Whisper (`whisper-large-v3-turbo`). Whisper handles many English accents and real names well. Keys are always entered by you in Settings (BYOK); no key is bundled with the app.
- **Wake word:** while the floating bot is on, say **"Hey SkyPal"** and the bot starts listening at once. If the bot is hidden as a dot, the wake word brings it back. The microphone stays ready in the background, so turn the switch off in **Settings** to save battery. Saying the wake word and the command in one sentence also works.
- **Simple Hindi-English commands** in Latin letters still run on the phone, for example "WhatsApp kholo", "YouTube par cats chalao", "volume badhao", "flashlight on karo", "search karo weather" and "dhundho news". Common speech slips such as "whats app" and "you tube" are fixed for local commands.
- **Copy an earlier message:** in the chat, tap a message you sent to copy it to the clipboard. Hold that message to put the text back in the input box, then edit it and send it again.
- **Copy a reply:** tap a bot reply to copy it.
- **Recent commands:** tap the clock button at the top of the chat. It shows the last 20 commands with the reply and the time each one took. Tap an entry to copy the old command and put it in the input box. Tap **Clear history** to empty the list.
- **Fast actions:** local phone commands (apps, math, timers, app search) run on the phone with no network or key. Each AI step has a hard 12 second deadline. If the model is slower, SkyPal stops the step and tells you, so it never hangs.

The separate Groq speech key is optional. It is saved encrypted and hidden like the AI keys. Leave the box empty to keep the saved speech key, or type a new key to replace it.

### 5. Voice output and speech rate

In **Settings** you can set:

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
- Search on YouTube: "Search for cats on YouTube", "Search YouTube for cats"
- Search inside any app with a Search box (screen control must be on; works by voice or typing): "In Amazon tap on Search and Type Iphone 16", "Open Flipkart and search shoes", "search shoes on Myntra". SkyPal opens the app, taps Search, types your words and starts the search. It never taps Buy, Order or Pay. SkyPal finds the search box by its label, resource id and layout, and it skips mic and voice-search buttons such as YouTube's "Search with your voice". App search runs fully on the phone, so the AI model does not change it

**With screen control:**

- Pearl pointer: watch every tap, type, scroll and swipe. It glides, ripples and names the step, so you always know what SkyPal is doing
- Read the screen: "What's on my screen?"
- Tap by text: "Tap Send", "Click Sign in"
- Type text and press Enter
- Scroll up or down
- Go back, go home, show recent apps
- Run steps on screen: "Open calculator and 12 times 8"
- Tap the red Stop button to cancel the task and drop queued taps

**Smart tasks with screen control (normal English):**

- "Navigate to Connaught Place", "Directions to the airport", "Find petrol pump near me" (Google Maps, no key)
- "Play cats on YouTube" then tap a video from the results
- Swipe reels and shorts left or right, scroll pages up or down
- Fill forms with `fill_form`. SkyPal never taps Send, Submit, Pay, Buy, Order, Confirm, Delete or Post on its own. You tap the final button
- Fill a chat message, then stop before Send

**With an AI key:**

- Ask questions and get spoken answers
- Run multi-step tasks that mix apps and screen steps in normal English

## Limitations

- Speech uses your phone’s recogniser (English (India) by default) with Groq Whisper as an optional fallback when you save your own Groq key. Very loud noise or a very soft voice can still cause mistakes. You can always type. The APK runs on 64-bit (arm64) phones only; almost all phones from 2017 and newer are 64-bit.
- Calls and SMS open the messaging app with the number and text ready. You tap send.
- Screen control is step-by-step automation. Layouts differ per app and per phone, so some steps can fail. Games and secure screens (banking, password fields) cannot be read or tapped.
- Free AI plans have rate limits and can change their model names. If the AI says 429, wait a minute or switch provider.
- The app has no auto-update. Install the newer APK over the old one.

## Build from source

You need:

- JDK 17
- Android SDK Platform 36 and Build-Tools 36.0.0
- Gradle 8.11.1 (the project uses Android Gradle Plugin 8.10.1 and now ships a Gradle wrapper: `./gradlew`)

Steps:

```bash
git clone https://github.com/Armstrong24/SkyPal.git
cd SkyPal/android
export ANDROID_HOME=/path/to/android-sdk
export JAVA_HOME=/path/to/jdk17
./gradlew assembleRelease --no-daemon
```

The first Gradle run downloads the Android Gradle Plugin and JUnit (for the unit tests in `app/src/test`). There are no runtime dependencies and no speech model files to download.

The build makes an arm64-v8a APK only, with compressed native libraries. With no bundled speech model the APK is much smaller than v2.11. The release APK is written to `android/app/build/outputs/apk/release/app-release.apk`; a debug build (`./gradlew assembleDebug`) lands in `outputs/apk/debug/` and is signed with the debug key, so install it fresh (uninstall a release-signed build first) or sign a release build with your own keystore.

For the Google Play App Bundle:

```bash
./gradlew bundleRelease --no-daemon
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
android/                       Android app (Java; phone voice recogniser, no bundled speech model)
  app/build.gradle             App config and signing
  app/src/main/AndroidManifest.xml
  app/src/main/java/com/skydive/mini/
    MainActivity.java          Glass UI, hero orb, quick chips, speech
    OverlayService.java        Floating glass dock, animated orb, Stop/Hide, step pill, TTS
    BotOrbView.java            Animated glass orb face (idle, listening, working)
    TapPointer.java            Pearl pointer overlay: glide, ripple, swipe trail, step labels
    DeviceStt.java             Phone SpeechRecognizer (en-IN default), wake word, partial results, Groq Whisper fallback via CloudStt
    LocalAnswers.java          Unit changes, world clock, battery and storage answers
    GroqWhisper.java           Groq Whisper speech-to-text client (WAV upload)
    Brain.java                 Local fast paths, AI tool loop (12 second step deadline), task cancel
    HistoryStore.java          Last 20 commands with reply and time (History button)
    LocalCommands.java         Local command router (regex, speech-slip fixes, Hindi-English commands)
    MathEval.java              Local math evaluator
    LlmClient.java             OpenAI-compatible chat client (FreeAI, Groq, Gemini, OpenRouter; adapts fields per model)
    CloudStt.java              Groq Whisper fallback recorder used by DeviceStt when the phone recogniser cannot help
    ActionExecutor.java        Phone actions, AI tool schema, smart waits, cancel checks
    ScreenService.java         Accessibility screen control with pointer-led taps, typing, scroll and swipe
    SettingsActivity.java      Settings screen
    Prefs.java                 Saved settings, provider profiles (key, model, saved model list) and legacy migration
    KeyVault.java              Android Keystore AES-256-GCM encryption for API keys
  app/src/main/res/            Glass layouts, colors, drawables and icons
STORES.md                      Free store steps and listing text
site/index.html                Download page
apk-site/                      Download page deploy files (worker, manifest, assets)
```

## How it works

1. You speak or type. Speech goes through `DeviceStt`: the phone's built-in recogniser in your chosen language (English (India) by default), with partial results on screen. If you chose Gemini Live in Settings and saved your own Gemini key, `GeminiLiveStt` streams 16 kHz audio to Google and receives interim/final transcripts (any failure falls back to the phone recogniser). If the recogniser is unavailable or a network/server error occurs and you saved a Groq key, `CloudStt` records a clip and transcribes it with Groq Whisper. Partial and final text go to the same command handler. The floating bot turns on in wake mode only when you tap the orb. The old `OfflineStt` (Sherpa-ONNX) engine was removed in v2.12; it remains in git history at v2.11 if a future offline mode is wanted.
2. `Brain` runs each command on one worker thread. It first tries local fast paths: phone commands, math, time, WhatsApp by name, calculator and app search. These need no network and no key. The red Stop button cancels the run and drops queued taps.
3. If the request needs AI, `LlmClient` calls your OpenAI-compatible provider with a short system prompt and a small tool list. Each call has a hard 12 second deadline, so a slow model never makes you wait.
4. The AI picks tools. `ActionExecutor` runs them. The loop stops after at most 12 tool steps. Screen actions wait for the real text box or key instead of fixed sleeps, so most tasks start faster.
5. When screen control is on, `TapPointer` shows each tap, type, scroll and swipe with a pearl, ripple, trail and short label. `BotOrbView` draws the animated glass orb.
6. Replies are shown on screen and spoken with the phone's text-to-speech.

## Version history

- **2.14** – Flicker/false "voice too low" fixed with a smoothed, adaptive noise-floor level tracker (hysteresis + debounce, sustained-quiet evidence, live level bar and partial transcript). Listen-until-stop endpointing: SkyPal waits for about 900 ms of silence, shows "Got it — doing it…", then acts; tap to finish now, Stop to cancel. Optional Gemini Live streaming speech (`gemini-transcribe-live-1`, your own BYOK key, automatic fallback) with documented free-tier limits in the 2.14 section. 29 unit tests.
- **2.12** – Speech input rebuilt. The bundled offline Sherpa-ONNX model (which needed manually downloaded files and often missed Indian English) is removed; SkyPal now listens with the phone's built-in voice recogniser in your chosen language, English (India) by default, with Groq Whisper as a fallback when you save your own free Groq key (BYOK, nothing bundled). The APK is much smaller with no model inside. Safer typing: `type_text` no longer presses Enter outside search boxes, so a message or form is never sent by accident. Saved keys now fail closed: if the Android Keystore cannot encrypt, SkyPal stores nothing instead of a reversible local mask, and old mask-decoded keys must be entered again. The orb announces Listening/Thinking states, top-bar and send buttons are larger (48dp), and the first unit tests cover wake-phrase parsing, the search-submit guard, dangerous-tap words and key masking. Same signing key for release builds; your settings stay.
- **2.11** – Saved API keys are now encrypted with the Android Keystore and hidden. Each provider keeps its own key, model and saved model list, so adding OpenRouter or any OpenAI-compatible site no longer wipes the earlier key or models. Tap Save to store a key; the key box stays empty and shows only a masked label such as `••••abcd`. Leave the box empty to keep the saved key or type a new key to replace it. You can stack keys for Groq, Gemini, OpenRouter, FreeAI and custom OpenAI-compatible sites, switch between them in the provider list, and pick models from the saved list on the phone or refresh it from the provider. The separate Groq speech key is also encrypted and hidden. Old plain text keys are moved into the encrypted store on first start. Same signing key; your settings stay.
- **2.10** – Fixed app search tapping the microphone instead of the search box in YouTube and other apps. The old field finder used the first loose text match, so YouTube's "Search with your voice" mic button won over the real search bar and SkyPal opened voice search. Now SkyPal scores every candidate by its label, hint, resource id and screen layout: editable boxes and wide search bars near the top win, and mic, voice, speak and listening buttons are never tapped. If a search box is not ready, SkyPal tries the search label, then the wide search bar at the top, then taps the box and types. If a voice screen is already open, it presses back and tries the search bar again. The AI prompt also tells the model to type in the Search box and never tap a mic. This works for any app. App search uses the phone code, not the AI, so the model is not the cause; `subq-savant-1.4` reasons before it answers and is slower for chat, so use `auto/coding:free` or another fast model for quick questions. Same signing key; your settings stay.
- **2.9** – Fresh glass UI and a new animated glass orb bot. A pearl tap pointer now floats over other apps, so you can see every tap, type, scroll and swipe. It glides to the target, ripples on a tap, follows a swipe with a glowing trail, and shows a short label such as "Tap Search", "Typing iPhone 16" or "Opening WhatsApp". The floating orb's pill shows the same step. The red Stop button now cancels the running task, drops queued taps and hides the pointer. Faster: app search and typing wait for the right app window first, then start as soon as the text box or Search button is ready. Calculator keys run without fixed gaps, and screen work no longer blocks the main thread. The main screen, Settings and floating dock have a cleaner glass look, with quick example chips. The pearl pointer takes the idea of a visible cursor from Freedive on Android (seen in Levi's X post); the pointer is SkyPal's own code, with no Freedive code copied. Ideas from Skydive for iOS (Apache-2.0, no code copied): glass orb states for idle, listening and working, live step feedback, a cancel gate, and showing each step before it runs. Same signing key; your settings stay.
- **2.8** – FreeAI is a built-in provider (`https://www.freeai.com/api/v1`, model `auto/coding:free`). You can pick `subq-savant-1.4` or any chat model from the model list. The app fixes missing `/api/v1` in FreeAI links, retries the backup FreeAI host, and cleans model names such as "SubQ Savant 1.4" to `subq-savant-1.4`. SubQ Savant calls skip the fixed temperature and token cap and ask for low reasoning. The model list hides models that cannot chat. If a model rejects an optional field (temperature, token limit, reasoning, tool choice or tools), the request retries without it, so every chat model in the list can be called. 307 and 308 redirects keep the POST body. New local app search commands work by voice or typing for any app with a Search box, with no key: "In Amazon tap on Search and Type Iphone 16", "Open Flipkart and search shoes", "search shoes on Myntra". SkyPal opens the app, taps Search, types the words and starts the search. It never taps Buy, Order or Pay. The AI prompt also covers app search. Everything from 2.7 stays.
- **2.7** – Fixed the v2.6 voice and app problems, and added free phone tools (Freedive used as a reference only). The offline speech model is back to the fast model from v2.5. Groq Whisper is the main voice input when a Groq key is set: the phone words show at once, then Whisper replaces them inside about 4.5 seconds (6 seconds when the phone words are empty or missed a number). The AI step deadline is raised from 3 seconds to 12 seconds, so typed commands and normal questions no longer stop with "The AI was too slow". Opening the app no longer jumps back to the home screen while the floating bot is on, and an old assistant launch is cleared. Unit changes ("5 miles to km", "100 F to C"), world clock ("what time is it in Tokyo", "9 am in London to Tokyo") and phone answers (battery, charging, storage, uptime, Android version) now run on the phone with no key. SkyPal's own code for these tools uses Freedive (MIT) only as a reference; no freedive code is copied. The v2.6 wait-until-you-finish fix, Hindi-English commands, speech-slip fixes and English (India) default stay.
- **2.6** – Wait until you finish talking, new Hindi-English commands and speech-slip fixes. The offline model swap in 2.6 was slow and unreliable on some phones and is reverted in 2.7.
- **2.5** – Faster voice and faster tasks. Cloud speech and offline speech now race; the speech step waits at most about 1.6 seconds for Groq Whisper and then uses the phone words. Each AI step has a hard 3 second deadline and fails fast when the model is slow. New History button in the chat shows the last 20 commands with the reply and the time each one took; tap an entry to copy the old command into the box. Tap a bot reply to copy it. More YouTube commands run on the phone ("Search YouTube for cats"). Ideas from the open-source Skydive iOS project (Apache-2.0, no code copied) and the Skydive Android release: run history with timings and tap-to-copy replies.
- **2.4** – The floating bot no longer turns on by itself when you open the app. Tap the big bot face to turn it on. In the chat, tap an earlier message you sent to copy it, or hold it to put it back in the input box to edit and send again. Actions and settings are the same as v2.3.
- **2.3** – Faster wake and faster command start. The wake word runs on the phone, so the bot wakes at once with no cloud wait. Groq Whisper runs only on the command words. In cloud mode the phone shows its own words at once, then the cloud words replace them when they arrive. Network timeouts are shorter: if the cloud is slow or offline, SkyPal acts on the phone words after about 6 seconds.
- **2.2** – Say "Hey SkyPal" to start talking right away: the floating bot now turns on by itself when you open the app, the wake word also works when the bot is hidden as a dot, and the service restarts in wake mode. Speech uses Groq Whisper when you add a free Groq key, or use a Groq key as your AI key; Whisper understands many English accents. Without a Groq key, the offline model runs with a cleaner voice-recognition audio source (no echo cancel or noise suppress) and a more tolerant wake-word match. Short tones play on wake and when a task ends, an idea from the open-source MuseDive Android app (Apache-2.0, no code copied). Smaller APK: 45.7 MB instead of 95 MB (arm64-v8a only, compressed native libraries).
- **2.1** – Wake word "Hey SkyPal" while the floating bot is on (can be turned off in Settings). Smarter and faster tasks: Google Maps navigation and nearby search by voice with no key; new `navigate`, `fill_form`, `swipe_screen` and `wait` tools; safety block so the AI never taps Send, Submit, Pay, Order, Confirm, Delete or Post buttons on its own; shorter AI planning prompt that reuses screen text and verifies steps. Some task ideas come from the open-source Poki iPhone agent (AGPL, no code copied). API keys stay as the fallback for open questions and hard tasks.
- **2.0** – Fully offline voice input. Android's built-in SpeechRecognizer and the cloud speech path are replaced by a 16 kHz PCM pipeline with the Voice Communication audio source, NoiseSuppressor and AcousticEchoCanceler, a Silero VAD noise gate, and a streaming Zipformer (Sherpa-ONNX) with live partial text and fast trailing-silence endpointing. Voice output, cloud AI and command logic are unchanged. The APK is about 95 MB because the English model is inside.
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

## Third-party notices

- **Freedive** (https://github.com/LarryWg/freedive, MIT License): used as a reference only for which small phone tools are useful. No freedive code is copied. SkyPal's `LocalAnswers.java` is its own code.

## License

No license file is added yet. All rights reserved by the author.

---

## 2.13 — noisy rooms, faster actions, research notes (Dec 2026)

### What changed vs 2.12

- **Noisy-background voice.** The device recogniser (English (India) by default) now
  reports a live mic level — `Listening`, `Noisy`, or `Too quiet` with a fix-it hint —
  in the floating pill and status line. On no-match / speech-timeout it retries with the
  next locale (saved language, then `en-US`, then `en-IN`) and a clearer prompt instead
  of giving up silently, and it picks the best transcript by recogniser confidence.
- **Processed audio for the Whisper fallback.** When you have saved your own Groq key,
  `CloudStt` records 16 kHz mono WAV through `AudioRecord` (VOICE_COMMUNICATION first,
  plain mic as fallback) with platform echo cancellation, automatic gain and noise
  suppression enabled where the phone offers them, energy voice-activity ending, and
  level metering. If that front-end cannot start, the old MediaRecorder AAC path is used.
  Note the honest limit: Android's device SpeechRecognizer cannot accept our processed
  audio, so the device path relies on the level meter + retries; tap-to-talk remains the
  reliable fallback in very loud rooms.
- **Faster, verified actions.** Fixed sleeps after taps are replaced by polling for a
  screen change (short interval, capped timeout) in the WhatsApp contact loop, app
  search, calculator and tap-retry paths; `read_screen` reuses a snapshot for 400 ms
  within a step; a failed tap gets one fresh-tree retry after a short poll. Remaining
  `Thread.sleep` calls are only the poll intervals themselves. Multi-step cloud runs
  keep a hard 12-step budget (`Brain.MAX_STEPS`) on top of the existing cancellable run
  (red Stop button). Local fast-path commands still run before any AI call.
- **Sellable polish.** Added `LICENSE` (MIT). See privacy, key and signing notes below.

### Research notes — other Skydive-style builds checked

| Repo | Adopted for SkyPal | Rejected / not adopted |
| --- | --- | --- |
| dimivelev/droiddive-android | AudioRecord with VOICE_COMMUNICATION + mic fallback, best-effort echo/noise effects by session id, bounded stop | Gemini Live streaming as the core path |
| omarourrami0-droid/skypilot-android | AEC + AGC + NS "enable if available", risky-button confirmation floor ideas | Shell tools, trust-dial complexity, multi-provider live stack |
| colonelpanic8/freefall | Bounded retry thinking for failed audio (no infinite restart loops) | Rust/WebRTC PC-relay architecture |
| nawalmnit/SkyPilot | Step budget, cancellable run, confirmation + password-field pauses, step logs | Kotlin/Compose rewrite |
| Whom001x/Skydive-Android | Stop-anytime and idle status clarity | Remote screen-share relay model |
| kisara115522/Skydive-Mobile (iOS) | Pairing/privacy clarity thinking | Mac companion over LAN/Tailscale |
| manuelpaulo/awesome-skydive-alternatives | Inventory source for the list above | — (no code patterns) |

SkyPal stays a single on-phone Java app: gestures only ever run after the user invokes
the assistant with the accessibility service on, and the dangerous-tap guard
(Send/Pay/Delete/… left for the user) is unchanged.

### Privacy model

- Voice commands are recognised **on the phone** by Android's speech service by default.
- Audio leaves the device **only** in the Whisper fallback, only when the device
  recogniser cannot help, and only to Groq with **your own** API key.
- Text commands go to the AI provider whose key **you** paste in Settings (BYOK).
  No shared or bundled key ships in the app or this repo.
- Screen reading happens only while a command runs, in the accessibility service.

### Keys (BYOK)

Open Settings and paste a free-tier key (Groq works well for speech and chat). Keys are
stored encrypted on the phone (KeyVault fails closed — saved keys from older builds may
need one re-entry). Never commit a key to GitHub; a leaked key must be revoked in the
provider console.

### Release signing (so updates install cleanly)

Debug APKs (like the downloadable `SkyPal-v2.14-debug.apk`) are signed with the debug
key: install them fresh (uninstall any release-signed build first). For a sellable
release, create your own keystore once, keep it secret and backed up, put a
`keystore.properties` next to `android/` (see `android/app/build.gradle` — it is
git-ignored), then build the release variant. Use the **same** keystore for every
future update and every store; losing it means users must uninstall to change keys.

### Store-readiness checklist (not approval — a checklist)

- [ ] MIT `LICENSE` present (done, 2.13)
- [ ] Privacy policy hosted and linked (mic/speech, screen control, third-party AI)
- [ ] Permission justifications ready (mic, overlay, accessibility, notifications)
- [ ] Release-signed AAB/APK built with your keystore; versionCode bumped per release
- [ ] Data-safety / AI-use declarations filled per store rules
- [ ] On-device test pass on a real phone in a noisy room (en-IN speech, wake word,
      taps across your top apps) — automated unit tests cannot prove this
## 2.14 — stable level meter, listen-until-stop, Gemini Live option (Dec 2026)

### Why 2.13 flickered and said "voice too low"

2.13 classified every recogniser RMS callback independently against fixed
thresholds (below 0.5 dB = "Too quiet"). On phones where the recogniser RMS stays
near zero even at close range, that meant a permanent false "Too quiet" and rapid
Listening/Noisy flipping. The 2.14 `AudioLevel.Tracker` fixes the root cause:
exponential smoothing, a rolling learned noise floor, 4 dB/2 dB speech
hysteresis, ~700 ms state debounce, and "Too quiet" only after ~900 ms of
sustained near-floor energy with proof the meter responds. In device-recogniser
mode the meter uses the recogniser's own RMS — no second recorder ever opens the
mic, so nothing fights over it. The main screen shows a level bar (percent +
5-segment indicator) next to the live partial transcript.

### Listen until you stop, then act

Tap-to-talk sessions keep accepting partial results while you speak. When no new
partial arrives for about 900 ms and the level tracker agrees you have stopped,
the session finalises, the orb/status shows "Got it — doing it…" (with a short
beep in the floating bot), and only then does `Brain` run the command. Tunables
live in one place (`DeviceStt.END_SILENCE_MS`). Tapping the orb/mic while speaking
finishes immediately; Stop cancels without executing. No-match locale retries
stay bounded (at most 3 attempts). The no-key default path is unchanged and free.

### Gemini Live — is it possible, and what are the limits?

Yes. 2.14 implements it for real as an opt-in provider (`GeminiLiveStt`, OkHttp
WebSocket), built from Google's official Live API docs
(https://ai.google.dev/gemini-api/docs/live-api and
https://ai.google.dev/gemini-api/docs/live-api/live-transcribe):

- Dedicated transcription model `gemini-transcribe-live-1` (Stable/GA) on the
  `BidiGenerateContent` WebSocket; raw 16-bit mono PCM at 16 kHz, no WAV header.
- Server voice-activity detection by default, plus this client's hybrid
  end-of-speech signal; interim transcripts while you talk, finalised segments
  when you stop (`turnComplete`).
- Language codes are passed when you set one; an empty list lets Google detect
  automatically (English (India) included among its languages).
- Session cap: transcription sessions run up to about 10 minutes (the app caps
  its own session at 9 minutes); connections idle out after setup if unused.
- **Usage/cost:** there is a free tier, but it is rate- and usage-limited
  (requests/tokens per minute and per day) and Google can change those limits;
  beyond the free tier the model is billed per token on a paid plan. Free-tier
  content may be used by Google to improve its products. Free does not mean
  unlimited — check https://ai.google.dev/gemini-api/docs/pricing before relying
  on it.
- **Privacy:** in this mode your tapped-session audio is sent to Google for
  transcription. Nothing streams in the background, the wake word never uses
  Gemini Live, and on any error SkyPal falls back to the phone recogniser, then
  Groq Whisper if you saved that key.
- **Keys (BYOK):** paste your own Gemini key in Settings (or reuse a saved Gemini
  AI provider key). No key is bundled in the app or this repo. Keys are stored
  encrypted via KeyVault, which fails closed. Ephemeral-token flows for
  client-side apps exist in Google's docs; this build uses the documented
  direct key route because it is a personal BYOK app — do not reuse this pattern
  in a shipped multi-user product without a backend token broker.

### Tests

29 JVM unit tests, all passing (`testDebugUnitTest`): ActionExecutor 3,
AudioLevel 11 (including adaptive-floor, hysteresis/debounce, stuck-RMS and
sustained-quiet regressions), DeviceStt 6, GeminiLiveStt 6 (setup/audio JSON,
interim vs final extraction, turn detection, segment de-duping), KeyVault 3.
Automated tests cannot prove real-phone behaviour in noise — please test the
level bar close to the mic, en-IN accuracy in a noisy room, and Gemini Live with
your own key on your phone, and note which apps/tasks still miss.

