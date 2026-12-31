# Dilmaç

[![Support me on Ko-fi](https://img.shields.io/badge/Support%20me-Ko--fi-FF5E5B?logo=ko-fi&logoColor=white&style=for-the-badge)](https://ko-fi.com/ttabouch12)

Free, real-time speech translation for Android (Turkish ↔ English first, more languages later):
live captions with speaker labels, translated voice in your headphones, and phone-call
translation through [SimBridge](https://github.com/ttabouch12/simbridge).

## Features

- **Hears only people, only nearby:** Silero voice detection ignores noise, music and TV; a
  loudness gate ignores far-away voices; a GTCRN noise filter cleans what's left
- **Each person separately:** the pyannote speaker splitter cuts speech where the speaker changes,
  CAM++ voice fingerprints tell Person 1, 2, 3… apart, and overlapping talk is flagged
- **Which voice is mine:** by language with one other person, by a taught voice when several
  people speak the same language
- **Engines you choose, cloud or offline:** Groq Whisper large-v3-turbo / Gemini / the phone's own
  recogniser for speech; Groq LLM / Gemini / ML Kit for translation (LLMs get the conversation as
  context). Free keys; automatic offline fallback
- **Saved transcripts** with share and delete, a live **log viewer**, a health check and an
  **engine comparison** that runs one recording through every engine
- Material You design with a themed icon

## Status (older notes)

**Step 0 – Lab build.** The current app is a test bench that measures, on your own phone,
every engine the real app will choose between:

1. Device and audio routes
2. On-device speech recognition support (Turkish / English)
3. On-device Turkish recognition + ML Kit translation, with timings
4. On-device English recognition + ML Kit translation, with timings
5. ML Kit translation speed
6. Gemini Live Translate (free tier) latency and stall detection
7. Whether the phone mic and a Bluetooth headset mic can record at the same time
8. Text-to-speech start-up time

## Install

Download `dilmac.apk` from the [latest release](../../releases/tag/latest) on the phone and open it.

A Gemini API key (free, from [Google AI Studio](https://aistudio.google.com/apikey)) is only needed
for test 6. It is typed into the app and stays on the phone; it is never part of this repository.

## Building

GitHub Actions builds and tests every push to `main` and publishes the APK to the `latest` release.
Locally: download the two files the workflow fetches (sherpa-onnx AAR into `app/libs/`,
the CAM++ voice model into `app/src/main/assets/`), then `./gradlew assembleDebug`.

## Credits

- [Gemini Live API](https://ai.google.dev/gemini-api/docs/live-api/live-translate) – live speech translation
- [ML Kit Translation](https://developers.google.com/ml-kit/language/translation) – on-device translation
- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx): Silero VAD, GTCRN noise filter, pyannote segmentation 3.0 and the [3D-Speaker](https://github.com/modelscope/3D-Speaker) CAM++ model, all offline
- [Groq](https://console.groq.com) (Whisper large-v3-turbo, open LLMs) and [Gemini](https://aistudio.google.com) free tiers
- Ideas from [Whisper-Streaming / SimulStreaming](https://github.com/ufal/SimulStreaming) and [RTranslator](https://github.com/niedev/RTranslator)
- [OkHttp](https://square.github.io/okhttp/) – WebSocket client
- Inspired by [RTranslator](https://github.com/niedev/RTranslator)

## ☕ Support

This project is free and always will be. If it saved you time, or gave an old device a second life,
you can buy me a coffee. It's completely optional: stars, bug reports and pull requests help just as much.

<p>
  <a href="https://ko-fi.com/ttabouch12"><img src="https://ko-fi.com/img/githubbutton_sm.svg" alt="Support me on Ko-fi" height="36"></a>
  <a href="https://github.com/ttabouch12/simbridge/blob/main/docs/donate.md#binance"><img src="https://raw.githubusercontent.com/ttabouch12/simbridge/main/docs/images/donate/binance.svg" alt="Support me on Binance" height="36"></a>
  <a href="https://github.com/ttabouch12/simbridge/blob/main/docs/donate.md#monero"><img src="https://raw.githubusercontent.com/ttabouch12/simbridge/main/docs/images/donate/monero.svg" alt="Support me with Monero" height="36"></a>
</p>
