package com.birkneo.renai.devtools

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlin.system.exitProcess

private val prettyJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    prettyPrint = true
}

/**
 * Entry point for Renai Companion DevTools (`renai-devtools`).
 *
 * Subcommands:
 * - `ui` (default): Sets up ADB transport socket if device attached & launches dark-mode Web UI on `http://127.0.0.1:19877`
 * - `devices`: Lists connected ADB devices
 * - `forward`: Forwards `tcp:<port>` -> `localabstract:renai_debug_v1` (or `tcp:19876`) & prints token/metadata
 * - `rpc <method> [jsonParams]`: Sends one JSON-RPC 2.0 call over HTTP/WS or `--ndjson` raw socket
 * - `watch`: Streams live events over the ADB transport socket to stdout
 * - `test [--suite <name>] [--junit <path>]`: Runs automated verification suite against live Renai debug app
 * - `hud <on|off>`: Toggles the floating in-app HUD pill via ADB broadcast
 * - `push-wav <localPath>`: Stages a 16kHz mono WAV into Renai's app sandbox for `voice.inject_wav`
 */
fun main(args: Array<String>) {
    val parsed = parseCliArgs(args)
    val cmd = parsed.positional.firstOrNull() ?: "ui"
    val adb = AdbBridge(parsed.flags["adb"])
    val port = parsed.flags["port"]?.toIntOrNull() ?: 19876
    val uiPort = parsed.flags["ui-port"]?.toIntOrNull() ?: 19877
    val serial = parsed.flags["serial"]
    val useNdjson = parsed.booleans.contains("ndjson")
    val useTcpFallback = parsed.booleans.contains("tcp-fallback")

    val client = RenaiDebugClient(
        host = parsed.flags["host"] ?: "127.0.0.1",
        port = port,
        token = parsed.flags["token"] ?: "",
        mode = if (useNdjson) TransportMode.NDJSON_SOCKET else TransportMode.HTTP_WS
    )

    fun autoConnectIfNeeded() {
        if (!parsed.booleans.contains("no-forward")) {
            val devices = adb.listDevices().filter { it.state == "device" }
            if (devices.isNotEmpty()) {
                adb.forwardTransportSocket(serial, port, useTcpFallback = useTcpFallback)
                if (client.token.isBlank()) {
                    adb.readBridgeMetadata(serial).onSuccess { meta ->
                        if (meta.token.isNotBlank()) client.token = meta.token
                    }
                }
            }
        }
    }

    when (cmd) {
        "devices" -> {
            val devices = adb.listDevices()
            if (devices.isEmpty()) {
                println("No ADB devices detected (adb=${adb.resolveAdbExecutable()}).")
            } else {
                devices.forEach { println("${it.serial}\t${it.state}\t${it.description}") }
            }
        }

        "forward" -> {
            val fwd = adb.forwardTransportSocket(serial, port, useTcpFallback = useTcpFallback)
            fwd.fold(
                onSuccess = { msg -> println("Forwarded: $msg") },
                onFailure = { err ->
                    System.err.println("Forward failed: ${err.message}")
                    exitProcess(1)
                }
            )
            adb.readBridgeMetadata(serial).fold(
                onSuccess = { meta ->
                    println("Token: ${meta.token}")
                    println("PID: ${meta.pid}")
                    println("Abstract Socket: localabstract:${meta.abstractSocket}")
                    println("Loopback TCP Port: ${meta.tcpPort}")
                },
                onFailure = { err ->
                    System.err.println("Metadata warning: ${err.message}")
                }
            )
        }

        "hud" -> {
            val flag = parsed.positional.getOrNull(1)?.lowercase()
            val visible = flag != "off" && flag != "false" && flag != "0"
            val out = adb.toggleInAppHud(serial, visible)
            println(if (out.exitCode == 0) "HUD set visible=$visible" else "Error: ${out.stderr}")
            if (out.exitCode != 0) exitProcess(out.exitCode)
        }

        "push-wav" -> {
            val local = parsed.positional.getOrNull(1)
            if (local.isNullOrBlank()) {
                System.err.println("Usage: push-wav <local_wav_path>")
                exitProcess(1)
            }
            adb.pushWavToAppSandbox(serial, File(local)).fold(
                onSuccess = { path -> println("Staged WAV in app sandbox: $path") },
                onFailure = { err ->
                    System.err.println("Failed: ${err.message}")
                    exitProcess(1)
                }
            )
        }

        "rpc" -> {
            val method = parsed.positional.getOrNull(1)
            if (method.isNullOrBlank()) {
                System.err.println("Usage: rpc <method> ['{\"key\":\"val\"}'] [--ndjson]")
                exitProcess(1)
            }
            val rawParams = parsed.positional.getOrNull(2) ?: "{}"
            val paramsObj = Json.parseToJsonElement(rawParams).jsonObject
            autoConnectIfNeeded()
            client.call(method, paramsObj).fold(
                onSuccess = { res -> println(prettyJson.encodeToString(res)) },
                onFailure = { err ->
                    System.err.println("RPC failed: ${err.message}")
                    exitProcess(1)
                }
            )
        }

        "watch" -> {
            autoConnectIfNeeded()
            client.addEventListener { evt ->
                println(evt.toString())
            }
            val ok = client.startEventStream()
            if (!ok) {
                System.err.println("Failed to connect event stream at ${client.host}:${client.port} (mode=${client.mode})")
                exitProcess(1)
            }
            println("Streaming live events via ${client.mode} from ${client.host}:${client.port} (Ctrl+C to stop)...")
            CountDownLatch(1).await()
        }

        "test" -> {
            autoConnectIfNeeded()
            val suite = parsed.flags["suite"] ?: "all"
            val junitPath = parsed.flags["junit"]
            val runner = VerificationSuiteRunner(client)
            val report = runner.runSuite(suite)
            println("Suite '${report.suite}': ${report.passed}/${report.total} passed, ${report.failed} failed (${report.durationMs}ms)")
            report.results.forEach { r ->
                println("  [${r.status}] (${r.subsystem}) ${r.name} (${r.durationMs}ms) -> ${r.detail}")
            }
            if (!junitPath.isNullOrBlank()) {
                runner.writeJUnitXml(report, File(junitPath))
                println("JUnit XML written to $junitPath")
            }
            if (report.failed > 0) exitProcess(1)
        }

        "ui" -> {
            autoConnectIfNeeded()
            client.startEventStream()
            val web = DevToolsWebServer(uiPort = uiPort, adbBridge = adb, client = client)
            web.start()
            println("=========================================================")
            println("  Renai Companion DevTools UI: http://127.0.0.1:$uiPort")
            println("  ADB Transport Socket       : ${client.host}:${client.port} (${client.mode})")
            println("  Direct CLI control also available via 'rpc', 'watch', 'test'")
            println("=========================================================")
            Runtime.getRuntime().addShutdownHook(Thread {
                web.stop()
                client.stopEventStream()
            })
            CountDownLatch(1).await()
        }

        else -> {
            println(
                """
                Renai DevTools Companion CLI & Web Workbench
                Commands:
                  ui [--ui-port 19877] [--port 19876] [--ndjson]
                  devices
                  forward [--serial <id>] [--port 19876] [--tcp-fallback]
                  rpc <method> ['{"param":1}'] [--ndjson] [--token <tok>]
                  watch [--ndjson] [--token <tok>]
                  test [--suite all|system|sqlite|assistant|web|rag|workspace|voice|settings] [--junit report.xml]
                  hud <on|off>
                  push-wav <localPath>
                """.trimIndent()
            )
        }
    }
}

private data class ParsedCli(
    val positional: List<String>,
    val flags: Map<String, String>,
    val booleans: Set<String>
)

private fun parseCliArgs(args: Array<String>): ParsedCli {
    val positional = mutableListOf<String>()
    val flags = mutableMapOf<String, String>()
    val booleans = mutableSetOf<String>()
    var i = 0
    while (i < args.size) {
        val a = args[i]
        if (a.startsWith("--")) {
            val eqIdx = a.indexOf('=')
            if (eqIdx > 2) {
                flags[a.substring(2, eqIdx)] = a.substring(eqIdx + 1)
            } else {
                val key = a.substring(2)
                if (key in setOf("ndjson", "tcp-fallback", "no-forward")) {
                    booleans.add(key)
                } else if (i + 1 < args.size) {
                    flags[key] = args[++i]
                } else {
                    booleans.add(key)
                }
            }
        } else {
            positional.add(a)
        }
        i++
    }
    return ParsedCli(positional, flags, booleans)
}
