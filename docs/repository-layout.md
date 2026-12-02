# Repository layout

## Root files

Keep the root focused on app entry documentation, licensing, and Android build configuration.

| Path | Purpose |
| --- | --- |
| `README.md` | Product overview, requirements, and quick start |
| `DEVELOPERS.md` | Development workflow and engineering conventions |
| `CHANGELOG.md` | Release and development history |
| `docs/` | Architecture and repository documentation |
| `tooling/renai-devtools/` | Separate Kotlin/JVM desktop companion for the debug runtime bridge |
| `app/` | Android source, resources, assets, and tests |
| `gradle/`, `gradlew`, `gradlew.bat` | Gradle wrapper and dependency catalog |
| `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties` | Shared build configuration |
| `LICENSE`, `THIRD_PARTY_NOTICES` | License and attribution |

## Application code

All Kotlin packages are rooted at `app/src/main/java/com/birkneo/Renai/`.

| Package | Contents |
| --- | --- |
| `ai/` | LiteRT/GGUF inference, engine routing, prompts, memory and continuity compaction, embeddings, persistence service |
| `ai/agent/` | Agent actions, parsing, execution loop, and tools |
| `ai/engine/` | Shared inference interface, LiteRT adapter, GGUF engine, and JNI bridge |
| `ai/tts/`, `ai/voice/`, `ai/assistant/` | Neural synthesis, speech/VAD, and digital-assistant inference/overlay state |
| `ai/images/` | On-device image-generation engine and private generated-image history |
| `data/` | Room entities/DAOs, repositories, workspace storage, web access |
| `ui/chat/` | Chat screen, shared ViewModel, operation files, conversation archive export/import |
| `ui/chat/components/` | Message shell, Markdown parser/renderers, input, mini-browser |
| `ui/workspace/`, `ui/voice/`, `ui/assistant/` | Workspace, voice-call, and assistant overlay screens |
| `ui/images/` | Dedicated image-generation screen and its shared ViewModel operations |
| `ui/isolates/`, `ui/settings/`, `ui/onboarding/` | Session list, settings, onboarding |
| `ui/mascot/`, `ui/personalization/`, `ui/theme/` | Mascot rendering, backgrounds, visual theme |
| `ui/startup/` | Cold-start phase and model auto-load policy |
| `debug/` | Shared debug bridge contracts and debug fault hooks |
| `settings/`, `service/`, `di/`, `util/` | Preferences, Android services, dependency assembly, media helpers |

JVM tests live under `app/src/test/`; Android device tests live under `app/src/androidTest/`. Runtime resources and shipped model/mascot assets belong under `app/src/main/res/` and `app/src/main/assets/`.

Variant-specific debug infrastructure is under `app/src/debug/`; `app/src/release/` contains release-safe bridge substitutes. The separate desktop companion has its own Gradle settings and tests under `tooling/renai-devtools/` and is run with the root Gradle wrapper using `-p tooling/renai-devtools`.

## Generated and local files

These paths are ignored and should not be committed:

- Any `build/` directory: APKs, generated sources, and reports.
- `.gradle/`, `.kotlin/`, `.idea/`: tool caches and local IDE state.
- `local.properties`: the developer's Android SDK path.
- `.artifacts/`, `.agent/`: local agent plans and investigation history; an existing tracked `.agent/.aiexclude` remains part of repository configuration.
- `.local/`: local development journal, recoverable cleanup archives, private database snapshots, disposable investigation output, and the optional `llama.cpp` checkout used for native GGUF builds (CMake falls back to a stub bridge if absent). Keep private data and recovery archives; remove disposable logs/screenshots when their investigation is complete.
- `input_images/`: local reference input, separate from shipped application assets.

The cleanup archive under `.local/cleanup-archive/` contains the former root `temp.txt` source snapshot and pre-cleanup copies of edited files. Keep new scratch output in `.local/` instead of adding loose files to the root.
