# Renai

An Android AI assistant with on-device models, conversational voice, memory, web tools, and a coding workspace.

**Version:** 0.8.1.0 · **Status:** In development · **License:** GPLv3

## Features

- **Local model inference:** Run compatible `.litertlm` models through LiteRT or `.gguf` models through the native `llama.cpp` engine. Available acceleration depends on the model and device. GGUF inference requires the native engine to be built; without local `.local/llama.cpp` source, the build contains a stub bridge.
- **Chat and memory:** Separate conversations, editable long-term memory, retrieval of relevant earlier exchanges, rolling continuity summaries, and local text/Markdown/code attachments that add budgeted context to a turn.
- **Voice:** Voice calls with speech detection, streaming replies, downloadable neural TTS, and Android speech service fallbacks.
- **Image Studio:** Local Stable Diffusion image generation with a private, persistent gallery after a one-time model download.
- **Web tools:** Optional search, page reading, and an integrated mini-browser with page-to-chat context.
- **Coding workspace:** Template projects, file editing, code retrieval, and an agent that stages proposed file changes for review.
- **Personalization:** Themes, backgrounds, and the animated Dreadmire mascot.

Renai combines local processing with connected features. Model and voice downloads, web browsing, and some Android speech services can use the network. Image generation runs on-device after its model is downloaded. Availability and behavior depend on the installed models, Android services, and device. The application does not promise that every feature works offline or that no data leaves the device.

## Requirements and setup

- Android 15 or later (API 35+), on a 64-bit ARM device (`arm64-v8a`).
- A compatible `.litertlm` or `.gguf` chat model and enough free storage and memory for it. GGUF inference requires a build with the native `llama.cpp` engine.
- Additional voice model downloads for neural TTS; web features require a connection.

Build or install the app, complete onboarding, and select a compatible model in Settings. Configure acceleration, voice, and web features there. Hardware support and model modality support vary; validate your chosen configuration on the device.

The workspace stores its projects inside the app. It provides an editor and agent tools; project compilation, execution, and arbitrary filesystem access are not currently part of that workflow.

## Development

Open this repository in Android Studio, select JDK 21, and let Gradle sync. The Android SDK path belongs in the ignored `local.properties` file.

```powershell
# Package a debug APK
.\gradlew.bat assembleDebug

# Run JVM unit tests
.\gradlew.bat testDebugUnitTest

# Install on a connected supported device
.\gradlew.bat installDebug
```

The debug APK is generated under `app/build/outputs/apk/debug/`.

The debug variant can connect to the desktop Renai DevTools companion for local runtime inspection and device checks. See the [DevTools guide](tooling/renai-devtools/README.md) for setup and commands.

- [Developer guide](DEVELOPERS.md): build workflow, conventions, and validation.
- [Architecture](docs/architecture.md): component responsibilities and data flow.
- [Repository layout](docs/repository-layout.md): where code, assets, and local artifacts belong.
- [Changelog](CHANGELOG.md): development history.

## License and models

Application source is licensed under [GNU GPLv3](LICENSE). See [third-party notices](THIRD_PARTY_NOTICES) for bundled dependencies. Models and downloaded voice assets have their own terms; Gemma models are subject to the [Gemma Terms of Use](https://ai.google.dev/gemma/terms).
