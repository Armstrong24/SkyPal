# SkyPal on free stores

SkyPal is free for users. These stores cost no money to join. Do not pay for Google Play yet.

## Where to publish

| Store | Cost | File | Notes |
| --- | --- | --- | --- |
| Samsung Galaxy Store | Free | `SkyPal-v2.13-debug.apk` | Needs a Samsung account. Good for Galaxy phones. |
| Huawei AppGallery | Free | `SkyPal-v2.13-debug.apk` | Needs a Huawei developer account. Good for Huawei phones. |
| F-Droid | Free | Source code | Open source apps only. SkyPal ships an MIT LICENSE file in the repo root. |
| Own site (this repo) | Free | `SkyPal-v2.13-debug.apk` | Live now. Use it in every store listing as the web link. |

Stores that cost money or are not a good fit now:

- Google Play: US$25 one-time. New personal accounts also need 12 testers for 14 days.
- Amazon Appstore: Fire devices only now.
- Aptoide: manual review path costs €69 per year.

## Before you submit

- Host the privacy policy page on your site. List: microphone and speech data, cloud AI keys, screen control (accessibility), and that data goes only to the provider the user sets.
- Say why SkyPal needs each permission in the store form:
  - Microphone: voice commands.
  - Display over other apps: floating glass orb and step pill.
  - Accessibility service: read the screen, tap and type only when the user gives a command, and show a pearl pointer for each step.
  - Notifications: keep the bot service running.
- Declare that SkyPal uses AI and sends text to a third-party AI provider when the user adds a key.
- Use the same signing key for every store update.

## Listing text (ready to paste)

**App name:** SkyPal

**Short description (up to 80 characters):**
Voice copilot for Android. Tap the glass orb, talk, and watch each step.

**Full description:**

SkyPal is a free voice copilot for Android. A small glass orb floats on your screen in a clean glass dock. Tap it and talk. A soft pearl pointer shows every tap, type, scroll and swipe, so you always know what SkyPal is doing.

SkyPal can:
- Open apps and web pages
- Set alarms and timers
- Call or text a number
- Send a WhatsApp message by contact name
- Turn on the flashlight and change volume
- Do math, time and date on the phone
- Answer questions and run multi-step tasks with your own free AI key
- Read the screen, tap and type with the screen control service
- Show a pearl pointer with a short step label for each screen action
- Cancel a running task at once with the red Stop button
- Use voice in English (India) by default, with retries in noisy rooms and an optional free Groq Whisper key (your own key) as fallback
- Say "Hey SkyPal" to start talking

Phone actions run on the phone with no API key. Your keys stay on the phone. The app has no ads and no tracking.

**Category:** Tools

**Contact:** your email or GitHub link

**Privacy policy URL:** link to your privacy policy page on your site
