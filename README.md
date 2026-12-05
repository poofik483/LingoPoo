# LingoPoo

LingoPoo is an Android app for practicing languages with an AI tutor. The app is fully AI-generated and still in development. The developer is too lazy to do anything with it by hand.

## Known issues

- Speech recognition can misidentify speech in another language as the target language, which can affect assessment results.
- Call startup has sometimes stopped after the first Gemini model failed, even with model rotation enabled.
- During the first assessment call, the tutor may say it’s finishing and preparing results while leaving the call open.
- Practice once crashed after loading for about 20 seconds. The crash hasn’t been reproduced.

## Quick start

1. Download the APK from [GitHub Releases](https://github.com/poofik483/LingoPoo/releases). Choose **arm64-v8a** for most modern Android phones, or **armeabi-v7a** for 32-bit ARM. Android 8.0 or later is required.
2. Open **Settings → API keys**. Add a **Groq** key for speech recognition and configure a chat provider and model. If you choose **Fish Audio** or **ElevenLabs** for the tutor’s voice, add that provider’s key too. Save your ElevenLabs key before previewing its voices.
3. In **Profile**, set the language you’re learning and the language you want explanations in. Open **Call**, pick a scenario and tutor settings, then tap the phone button.

## Where to find things

| Tab | What you can do there |
| --- | --- |
| **Call** | Pick a scenario, AI service, tutor personality, correction style, and voice service. During the call you can replay the tutor’s last line, mute, hang up, switch to long answers, or toggle translation. |
| **Practice** | Work through exercises such as grammar, reading, writing, and listening. Start either exam from the cards at the top. |
| **Profile** | Set your languages and level, see your estimated level, pick voices, change caption preferences, and open the avatar editor. |
| **Settings** | Change appearance, manage API keys and models, and download the on-device voice model. |

<p>
  <img src="docs/screenshots/Image1_call_screen.jpg" width="155" alt="Call setup">
  <img src="docs/screenshots/Image1_1_call.jpg" width="155" alt="Live tutor call">
  <img src="docs/screenshots/Image2_practice_screen.jpg" width="155" alt="Practice and exam options">
</p>
<p>
  <img src="docs/screenshots/Image3_profile_screen.jpg" width="155" alt="Profile, language and voice settings">
  <img src="docs/screenshots/Image3_1_avatar_customization.jpg" width="155" alt="Avatar customization">
  <img src="docs/screenshots/Image4_settings_screen.jpg" width="155" alt="Appearance and API settings">
</p>

## Exams

- **Take an exam** is a shorter IELTS-style assessment. Set aside about **45 minutes in one sitting** for Reading & Language Use, Listening, Writing, and a short Speaking interview. You’ll get less feedback along the way than in regular practice.
- **Final exam** is a **2–3 hour IELTS Academic simulation**. It has 40 Listening questions across four parts, 40 Reading questions across three passages, two Writing tasks, and three Speaking parts. Sections are marked and saved as you finish them. You can leave and resume from **Practice → Continue final exam**. Your overall result appears after all four sections are complete.

Any IELTS-style band or CEFR level shown is an AI estimate. It has no official standing.

## SonicTTS

**SonicTTS** is the app’s name for **Supertonic**, an on-device speech synthesis model. Download the model in **Settings → SonicTTS**, select SonicTTS in **Call → TTS Service**, and choose a speaker under **Profile → SonicTTS voice**. Speech synthesis runs offline after the download. Tutor responses and speech recognition still use the configured online providers.

[Supertonic by Supertone](https://github.com/supertone-inc/supertonic) · [sherpa-onnx runtime and model packages](https://github.com/k2-fsa/sherpa-onnx)

## License

LingoPoo's own source code and documentation are available under the [MIT License](LICENSE).
Third-party components, including the Supertonic model and sherpa-onnx runtime, remain subject to their respective licenses.
