# Renai DevTools

The Renai DevTools companion is a separate Kotlin/JVM desktop application for inspecting and exercising a Renai **debug** build over ADB. It provides a local web workbench and CLI for runtime snapshots, structured events, prompt and retrieval diagnostics, verification suites, and selected device-side actions.

## Requirements

- JDK 21.
- Android Platform Tools (`adb`) available on `PATH`, or a custom ADB path supplied to the CLI.
- Renai installed from the debug variant on an authorized, connected device or emulator.

The bridge is absent from release behavior: the release source set supplies a no-op implementation and does not start a server.

## Start the workbench

From the repository root, build/install the app and launch the desktop web workbench:

```powershell
.\gradlew.bat assembleDebug installDebug
.\gradlew.bat -p tooling/renai-devtools run --args="ui"
```

The workbench serves on `http://127.0.0.1:19877` by default. It discovers connected ADB devices, forwards the debug bridge, reads its per-install token through ADB `run-as`, and connects automatically. For multiple devices, select one with `--serial <device-id>`; use `--tcp-fallback` if abstract-socket forwarding is unavailable. The device server binds only to loopback TCP and Android's `renai_debug_v1` abstract socket.

## CLI commands

Use the same root wrapper and project path to run a command:

```powershell
.\gradlew.bat -p tooling/renai-devtools run --args="devices"
.\gradlew.bat -p tooling/renai-devtools run --args="forward --serial emulator-5554"
.\gradlew.bat -p tooling/renai-devtools run --args="rpc system.info"
.\gradlew.bat -p tooling/renai-devtools run --args="watch"
.\gradlew.bat -p tooling/renai-devtools run --args="test --suite all"
.\gradlew.bat -p tooling/renai-devtools run --args="hud off"
.\gradlew.bat -p tooling/renai-devtools run --args="push-wav C:\temp\sample.wav"
```

Supported verification suite names are `all`, `system`, `sqlite`, `assistant`, `web`, `rag`, `workspace`, `voice`, and `settings`. Add `--junit <path>` to write a JUnit XML report. `--ndjson` selects newline-delimited JSON over the forwarded socket; HTTP/WebSocket is the default transport. Run `run` with no command for the full usage text.

The bridge exposes diagnostics and test hooks across chat, inference, memory/RAG, workspace, voice, assistant, image generation, web browsing, settings, and persistence. Some RPC calls can change debug app state, including sessions, workspace proposals, and settings. Use a disposable debug profile for write workflows. Prompt previews and event attributes can contain conversation-derived content; treat them as private and do not include bridge tokens or raw logs in issue reports.

## Tests

The desktop client's JVM tests can be run independently:

```powershell
.\gradlew.bat -p tooling/renai-devtools test
```

This tests the companion client and report formatting. The `test --suite ...` CLI command invokes the app-side runtime verification suite and requires a connected debug app.
