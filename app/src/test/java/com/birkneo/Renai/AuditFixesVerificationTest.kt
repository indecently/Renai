package com.birkneo.Renai

import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQuery
import androidx.sqlite.db.SupportSQLiteStatement
import com.birkneo.Renai.ai.GemmaTokenizer
import com.birkneo.Renai.ai.ModelStatus
import com.birkneo.Renai.ai.agent.AgentAction
import com.birkneo.Renai.ai.agent.WorkspaceToolExecutor
import com.birkneo.Renai.data.database.ChatDatabase
import com.birkneo.Renai.data.workspace.WorkspaceRagPipeline
import com.birkneo.Renai.data.workspace.WorkspaceStorageManager
import com.birkneo.Renai.settings.SettingsManager
import com.birkneo.Renai.ui.workspace.models.ProjectTemplate
import com.birkneo.Renai.ui.workspace.models.WorkspaceFile
import com.birkneo.Renai.ui.workspace.models.WorkspaceProject
import com.birkneo.Renai.util.DeviceCompatibilityChecker
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Locale

class AuditFixesVerificationTest {

    // =========================================================================
    // Priority 1: Database upgrades preserve user data across all prior schemas
    // =========================================================================
    @Test
    fun testDatabaseMigrationsFromPriorSchemasPreserveTablesAndNeverDropData() {
        val fakeDb = FakeMigrationSQLiteDatabase(
            initialColumns = mutableMapOf(
                // Simulate an early v1 schema with only id and title in chat_sessions
                "chat_sessions" to mutableSetOf("id", "title"),
                // Simulate an early v1 schema without imageUri/audioUri in chat_messages
                "chat_messages" to mutableSetOf("id", "sessionId", "role", "text")
            )
        )

        // Run every migration step from v1 -> current schema sequentially
        for (migration in ChatDatabase.ALL_MIGRATIONS) {
            migration.migrate(fakeDb)
        }

        // Verify no destructive DROP TABLE on user tables occurred
        assertTrue(
            "Migrations must never drop chat_sessions or chat_messages",
            fakeDb.executedSql.none {
                it.uppercase(Locale.US).contains("DROP TABLE") &&
                    (it.contains("chat_sessions") || it.contains("chat_messages"))
            }
        )

        // Verify current chat_sessions columns exist
        val sessionCols = fakeDb.tableColumns["chat_sessions"].orEmpty()
        assertTrue(sessionCols.containsAll(listOf(
            "id", "title", "longTermMemory", "timestamp", "isIncognito",
            "persona", "imageUri", "backgroundUri", "isFavorite", "isReasoningMode",
            "conversationDigest", "conversationDigestThroughTimestamp", "conversationDigestThroughMessageId"
        )))

        // Verify persisted chat message columns exist
        val messageCols = fakeDb.tableColumns["chat_messages"].orEmpty()
        assertTrue(messageCols.containsAll(listOf(
            "id", "sessionId", "role", "text", "imageUri", "audioUri", "documentName", "documentText", "timestamp"
        )))

        // Verify v8 RAG tables and indices match ChatDatabase_Impl exactly
        assertTrue(fakeDb.executedSql.any {
            it == "CREATE TABLE IF NOT EXISTS `workspace_chunks` (`rowid` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `chunkKey` TEXT NOT NULL, `projectId` TEXT NOT NULL, `filePath` TEXT NOT NULL, `startLine` INTEGER NOT NULL, `endLine` INTEGER NOT NULL, `headerHint` TEXT, `content` TEXT NOT NULL, `contentHash` TEXT NOT NULL, `embeddingBlob` BLOB NOT NULL, `updatedAt` INTEGER NOT NULL)"
        })
        assertTrue(fakeDb.executedSql.any {
            it == "CREATE INDEX IF NOT EXISTS `index_workspace_chunks_projectId_filePath` ON `workspace_chunks` (`projectId`, `filePath`)"
        })
        assertTrue(fakeDb.executedSql.any {
            it == "CREATE UNIQUE INDEX IF NOT EXISTS `index_workspace_chunks_chunkKey` ON `workspace_chunks` (`chunkKey`)"
        })
        assertTrue(fakeDb.executedSql.any {
            it == "CREATE VIRTUAL TABLE IF NOT EXISTS `workspace_chunks_fts` USING FTS4(`filePath` TEXT NOT NULL, `headerHint` TEXT, `content` TEXT NOT NULL, tokenize=unicode61, content=`workspace_chunks`)"
        })

        // Verify v9 discrete LtmFactEntity table (`session_ltm_facts`) and indices match ChatDatabase_Impl
        assertTrue(fakeDb.executedSql.any {
            it == "CREATE TABLE IF NOT EXISTS `session_ltm_facts` (`id` TEXT NOT NULL, `sessionId` TEXT NOT NULL, `tag` TEXT NOT NULL, `content` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `validAt` INTEGER NOT NULL, `invalidAt` INTEGER, `supersededById` TEXT, `accessCount` INTEGER NOT NULL, `lastAccessedAt` INTEGER NOT NULL, `embeddingBlob` BLOB NOT NULL, PRIMARY KEY(`id`))"
        })
        assertTrue(fakeDb.executedSql.any {
            it == "CREATE INDEX IF NOT EXISTS `index_session_ltm_facts_sessionId_invalidAt` ON `session_ltm_facts` (`sessionId`, `invalidAt`)"
        })
        assertTrue(fakeDb.executedSql.any {
            it == "CREATE INDEX IF NOT EXISTS `index_session_ltm_facts_sessionId_tag` ON `session_ltm_facts` (`sessionId`, `tag`)"
        })
    }

    // =========================================================================
    // Priority 2: App lock PBKDF2 password hashing & Android backup exclusion
    // =========================================================================
    @Test
    fun testAppLockUsesSaltedPbkdf2HashingAndConstantTimeVerification() {
        val rawPin = "482910"
        val hashed1 = SettingsManager.hashPassword(rawPin)
        val hashed2 = SettingsManager.hashPassword(rawPin)

        assertTrue(SettingsManager.isHashedPassword(hashed1))
        assertNotEquals("Salted hashes must be unique per invocation", hashed1, hashed2)
        assertFalse("Hash must never contain the raw PIN", hashed1.contains(rawPin))

        assertTrue(SettingsManager.verifyPasswordHash(rawPin, hashed1))
        assertTrue(SettingsManager.verifyPasswordHash(rawPin, hashed2))
        assertFalse(SettingsManager.verifyPasswordHash("000000", hashed1))
        assertFalse(SettingsManager.verifyPasswordHash("", hashed1))

        // Verify legacy plaintext passwords still verify once so they can be upgraded
        assertTrue(SettingsManager.verifyPasswordHash("legacy1234", "legacy1234"))
        assertFalse(SettingsManager.verifyPasswordHash("wrong", "legacy1234"))
    }

    @Test
    fun testManifestAndBackupRulesExplicitlyExcludePrivateData() {
        val projectRoot = findModuleRoot()
        val manifestFile = File(projectRoot, "src/main/AndroidManifest.xml")
        val extractionRulesFile = File(projectRoot, "src/main/res/xml/data_extraction_rules.xml")
        val backupRulesFile = File(projectRoot, "src/main/res/xml/backup_rules.xml")

        assertTrue("AndroidManifest.xml must exist", manifestFile.exists())
        val manifestText = manifestFile.readText()
        assertTrue(
            "AndroidManifest.xml must set android:allowBackup=\"false\"",
            manifestText.contains("android:allowBackup=\"false\"")
        )

        val extractionText = extractionRulesFile.readText()
        assertTrue(extractionText.contains("<exclude domain=\"database\" path=\".\" />"))
        assertTrue(extractionText.contains("<exclude domain=\"sharedpref\" path=\".\" />"))
        assertTrue(extractionText.contains("<exclude domain=\"file\" path=\".\" />"))

        val backupText = backupRulesFile.readText()
        assertTrue(backupText.contains("<exclude domain=\"database\" path=\".\" />"))
        assertTrue(backupText.contains("<exclude domain=\"sharedpref\" path=\".\" />"))
        assertTrue(backupText.contains("<exclude domain=\"file\" path=\".\" />"))
    }

    // =========================================================================
    // Priority 3: Tokenizer & Unverified Dense Retrieval Guard
    // =========================================================================
    @Test
    fun testGemmaTokenizerNeverFabricatesHashIdsAndMarksRetrievalUnverified() = runBlocking {
        val tokenizer = GemmaTokenizer()
        assertFalse(
            "Fallback tokenizer must explicitly report isVerifiedSentencePiece = false",
            tokenizer.isVerifiedSentencePiece
        )

        val encoded = tokenizer.encode("unseenIdentifierXyz987654321", maxLength = 512)
        assertTrue(encoded.isNotEmpty())
        assertEquals(GemmaTokenizer.BOS_ID, encoded[0])
        // All subsequent tokens for an unknown identifier must be UTF-8 byte tokens (237..492), never fake hash IDs >= 5000
        for (i in 1 until encoded.size) {
            val tokenId = encoded[i]
            assertTrue(
                "Token ID $tokenId must be within byte fallback range (237..492), not a hash-derived ID",
                tokenId in GemmaTokenizer.BYTE_OFFSET..(GemmaTokenizer.BYTE_OFFSET + 255)
            )
        }

        // Keep the unverified model available for opt-in builds while excluding it from default assets.
        val projectRoot = findModuleRoot()
        val tfliteFileName = "embeddinggemma-300M_seq512_mixed-precision.tflite"
        val tfliteAsset = File(projectRoot, "src/experimentalEmbedding/assets/$tfliteFileName")
        val defaultAsset = File(projectRoot, "src/main/assets/$tfliteFileName")
        assertTrue("Experimental embedding TFLite asset must remain available for opt-in builds", tfliteAsset.exists())
        assertFalse("Default builds must omit the unverified embedding asset", defaultAsset.exists())

        val pipeline = WorkspaceRagPipeline(embeddingInference = null, workspaceRagDao = null)
        assertFalse(
            "Dense retrieval must be reported as unverified when no verified SentencePiece embedder is active",
            pipeline.isDenseRetrievalVerified()
        )

        val files = listOf(
            WorkspaceFile(projectId = "p1", path = "src/Auth.kt", content = "fun verifyJwtSignature(token: String): Boolean = true", language = "kotlin"),
            WorkspaceFile(projectId = "p1", path = "src/Ui.kt", content = "fun renderButton() {}", language = "kotlin"),
            WorkspaceFile(projectId = "p1", path = "src/Db.kt", content = "class SqliteHelper {}", language = "kotlin"),
            WorkspaceFile(projectId = "p1", path = "src/Net.kt", content = "class HttpClient {}", language = "kotlin")
        )
        val retrieved = pipeline.retrieveExtendedContext("verifyJwtSignature", files, topK = 1)
        assertEquals(1, retrieved.size)
        assertEquals("src/Auth.kt", retrieved[0].filePath)
    }

    // =========================================================================
    // Priority 4: Consistent Review-First Agent Actions (Create, Edit, Delete)
    // =========================================================================
    @Test
    fun testAgentActionsStageCreateEditAndDeleteProposalsWithoutImmediateMutation() = runBlocking {
        val project = WorkspaceProject(
            id = "proj-1",
            name = "Test Project",
            description = "Review-first verification",
            template = ProjectTemplate.KOTLIN_ANDROID
        )
        val persistedDiskFiles = mutableListOf(
            WorkspaceFile(id = "f1", projectId = project.id, path = "Main.kt", content = "fun main() {}", language = "kotlin")
        )
        val stagedCreateProposals = mutableMapOf<String, String>()
        val stagedEditProposals = mutableMapOf<String, String>()
        val stagedDeleteProposals = mutableListOf<String>()

        val executor = WorkspaceToolExecutor(
            project = project,
            filesProvider = { persistedDiskFiles },
            onStageDiff = { path, content -> stagedEditProposals[path] = content },
            onCreateFile = { path, content -> stagedCreateProposals[path] = content },
            onDeleteFile = { path -> stagedDeleteProposals.add(path) }
        )

        // 1. Propose creating a new file -> must stage proposal and NOT mutate persistedDiskFiles
        val createObs = executor.execute(AgentAction.CreateFile("src/NewHelper.kt", "class NewHelper"))
        assertTrue(createObs.contains("Staged new file creation"))
        assertEquals("class NewHelper", stagedCreateProposals["src/NewHelper.kt"])
        assertEquals("Persisted files must remain untouched until user accepts", 1, persistedDiskFiles.size)

        // 2. Propose editing an existing file -> must stage proposal
        val editObs = executor.execute(AgentAction.StageEdit("Main.kt", "fun main() { println(\"hi\") }"))
        assertTrue(editObs.contains("Staged proposed edit"))
        assertEquals("fun main() { println(\"hi\") }", stagedEditProposals["Main.kt"])
        assertEquals("fun main() {}", persistedDiskFiles[0].content)

        // 3. Propose deleting an existing file -> must stage deletion proposal and NOT delete immediately
        val deleteObs = executor.execute(AgentAction.DeleteFile("Main.kt"))
        assertTrue(deleteObs.contains("Staged deletion proposal"))
        assertEquals(listOf("Main.kt"), stagedDeleteProposals)
        assertEquals("File must not be deleted before user confirmation", 1, persistedDiskFiles.size)
    }

    @Test
    fun semanticSearchPacksMultipleMatchCenteredResultsWithinObservationLimit() = runBlocking {
        val project = WorkspaceProject(
            id = "rag-project",
            name = "RAG Project",
            description = "Observation packing",
            template = ProjectTemplate.KOTLIN_ANDROID
        )
        val files = listOf(
            WorkspaceFile(
                projectId = project.id,
                path = "src/LargeHit.kt",
                content = (1..25).joinToString("\n") { line ->
                    if (line == 13) "fun semanticNeedle() = \"${"x".repeat(180)}\""
                    else "val padding$line = \"${"x".repeat(180)}\""
                },
                language = "kotlin"
            ),
            WorkspaceFile(
                projectId = project.id,
                path = "src/SecondHit.kt",
                content = "fun semanticNeedleTwo() = semanticNeedle()",
                language = "kotlin"
            ),
            WorkspaceFile(
                projectId = project.id,
                path = "src/ThirdHit.kt",
                content = "fun semanticNeedleThree() = semanticNeedle()",
                language = "kotlin"
            )
        )
        val executor = WorkspaceToolExecutor(
            project = project,
            filesProvider = { files },
            onStageDiff = { _, _ -> },
            onCreateFile = { _, _ -> },
            onDeleteFile = {},
            workspaceRagPipeline = WorkspaceRagPipeline()
        )

        val observation = executor.execute(AgentAction.SemanticSearch("semanticNeedle"))

        assertTrue(observation.length <= 1_800)
        assertTrue(observation.contains("src/LargeHit.kt"))
        assertTrue(observation.contains("src/SecondHit.kt") || observation.contains("src/ThirdHit.kt"))
    }

    // =========================================================================
    // Priority 5: Atomic Workspace Persistence, Error Reporting & Concurrency
    // =========================================================================
    @Test
    fun testWorkspaceStorageAtomicWritesErrorReportingAndConcurrentSafety() = runBlocking {
        val tempRoot = Files.createTempDirectory("renai_workspace_test").toFile()
        try {
            val storage = WorkspaceStorageManager(context = null, customRootDir = tempRoot)

            val projectA = WorkspaceProject(id = "proj-a", name = "Alpha", description = "A", template = ProjectTemplate.KOTLIN_ANDROID)
            val projectB = WorkspaceProject(id = "proj-b", name = "Beta", description = "B", template = ProjectTemplate.PYTHON_SCRIPT)

            val saveProjResult = storage.saveProjects(listOf(projectA, projectB))
            assertTrue(saveProjResult.isSuccess)
            assertNull(storage.lastPersistenceError)

            // Concurrent file saves across projects must serialize cleanly without leaving .tmp files
            val jobs = (1..8).map { idx ->
                async {
                    val f = WorkspaceFile(
                        projectId = projectA.id,
                        path = "src/File$idx.kt",
                        content = "val v = $idx",
                        language = "kotlin"
                    )
                    storage.saveFilesForProject(projectA.id, listOf(f))
                }
            }
            val results = jobs.awaitAll()
            assertTrue(results.all { it.isSuccess })

            val loadedFiles = storage.loadFilesForProject(projectA)
            assertEquals(1, loadedFiles.size)

            // Ensure no leftover .tmp files exist in project directory
            val projDir = File(tempRoot, projectA.id)
            val leftoverTmp = projDir.listFiles()?.filter { it.name.contains(".tmp.") }.orEmpty()
            assertTrue("Atomic write must clean up all temporary files", leftoverTmp.isEmpty())

            // Corrupt files.json and verify error is reported instead of silently ignored
            File(projDir, "files.json").writeText("{corrupted_json")
            val corruptedLoad = storage.loadFilesForProject(projectA)
            assertTrue(corruptedLoad.isEmpty())
            assertNotNull("Corrupted JSON load must populate lastPersistenceError", storage.lastPersistenceError)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    // =========================================================================
    // Priority 6: Compatibility, Hardware, Storage & Onboarding Flow
    // =========================================================================
    @Test
    fun testOnboardingCompatibilityStorageAndModelAcquisitionFlow() {
        // 1. Supported flagship Android 15 arm64-v8a device prior to model selection
        val preModelReport = DeviceCompatibilityChecker.evaluate(
            sdkInt = 35,
            supportedAbis = listOf("arm64-v8a"),
            freeStorageBytes = 8L * 1024 * 1024 * 1024, // 8 GB free
            totalRamBytes = 8L * 1024 * 1024 * 1024,    // 8 GB RAM
            modelStatus = ModelStatus.NotLoaded,
            hasPersistedModelFile = false
        )
        assertTrue(preModelReport.isHardwareCompatible)
        assertTrue(preModelReport.isSdkSupported)
        assertTrue(preModelReport.isAbiSupported)
        assertTrue(preModelReport.hasRecommendedStorage)
        assertTrue(preModelReport.hasSufficientStorageForModel(1_600_000_000L)) // 1.6 GB .litertlm model
        assertFalse(preModelReport.isModelReady)
        assertTrue(preModelReport.warnings.isEmpty())

        // 2. Model acquired and loaded during onboarding -> Ready
        val readyReport = preModelReport.copy(modelStatus = ModelStatus.Ready, hasPersistedModelFile = true)
        assertTrue(readyReport.isModelReady)

        // 3. Low-storage / unsupported ABI device produces explicit pre-flight warnings
        val constrainedReport = DeviceCompatibilityChecker.evaluate(
            sdkInt = 34,
            supportedAbis = listOf("x86_64"),
            freeStorageBytes = 200L * 1024 * 1024, // 200 MB free
            totalRamBytes = 4L * 1024 * 1024 * 1024, // 4 GB RAM
            modelStatus = ModelStatus.NotLoaded,
            hasPersistedModelFile = false
        )
        assertFalse(constrainedReport.isHardwareCompatible)
        assertFalse(constrainedReport.hasSufficientStorageForModel(1_500_000_000L))
        assertEquals(4, constrainedReport.warnings.size)
    }

    private fun findModuleRoot(): File {
        val candidates = listOf(File("."), File("app"))
        return candidates.firstOrNull { File(it, "src/main/AndroidManifest.xml").exists() }
            ?: File(".")
    }
}

private class FakeMigrationSQLiteDatabase(
    initialColumns: Map<String, MutableSet<String>>
) : SupportSQLiteDatabase {
    val tableColumns: MutableMap<String, MutableSet<String>> = initialColumns.toMutableMap()
    val executedSql = mutableListOf<String>()

    override fun execSQL(sql: String) {
        executedSql.add(sql)
        val alterRegex = Regex(
            "ALTER\\s+TABLE\\s+`?([a-zA-Z0-9_]+)`?\\s+ADD\\s+COLUMN\\s+`?([a-zA-Z0-9_]+)`?",
            RegexOption.IGNORE_CASE
        )
        alterRegex.find(sql)?.let { match ->
            val table = match.groupValues[1]
            val col = match.groupValues[2]
            tableColumns.getOrPut(table) { mutableSetOf() }.add(col)
        }
    }

    override fun execSQL(sql: String, bindArgs: Array<out Any?>) {
        execSQL(sql)
    }

    override fun query(query: String): Cursor {
        val pragmaRegex = Regex("PRAGMA\\s+table_info\\(`?([a-zA-Z0-9_]+)`?\\)", RegexOption.IGNORE_CASE)
        val match = pragmaRegex.find(query)
        val cols = if (match != null) {
            tableColumns[match.groupValues[1]].orEmpty().toList()
        } else {
            emptyList()
        }
        return PureKotlinColumnCursor(cols)
    }

    override fun compileStatement(sql: String): SupportSQLiteStatement = throw UnsupportedOperationException()
    override fun beginTransaction() {}
    override fun beginTransactionNonExclusive() {}
    override fun beginTransactionWithListener(transactionListener: android.database.sqlite.SQLiteTransactionListener) {}
    override fun beginTransactionWithListenerNonExclusive(transactionListener: android.database.sqlite.SQLiteTransactionListener) {}
    override fun endTransaction() {}
    override fun setTransactionSuccessful() {}
    override fun inTransaction(): Boolean = false
    override val isDbLockedByCurrentThread: Boolean = false
    override fun yieldIfContendedSafely(): Boolean = false
    override fun yieldIfContendedSafely(sleepAfterYieldDelayMillis: Long): Boolean = false
    override var version: Int = 1
    override val maximumSize: Long = Long.MAX_VALUE
    override fun setMaximumSize(numBytes: Long): Long = numBytes
    override var pageSize: Long = 4096L
    override fun query(query: String, bindArgs: Array<out Any?>): Cursor = query(query)
    override fun query(query: SupportSQLiteQuery): Cursor = query(query.sql)
    override fun query(query: SupportSQLiteQuery, cancellationSignal: CancellationSignal?): Cursor = query(query.sql)
    override fun insert(table: String, conflictAlgorithm: Int, values: ContentValues): Long = 0L
    override fun delete(table: String, whereClause: String?, whereArgs: Array<out Any?>?): Int = 0
    override fun update(table: String, conflictAlgorithm: Int, values: ContentValues, whereClause: String?, whereArgs: Array<out Any?>?): Int = 0
    override fun needUpgrade(newVersion: Int): Boolean = newVersion > version
    override val path: String = ":memory:"
    override val isOpen: Boolean = true
    override val isReadOnly: Boolean = false
    override val isWriteAheadLoggingEnabled: Boolean = false
    override fun setForeignKeyConstraintsEnabled(enabled: Boolean) {}
    override fun enableWriteAheadLogging(): Boolean = false
    override fun disableWriteAheadLogging() {}
    override val attachedDbs: List<android.util.Pair<String, String>>? = emptyList()
    override val isDatabaseIntegrityOk: Boolean = true
    override fun setLocale(locale: Locale) {}
    override fun setMaxSqlCacheSize(cacheSize: Int) {}
    override fun close() {}
}

private class PureKotlinColumnCursor(private val columnNames: List<String>) : Cursor {
    private var pos = -1
    private var closed = false

    override fun getCount(): Int = columnNames.size
    override fun getPosition(): Int = pos
    override fun move(offset: Int): Boolean = moveToPosition(pos + offset)
    override fun moveToPosition(position: Int): Boolean {
        if (position < -1 || position >= columnNames.size) {
            pos = if (position < -1) -1 else columnNames.size
            return false
        }
        pos = position
        return pos in columnNames.indices
    }
    override fun moveToFirst(): Boolean = moveToPosition(0)
    override fun moveToLast(): Boolean = moveToPosition(columnNames.size - 1)
    override fun moveToNext(): Boolean = moveToPosition(pos + 1)
    override fun moveToPrevious(): Boolean = moveToPosition(pos - 1)
    override fun isFirst(): Boolean = pos == 0 && columnNames.isNotEmpty()
    override fun isLast(): Boolean = pos == columnNames.size - 1 && columnNames.isNotEmpty()
    override fun isBeforeFirst(): Boolean = pos < 0 || columnNames.isEmpty()
    override fun isAfterLast(): Boolean = pos >= columnNames.size || columnNames.isEmpty()
    override fun getColumnIndex(columnName: String): Int = if (columnName == "name") 0 else -1
    override fun getColumnIndexOrThrow(columnName: String): Int =
        if (columnName == "name") 0 else throw IllegalArgumentException("Unknown column $columnName")
    override fun getColumnName(columnIndex: Int): String = "name"
    override fun getColumnNames(): Array<String> = arrayOf("name")
    override fun getColumnCount(): Int = 1
    override fun getBlob(columnIndex: Int): ByteArray = ByteArray(0)
    override fun getString(columnIndex: Int): String = columnNames[pos]
    override fun copyStringToBuffer(columnIndex: Int, buffer: android.database.CharArrayBuffer?) {}
    override fun getShort(columnIndex: Int): Short = 0
    override fun getInt(columnIndex: Int): Int = 0
    override fun getLong(columnIndex: Int): Long = 0L
    override fun getFloat(columnIndex: Int): Float = 0f
    override fun getDouble(columnIndex: Int): Double = 0.0
    override fun getType(columnIndex: Int): Int = Cursor.FIELD_TYPE_STRING
    override fun isNull(columnIndex: Int): Boolean = false
    @Deprecated("Deprecated in Java")
    override fun deactivate() {}
    @Deprecated("Deprecated in Java")
    override fun requery(): Boolean = false
    override fun close() { closed = true }
    override fun isClosed(): Boolean = closed
    override fun registerContentObserver(observer: android.database.ContentObserver?) {}
    override fun unregisterContentObserver(observer: android.database.ContentObserver?) {}
    override fun registerDataSetObserver(observer: android.database.DataSetObserver?) {}
    override fun unregisterDataSetObserver(observer: android.database.DataSetObserver?) {}
    override fun setNotificationUri(cr: android.content.ContentResolver?, uri: android.net.Uri?) {}
    override fun getNotificationUri(): android.net.Uri? = null
    override fun getWantsAllOnMoveCalls(): Boolean = false
    override fun setExtras(extras: android.os.Bundle?) {}
    override fun getExtras(): android.os.Bundle = android.os.Bundle.EMPTY
    override fun respond(extras: android.os.Bundle?): android.os.Bundle = android.os.Bundle.EMPTY
}
