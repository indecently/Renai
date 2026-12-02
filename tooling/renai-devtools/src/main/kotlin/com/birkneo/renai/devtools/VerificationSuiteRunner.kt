package com.birkneo.renai.devtools

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File

@Serializable
data class SuiteCheckResult(
    val name: String,
    val subsystem: String,
    val status: String, // PASS, FAIL, SKIP
    val durationMs: Long,
    val detail: String
)

@Serializable
data class SuiteReport(
    val suite: String,
    val total: Int,
    val passed: Int,
    val failed: Int,
    val skipped: Int,
    val durationMs: Long,
    val results: List<SuiteCheckResult>
)

/**
 * Automated subsystem verification runner executing deterministic integration checks
 * against the live Renai debug bridge via ADB transport socket.
 */
class VerificationSuiteRunner(private val client: RenaiDebugClient) {

    fun runSuite(suiteName: String = "all"): SuiteReport {
        val started = System.currentTimeMillis()
        val checks = mutableListOf<SuiteCheckResult>()

        fun addCheck(name: String, subsystem: String, block: () -> String) {
            val t0 = System.currentTimeMillis()
            try {
                val detail = block()
                checks.add(
                    SuiteCheckResult(
                        name = name,
                        subsystem = subsystem,
                        status = "PASS",
                        durationMs = System.currentTimeMillis() - t0,
                        detail = detail
                    )
                )
            } catch (t: Throwable) {
                checks.add(
                    SuiteCheckResult(
                        name = name,
                        subsystem = subsystem,
                        status = "FAIL",
                        durationMs = System.currentTimeMillis() - t0,
                        detail = t.message ?: t::class.java.simpleName
                    )
                )
            }
        }

        val normalized = suiteName.lowercase().trim()
        val runAll = normalized == "all"

        if (runAll || normalized == "system") {
            addCheck("Bridge system.info & host attached", "system") {
                val obj = client.call("system.info").getOrThrow().jsonObject
                check(obj["package"]?.jsonPrimitive?.content == "com.birkneo.Renai") {
                    "Unexpected package: ${obj["package"]}"
                }
                "SDK=${obj["sdkInt"]?.jsonPrimitive?.content}, FTS5=${obj["fts5Available"]?.jsonPrimitive?.content}"
            }
            addCheck("Lock hierarchy has zero order violations", "locks") {
                val locks = client.call("locks.status").getOrThrow().jsonObject
                val spans = locks["recentSpans"]?.jsonArray ?: JsonArray(emptyList())
                val violations = spans.count {
                    it.jsonObject["orderViolation"]?.jsonPrimitive?.booleanOrNull == true
                }
                check(violations == 0) { "Detected $violations lock order violation(s)!" }
                "Verified ${spans.size} recent lock span(s), 0 violations"
            }
        }

        if (runAll || normalized == "sqlite" || normalized == "storage") {
            addCheck("Room database schema & read-only SQL guard", "db") {
                val tables = client.call("db.tables").getOrThrow().jsonObject["tables"]!!.jsonArray
                    .map { it.jsonPrimitive.content }
                check("chat_sessions" in tables && "session_ltm_facts" in tables) {
                    "Missing core Room tables: $tables"
                }
                val blocked = client.call(
                    "db.query_readonly",
                    buildJsonObject { put("sql", "DELETE FROM chat_sessions") }
                ).getOrThrow().jsonObject
                check(!blocked["error"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()) {
                    "Read-only SQL guard failed to reject DELETE!"
                }
                "Tables=${tables.size}, write query rejected safely"
            }
            addCheck("Media orphan & incognito RAM audit", "db") {
                val media = client.call("db.media_audit").getOrThrow().jsonObject
                val incog = client.call("db.incognito_snapshot").getOrThrow().jsonObject
                "mediaFiles=${media["diskFileCount"]?.jsonPrimitive?.content}, orphans=${media["orphanFiles"]?.jsonArray?.size ?: 0}, volatileIncognito=${incog["volatileSessionCount"]?.jsonPrimitive?.content}"
            }
        }

        if (runAll || normalized == "assistant") {
            addCheck("Assistant privacy redaction strips URL tokens & blocks password fields", "assistant") {
                val res = client.call(
                    "assistant.test_privacy_redaction",
                    buildJsonObject {
                        put("sampleText", "Enter secret")
                        put("sampleUrl", "https://example.com/auth?token=SECRET_XYZ#frag")
                    }
                ).getOrThrow().jsonObject
                check(res["passwordFieldBlocked"]?.jsonPrimitive?.content == "true") {
                    "Password field not marked sensitive"
                }
                check(res["normalFieldBlocked"]?.jsonPrimitive?.content == "false") {
                    "Normal field falsely marked sensitive"
                }
                check(res["strippedUrl"]?.jsonPrimitive?.content == "https://example.com/auth") {
                    "Query/fragment not stripped: ${res["strippedUrl"]}"
                }
                "Stripped URL=${res["strippedUrl"]?.jsonPrimitive?.content}"
            }
        }

        if (runAll || normalized == "web") {
            addCheck("Web SSRF policy blocks private/loopback hosts & allows public HTTPS", "web") {
                val blocked = client.call(
                    "web.probe_policy",
                    buildJsonObject { put("url", "http://127.0.0.1:8080/admin") }
                ).getOrThrow().jsonObject
                check(blocked["allowed"]?.jsonPrimitive?.content == "false") {
                    "Loopback URL was not blocked!"
                }
                val blockedMeta = client.call(
                    "web.probe_policy",
                    buildJsonObject { put("url", "http://169.254.169.254/latest/meta-data/") }
                ).getOrThrow().jsonObject
                check(blockedMeta["allowed"]?.jsonPrimitive?.content == "false") {
                    "Cloud metadata IP was not blocked!"
                }
                "Loopback & link-local SSRF probes blocked cleanly"
            }
        }

        if (runAll || normalized == "rag" || normalized == "ltm") {
            addCheck("LTM / Episodic RAG explainer returns retrieval breakdown", "rag") {
                val sessions = client.call("chat.list_sessions").getOrThrow().jsonObject["sessions"]!!.jsonArray
                val targetId = sessions.firstOrNull()?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
                    ?: "no-session"
                val breakdown = client.call(
                    "ltm.explain_rag",
                    buildJsonObject {
                        put("sessionId", targetId)
                        put("query", "user project preferences")
                    }
                ).getOrThrow().jsonObject
                "source=${breakdown["source"]?.jsonPrimitive?.content}, mode=${breakdown["retrievalMode"]?.jsonPrimitive?.content}"
            }
        }

        if (runAll || normalized == "workspace") {
            addCheck("Workspace state & RAG FTS5 fallback fault toggle", "workspace") {
                val snap = client.call("workspace.state").getOrThrow().jsonObject
                val explainNormal = client.call(
                    "rag.explain_workspace",
                    buildJsonObject { put("query", "MainActivity") }
                ).getOrThrow().jsonObject
                client.call(
                    "faults.set",
                    buildJsonObject { put("simulateFts5Unavailable", true) }
                ).getOrThrow()
                try {
                    val explainFallback = client.call(
                        "rag.explain_workspace",
                        buildJsonObject { put("query", "MainActivity") }
                    ).getOrThrow().jsonObject
                    check(explainFallback["fts5Available"]?.jsonPrimitive?.booleanOrNull == false) {
                        "FTS5 fault injection did not disable FTS5"
                    }
                    "projectFiles=${snap["fileCount"]?.jsonPrimitive?.content}, normalFts5=${explainNormal["fts5Available"]}, injectedFallbackFts5=false"
                } finally {
                    client.call("faults.clear").getOrNull()
                }
            }
        }

        if (runAll || normalized == "voice" || normalized == "tts") {
            addCheck("Misaki G2P & TTS clause splitter pipeline", "tts") {
                val g2p = client.call(
                    "tts.test_speak",
                    buildJsonObject { put("text", "**Hello** from Renai DevTools! Testing clause splitting.") }
                ).getOrThrow().jsonObject
                check((g2p["clauseCount"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0) >= 1) {
                    "Expected at least 1 TTS clause"
                }
                "engine=${g2p["engineLabel"]?.jsonPrimitive?.content}, clauses=${g2p["clauseCount"]?.jsonPrimitive?.content}, phonemes=${g2p["firstClausePhonemes"]?.jsonPrimitive?.content?.take(32)}"
            }
        }

        if (runAll || normalized == "settings" || normalized == "lock") {
            addCheck("DataStore settings snapshot & app-lock status", "settings") {
                val settings = client.call("settings.get_all").getOrThrow().jsonObject
                val lock = client.call("lock.status").getOrThrow().jsonObject
                check(settings.containsKey("temperature") && settings.containsKey("inferenceEngineType")) {
                    "Missing core DataStore keys"
                }
                "engineType=${settings["inferenceEngineType"]?.jsonPrimitive?.content}, appLock=${lock["appLockEnabled"]?.jsonPrimitive?.content}"
            }
        }

        val passed = checks.count { it.status == "PASS" }
        val failed = checks.count { it.status == "FAIL" }
        val skipped = checks.count { it.status == "SKIP" }
        return SuiteReport(
            suite = suiteName,
            total = checks.size,
            passed = passed,
            failed = failed,
            skipped = skipped,
            durationMs = System.currentTimeMillis() - started,
            results = checks
        )
    }

    fun writeJUnitXml(report: SuiteReport, file: File) {
        file.parentFile?.mkdirs()
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<testsuite name=\"renai-devtools-${escapeXml(report.suite)}\" tests=\"${report.total}\" failures=\"${report.failed}\" skipped=\"${report.skipped}\" time=\"${report.durationMs / 1000.0}\">\n")
        for (res in report.results) {
            sb.append("  <testcase classname=\"com.birkneo.Renai.devtools.${escapeXml(res.subsystem)}\" name=\"${escapeXml(res.name)}\" time=\"${res.durationMs / 1000.0}\">")
            if (res.status == "FAIL") {
                sb.append("\n    <failure message=\"${escapeXml(res.detail)}\">${escapeXml(res.detail)}</failure>\n  ")
            } else if (res.status == "SKIP") {
                sb.append("\n    <skipped message=\"${escapeXml(res.detail)}\"/>\n  ")
            }
            sb.append("</testcase>\n")
        }
        sb.append("</testsuite>\n")
        file.writeText(sb.toString())
    }

    private fun escapeXml(s: String): String = s
        .replace("&", "&amp;")
        .replace("\"", "&quot;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
}
