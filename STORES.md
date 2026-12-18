# SkyPal on free stores

SkyPal is free for users. These stores cost no money to join. Do not pay for Google Play yet.

## Where to publish

| Store | Cost | File | Notes |
| --- | --- | --- | --- |
| Samsung Galaxy Store | Free | `SkyPal-v2.2.aab` or `SkyPal-v2.2.apk` | Needs a Samsung account. Good for Galaxy phones. |
| Huawei AppGallery | Free | `SkyPal-v2.2.aab` or `SkyPal-v2.2.apk` | Needs a Huawei developer account. Good for Huawei phones. |
| F-Droid | Free | Source code | Open source apps only. SkyPal has no license file yet. Add an open-source license (for example MIT) before you submit. |
| Own site (this repo) | Free | `SkyPal-v2.2.apk` | Live now. Use it in every store listing as the web link. |

Stores that cost money or are not a good fit now:

- Google Play: US$25 one-time. New personal accounts also need 12 testers for 14 days.
- Amazon Appstore: Fire devices only now.
- Aptoide: manual review path costs €69 per year.

## Before you submit

- Host the privacy policy page on your site. List: microphone and speech data, cloud AI keys, screen control (accessibility), and that data goes only to the provider the user sets.
- Say why SkyPal needs each permission in the store form:
  - Microphone: voice commands.
  - Display over other apps: floating bot face.
  - Accessibility service: read the screen and tap items only when the user gives a command.
  - Notifications: keep the bot service running.
- Declare that SkyPal uses AI and sends text to a third-party AI provider when the user adds a key.
- Use the same signing key for every store update.

## Listing text (ready to paste)

**App name:** SkyPal

**Short description (up to 80 characters):**
Voice copilot for Android. Talk to the bot face to open apps, set alarms and more.

**Full description:**

SkyPal is a free voice copilot for Android. A small bot face floats on your screen. Tap it and talk.

SkyPal can:
- Open apps and web pages
- Set alarms and timers
- Call or text a number
- Send a WhatsApp message by contact name
- Turn on the flashlight and change volume
- Do math, time and date on the phone
- Answer questions and run multi-step tasks with your own free AI key
- Read the screen and tap items with the screen control service
- Use voice with the offline model or a free Groq Whisper key for many English accents
- Say "Hey SkyPal" to start talking

Phone actions run on the phone with no API key. Your keys stay on the phone. The app has no ads and no tracking.

**Category:** Tools

**Contact:** your email or GitHub link

**Privacy policy URL:** link to your privacy policy page on your site
