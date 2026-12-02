package com.birkneo.renai.devtools

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.concurrent.TimeUnit

@Serializable
data class AdbDeviceInfo(
    val serial: String,
    val state: String,
    val description: String = ""
)

@Serializable
data class BridgeMetaInfo(
    val packageName: String = "com.birkneo.Renai",
    val tcpPort: Int = 19876,
    val abstractSocket: String = "renai_debug_v1",
    val token: String = "",
    val pid: Int = 0
)

data class CommandOutput(
    val exitCode: Int,
    val stdout: String,
    val stderr: String
)

/**
 * Wraps the local `adb` binary for device discovery, ADB socket forwarding
 * (`localabstract:renai_debug_v1` and fallback `tcp:19876`), auth token retrieval,
 * broadcast triggers, and synthetic WAV sandbox staging.
 */
class AdbBridge(private val customAdbPath: String? = null) {

    private val json = Json { ignoreUnknownKeys = true }

    fun resolveAdbExecutable(): String {
        val candidates = buildList {
            if (!customAdbPath.isNullOrBlank()) add(customAdbPath)
            val isWindows = System.getProperty("os.name").orEmpty().lowercase().contains("win")
            val exe = if (isWindows) "adb.exe" else "adb"
            System.getenv("ANDROID_HOME")?.takeIf { it.isNotBlank() }?.let {
                add(File(it, "platform-tools/$exe").absolutePath)
            }
            System.getenv("ANDROID_SDK_ROOT")?.takeIf { it.isNotBlank() }?.let {
                add(File(it, "platform-tools/$exe").absolutePath)
            }
            if (isWindows) {
                System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let {
                    add(File(it, "Android/Sdk/platform-tools/adb.exe").absolutePath)
                }
                System.getProperty("user.home")?.let {
                    add(File(it, "AppData/Local/Android/Sdk/platform-tools/adb.exe").absolutePath)
                }
            } else {
                System.getProperty("user.home")?.let {
                    add(File(it, "Android/Sdk/platform-tools/adb").absolutePath)
                    add(File(it, "Library/Android/sdk/platform-tools/adb").absolutePath)
                }
            }
            add(exe)
        }
        return candidates.firstOrNull { path ->
            path == "adb" || path == "adb.exe" || File(path).exists()
        } ?: "adb"
    }

    fun runAdb(vararg args: String, serial: String? = null, timeoutSeconds: Long = 15): CommandOutput {
        val adb = resolveAdbExecutable()
        val cmd = mutableListOf(adb)
        if (!serial.isNullOrBlank()) {
            cmd.add("-s")
            cmd.add(serial)
        }
        cmd.addAll(args)
        val pb = ProcessBuilder(cmd)
        val proc = pb.start()
        val finished = proc.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        if (!finished) {
            proc.destroyForcibly()
            return CommandOutput(-1, "", "Command timed out: ${cmd.joinToString(" ")}")
        }
        val stdout = proc.inputStream.bufferedReader().readText()
        val stderr = proc.errorStream.bufferedReader().readText()
        return CommandOutput(proc.exitValue(), stdout.trim(), stderr.trim())
    }

    fun listDevices(): List<AdbDeviceInfo> {
        val res = runAdb("devices", "-l")
        if (res.exitCode != 0) return emptyList()
        return res.stdout.lineSequence()
            .drop(1)
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("*") }
            .mapNotNull { line ->
                val parts = line.split(Regex("\\s+"), limit = 3)
                if (parts.size < 2) null
                else AdbDeviceInfo(
                    serial = parts[0],
                    state = parts[1],
                    description = parts.getOrNull(2).orEmpty()
                )
            }
            .toList()
    }

    fun resolveTargetSerial(preferredSerial: String?): String? {
        if (!preferredSerial.isNullOrBlank()) return preferredSerial
        val online = listDevices().filter { it.state == "device" }
        return online.firstOrNull()?.serial
    }

    /**
     * Forwards host `tcp:<localPort>` to device `localabstract:renai_debug_v1` (default)
     * or `tcp:<remotePort>` via ADB transport socket.
     */
    fun forwardTransportSocket(
        serial: String? = null,
        localPort: Int = 19876,
        abstractSocket: String = "renai_debug_v1",
        useTcpFallback: Boolean = false
    ): Result<String> {
        val resolvedSerial = resolveTargetSerial(serial)
        val targetSpec = if (useTcpFallback) "tcp:19876" else "localabstract:$abstractSocket"
        val res = runAdb("forward", "tcp:$localPort", targetSpec, serial = resolvedSerial)
        return if (res.exitCode == 0) {
            Result.success("tcp:$localPort -> $targetSpec (device=${resolvedSerial ?: "default"})")
        } else if (!useTcpFallback) {
            // Try fallback to loopback tcp:19876 if abstract socket is unavailable
            val fallbackRes = runAdb("forward", "tcp:$localPort", "tcp:19876", serial = resolvedSerial)
            if (fallbackRes.exitCode == 0) {
                Result.success("tcp:$localPort -> tcp:19876 (fallback, device=${resolvedSerial ?: "default"})")
            } else {
                Result.failure(IllegalStateException(res.stderr.ifBlank { fallbackRes.stderr }.ifBlank { "adb forward failed" }))
            }
        } else {
            Result.failure(IllegalStateException(res.stderr.ifBlank { "adb forward failed" }))
        }
    }

    fun readBridgeMetadata(serial: String? = null): Result<BridgeMetaInfo> {
        val resolvedSerial = resolveTargetSerial(serial)
        val metaRes = runAdb(
            "shell", "run-as", "com.birkneo.Renai", "cat", "files/debug_bridge_meta.json",
            serial = resolvedSerial
        )
        if (metaRes.exitCode == 0 && metaRes.stdout.startsWith("{")) {
            return runCatching {
                val obj = json.parseToJsonElement(metaRes.stdout).jsonObject
                BridgeMetaInfo(
                    packageName = obj["package"]?.jsonPrimitive?.content ?: "com.birkneo.Renai",
                    tcpPort = obj["tcpPort"]?.jsonPrimitive?.content?.toIntOrNull() ?: 19876,
                    abstractSocket = obj["abstractSocket"]?.jsonPrimitive?.content ?: "renai_debug_v1",
                    token = obj["token"]?.jsonPrimitive?.content ?: "",
                    pid = obj["pid"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
                )
            }
        }
        val tokRes = runAdb(
            "shell", "run-as", "com.birkneo.Renai", "cat", "files/debug_bridge_token",
            serial = resolvedSerial
        )
        return if (tokRes.exitCode == 0 && tokRes.stdout.isNotBlank()) {
            Result.success(BridgeMetaInfo(token = tokRes.stdout.trim()))
        } else {
            Result.failure(
                IllegalStateException(
                    metaRes.stderr.ifBlank { tokRes.stderr }
                        .ifBlank { "Unable to read files/debug_bridge_meta.json (is Renai debug build installed and running?)" }
                )
            )
        }
    }

    fun toggleInAppHud(serial: String? = null, visible: Boolean): CommandOutput {
        val resolvedSerial = resolveTargetSerial(serial)
        return runAdb(
            "shell", "am", "broadcast",
            "-a", "com.birkneo.Renai.DEBUG_HUD",
            "-n", "com.birkneo.Renai/com.birkneo.Renai.debug.DebugCommandReceiver",
            "--ez", "visible", visible.toString(),
            serial = resolvedSerial
        )
    }

    fun pushWavToAppSandbox(serial: String? = null, localWav: File): Result<String> {
        require(localWav.exists() && localWav.isFile) { "WAV file not found: ${localWav.absolutePath}" }
        val resolvedSerial = resolveTargetSerial(serial)
        val tmpRemote = "/data/local/tmp/renai_dbg_${localWav.name}"
        val pushRes = runAdb("push", localWav.absolutePath, tmpRemote, serial = resolvedSerial, timeoutSeconds = 30)
        if (pushRes.exitCode != 0) {
            return Result.failure(IllegalStateException("adb push failed: ${pushRes.stderr}"))
        }
        val appRelPath = "files/debug_wav/${localWav.name}"
        val copyCmd = "run-as com.birkneo.Renai mkdir -p files/debug_wav && run-as com.birkneo.Renai cp '$tmpRemote' '$appRelPath' && rm -f '$tmpRemote'"
        val cpRes = runAdb("shell", copyCmd, serial = resolvedSerial)
        if (cpRes.exitCode != 0) {
            return Result.failure(IllegalStateException("run-as copy failed: ${cpRes.stderr}"))
        }
        val pwdRes = runAdb("shell", "run-as com.birkneo.Renai pwd", serial = resolvedSerial)
        val baseDir = pwdRes.stdout.trim().ifBlank { "/data/data/com.birkneo.Renai" }
        return Result.success("$baseDir/$appRelPath")
    }
}
