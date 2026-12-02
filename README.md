# Renai

**Your phone's tiny overachiever.**

Because your data deserves better than being Big Tech's side chick.

**Version:** 0.8.1.0 · **Status:** In development · **License:** GPLv3

## Why This Damn Thing Exists

AI should be useful without turning every conversation into a tiny data-extraction side quest. Renai is an indie-built Android assistant that can run its main inference right on your phone. No cloud model required for local chat. No subscription bouncer at the door. Just pick a model, give it room to breathe, and see what your hardware can do.

This isn't a 200-person product team's victory lap. It's a scrappy project, built one subsystem at a time, trying to make local AI on Android actually useful. It ships ambitious features, then occasionally finds a new edge case the hard way. That's the deal.

## The Stuff That Actually Slaps

1. **Local AI, in your pocket**

   Run compatible `.litertlm` models through LiteRT or `.gguf` models through the native `llama.cpp` engine. GPU, NPU, and CPU support depends on your device and model. GGUF needs a build with the native engine; without a local `.local/llama.cpp` checkout, the app builds with a stub bridge instead.

2. **Memory that doesn't have a 20-message attention span**

   Renai can distill durable facts, recall relevant older conversations, and keep a separate continuity digest for long chats. You can inspect and edit long-term memory. Incognito chats stay out of regular session storage and are purged when the app closes.

3. **Voice, without the walkie-talkie cosplay**

   Talk with speech detection, streaming replies, downloadable neural voices, and Android speech-service fallbacks. The path that works depends on the model and services available on your device.

4. **Image Studio**

   Make images locally with Stable Diffusion after downloading its model once. Renai keeps a private gallery, saves the generation seed so you can repeat a result, and lets you share or save images when you choose.

5. **Web tools and a coding workspace**

   Web search and page reading are optional. The workspace gives you an app-contained project editor, code retrieval, and a ReAct agent that stages proposed edits for your review. It doesn't compile or run projects or rummage through your phone's filesystem.

6. **Make it yours**

   Themes, backgrounds, rounded capsules everywhere, and Dreadmire—the animated mascot with more stage presence than strictly necessary.

## Local First, With the Fine Print

Most model inference can stay on-device once you've installed a model. Model and voice downloads use the network; optional web browsing uses it too, and some Android speech services may connect. So: local-first, yes. A magical “nothing ever leaves this phone” promise, no.

Chat data is stored locally in Room, but the app does not encrypt that database. The app lock protects access to Renai's screens; it is not an encrypted vault. Pick the setup that fits your needs, and check the behavior of any Android speech service you enable.

## Get Renai Running

- Android 15 or later (API 35+) on a 64-bit ARM device (`arm64-v8a`).
- A compatible `.litertlm` or `.gguf` model, plus enough free storage and memory for it.
- Extra downloads for neural voices and Image Studio; a connection for web features.

Install the app, finish onboarding, and choose a model in Settings. Then tune acceleration, voice, and web access to taste. Model support and hardware behavior vary, so your mileage will depend on the phone in your pocket.

## Dev Corner

Open the project in Android Studio with JDK 21 and let Gradle sync. Keep your Android SDK path in the ignored `local.properties` file.

```powershell
# Build the debug APK
.\gradlew.bat assembleDebug

# Run the Android JVM unit tests
.\gradlew.bat testDebugUnitTest

# Install on a connected device
.\gradlew.bat installDebug

# Start the desktop debug workbench (debug app + authorized ADB device required)
.\gradlew.bat -p tooling/renai-devtools run --args="ui"
```

The APK lands under `app/build/outputs/apk/debug/`. The DevTools companion can inspect a debug app over ADB; it is not part of release builds. See its [setup and command guide](tooling/renai-devtools/README.md).

- [Developer guide](DEVELOPERS.md): conventions, build workflow, and validation.
- [Architecture](docs/architecture.md): how the moving parts fit together.
- [Repository layout](docs/repository-layout.md): where code, assets, and local files belong.
- [Changelog](CHANGELOG.md): what changed and when.

## License and Models

Application source is licensed under [GNU GPLv3](LICENSE). See [third-party notices](THIRD_PARTY_NOTICES) for bundled dependencies. Models and downloaded voice assets have their own terms; Gemma models are subject to the [Gemma Terms of Use](https://ai.google.dev/gemma/terms).
