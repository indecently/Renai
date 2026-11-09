package com.birkneo.Renai

import com.birkneo.Renai.data.workspace.CodeChunk
import com.birkneo.Renai.data.workspace.WorkspaceRagPipeline
import com.birkneo.Renai.ui.workspace.models.WorkspaceFile
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking

class WorkspaceRagPipelineTest {

    @Test
    fun testChunkFileShortFile() {
        val file = WorkspaceFile(
            projectId = "test-proj",
            path = "src/Model.kt",
            content = """
                package com.example
                
                data class User(val id: String, val name: String)
            """.trimIndent(),
            language = "kotlin"
        )

        val pipeline = WorkspaceRagPipeline()

        val chunks = pipeline.chunkFile(file, windowSize = 25, overlap = 5)
        assertEquals(1, chunks.size)
        assertEquals("src/Model.kt", chunks[0].filePath)
        assertEquals(1, chunks[0].startLine)
        assertTrue(chunks[0].content.contains("data class User"))
        assertEquals("data class User", chunks[0].headerHint)
    }

    @Test
    fun testChunkFileLongFile() {
        val lines = (1..60).map { "val line$it = $it" }
        val file = WorkspaceFile(
            projectId = "test-proj",
            path = "src/BigFile.kt",
            content = lines.joinToString("\n"),
            language = "kotlin"
        )

        val pipeline = WorkspaceRagPipeline()

        // Window 25, overlap 5 -> step 20 -> chunks: 1-25, 21-45, 41-60
        val chunks = pipeline.chunkFile(file, windowSize = 25, overlap = 5)
        assertEquals(3, chunks.size)
        assertEquals(1, chunks[0].startLine)
        assertEquals(25, chunks[0].endLine)
        assertEquals(21, chunks[1].startLine)
        assertEquals(45, chunks[1].endLine)
        assertEquals(41, chunks[2].startLine)
        assertEquals(60, chunks[2].endLine)
    }

    @Test
    fun testFormatExtendedContext() {
        val chunk1 = CodeChunk(
            filePath = "src/A.kt",
            startLine = 1,
            endLine = 15,
            content = "fun a() = 1",
            headerHint = "fun a"
        )
        val chunk2 = CodeChunk(
            filePath = "src/B.kt",
            startLine = 10,
            endLine = 30,
            content = "fun b() = 2",
            headerHint = "fun b"
        )

        val pipeline = WorkspaceRagPipeline()

        val formatted = pipeline.formatExtendedContext(listOf(chunk1, chunk2))
        assertTrue(formatted.contains("EXTENDED WORKSPACE CONTEXT"))
        assertTrue(formatted.contains("--- [File: src/A.kt | Lines: 1-15 | fun a] ---"))
        assertTrue(formatted.contains("fun a() = 1"))
        assertTrue(formatted.contains("--- [File: src/B.kt | Lines: 10-30 | fun b] ---"))
    }

    @Test
    fun truncatingFormattedContextKeepsWholeLinesAndAccurateLineRange() {
        val chunk = CodeChunk(
            filePath = "src/Large.kt",
            startLine = 10,
            endLine = 29,
            content = (10..29).joinToString("\n") { line -> "val item$line = \"value $line\"" },
            headerHint = "class Large"
        )
        val maxChars = 260

        val formatted = WorkspaceRagPipeline().formatExtendedContext(listOf(chunk), maxChars)
        val includedCodeLines = formatted.lines().filter { it.startsWith("val item") }
        val displayedRange = Regex("Lines: 10-(\\d+)").find(formatted)?.groupValues?.get(1)?.toInt()

        assertTrue(formatted.length <= maxChars)
        assertTrue(includedCodeLines.isNotEmpty())
        assertEquals(9 + includedCodeLines.size, displayedRange)
        assertTrue(includedCodeLines.all { Regex("val item\\d+ = \\\"value \\d+\\\"").matches(it) })
        assertTrue(formatted.contains("more source lines omitted"))
    }

    @Test
    fun truncatingExpandedChunkKeepsTheMatchedLinesAndReportsTheExcerptRange() {
        val chunk = CodeChunk(
            filePath = "src/Large.kt",
            startLine = 1,
            endLine = 100,
            content = (1..100).joinToString("\n") { line -> "val line$line = \"value $line\"" },
            headerHint = "class Large",
            matchStartLine = 84,
            matchEndLine = 90
        )

        val section = chunk.toPromptSection(maxChars = 330)
        val includedSourceLines = Regex("val line(\\d+) = \\\"value \\d+\\\"")
            .findAll(section)
            .map { it.groupValues[1].toInt() }
            .toList()
        val displayedRange = Regex("Lines: (\\d+)-(\\d+)").find(section)

        assertTrue(section.length <= 330)
        assertTrue(includedSourceLines.isNotEmpty())
        assertTrue(includedSourceLines.contains(84))
        assertTrue(includedSourceLines.contains(90))
        assertFalse(includedSourceLines.contains(1))
        assertEquals(includedSourceLines.first(), displayedRange?.groupValues?.get(1)?.toInt())
        assertEquals(includedSourceLines.last(), displayedRange?.groupValues?.get(2)?.toInt())
        assertTrue(section.contains("earlier source lines omitted"))
        assertTrue(section.contains("more source lines omitted"))
    }

    @Test
    fun testReciprocalRankFusionPrioritizesConsensusMatches() {
        val c1 = CodeChunk("src/Auth.kt", 1, 20, "fun validateJwtToken() {}", "fun validateJwtToken")
        val c2 = CodeChunk("src/Db.kt", 1, 20, "class UserDatabase {}", "class UserDatabase")
        val c3 = CodeChunk("src/Net.kt", 1, 20, "fun refreshSessionToken() {}", "fun refreshSessionToken")

        val map = mapOf("k1" to c1, "k2" to c2, "k3" to c3)
        val pipeline = WorkspaceRagPipeline()

        // k3 appears in both sparse (#2) and dense (#1); k1 only in sparse (#1); k2 only in dense (#2)
        val fused = pipeline.fuseRankingsRrf(
            sparseKeys = listOf("k1", "k3"),
            denseKeys = listOf("k3", "k2"),
            chunkByKey = map,
            topK = 2
        )

        assertEquals(2, fused.size)
        assertEquals("src/Net.kt", fused[0].filePath)
    }

    @Test
    fun testInMemoryBm25AndFtsQueryGeneration() {
        val c1 = CodeChunk("src/AuthManager.kt", 1, 15, "suspend fun authenticateUserToken(token: String) = true", "fun authenticateUserToken")
        val c2 = CodeChunk("src/Theme.kt", 1, 15, "val PrimaryColor = 0xFF0000", null)
        val map = mapOf("auth" to c1, "theme" to c2)

        val pipeline = WorkspaceRagPipeline()
        val ftsQuery = pipeline.buildFtsMatchQuery("authenticateUserToken in AuthManager")
        assertTrue(ftsQuery.contains("\"authenticateusertoken\"*"))
        assertTrue(ftsQuery.contains("\"authenticate\"*"))

        val ranked = pipeline.computeInMemoryBm25Ranking("authenticateUserToken", map, limit = 2)
        assertEquals(listOf("auth"), ranked)
    }

    @Test
    fun inMemoryBm25FindsCodeIdentifiersWithSmallTypos() {
        val typoCandidate = CodeChunk(
            "src/Auth.kt",
            1,
            10,
            "fun authenticateRequest(token: String) = verify(token)",
            "fun authenticateRequest"
        )
        val unrelated = CodeChunk(
            "src/Theme.kt",
            1,
            10,
            "fun renderTheme(colors: ColorScheme) = colors.primary",
            "fun renderTheme"
        )
        val pipeline = WorkspaceRagPipeline()

        val ranked = pipeline.computeInMemoryBm25Ranking(
            query = "authentcate",
            chunkByKey = mapOf("auth" to typoCandidate, "theme" to unrelated),
            limit = 2
        )

        assertEquals("auth", ranked.first())
    }

    @Test
    fun retrievedChunkRetainsItsStrongestMatchingSourceLineForExcerpting() = runBlocking {
        val file = WorkspaceFile(
            projectId = "proj",
            path = "src/RequestValidator.kt",
            content = (1..100).joinToString("\n") { line ->
                if (line == 81) "fun validateRequestPayload(payload: Request) = validate(payload)"
                else "val unrelatedValue$line = $line"
            },
            language = "kotlin"
        )

        val match = WorkspaceRagPipeline().retrieveExtendedContext(
            query = "validateRequestPayload",
            files = listOf(file),
            topK = 1,
            enableParentExpansion = false
        ).single()
        val excerpt = match.toPromptSection(maxChars = 320)

        assertEquals(81, match.matchStartLine)
        assertEquals(81, match.matchEndLine)
        assertTrue(excerpt.length <= 320)
        assertTrue(excerpt.contains("validateRequestPayload"))
        assertTrue(excerpt.contains("Lines: "))
        assertFalse(excerpt.contains("unrelatedValue1 ="))
    }

    @Test
    fun smallWorkspaceDoesNotReturnChunksWithoutAQueryMatch() = runBlocking {
        val file = WorkspaceFile(
            projectId = "proj",
            path = "src/AuthManager.kt",
            content = "class AuthManager { fun authenticate(token: String) = token.isNotBlank() }",
            language = "kotlin"
        )

        val results = WorkspaceRagPipeline().retrieveExtendedContext(
            query = "quantum telescope orbit",
            files = listOf(file),
            topK = 3,
            enableParentExpansion = false
        )

        assertTrue(results.isEmpty())
    }

    @Test
    fun staleWorkspaceIndexKeysAreDeletedInSqliteSafeBatches() {
        val existingKeys = (1..1_500).map { "chunk-$it" }
        val activeKeys = (1..20).map { "chunk-$it" }.toSet()

        val batches = WorkspaceRagPipeline().staleChunkKeyBatches(
            existingChunkKeys = existingKeys,
            activeChunkKeys = activeKeys
        )

        assertEquals(4, batches.size)
        assertEquals(1_480, batches.sumOf { it.size })
        assertTrue(batches.all { it.size <= 400 })
        assertTrue(batches.flatten().none(activeKeys::contains))
    }

    @Test
    fun workspaceEmbeddingIdentitySurvivesLineShiftsAndKeepsDuplicateChunksDistinct() {
        val pipeline = WorkspaceRagPipeline()
        val first = CodeChunk(
            filePath = "src/Cache.kt",
            startLine = 2,
            endLine = 4,
            content = "fun cacheValue() = 42",
            headerHint = "fun cacheValue"
        )
        val second = first.copy(startLine = 40, endLine = 42)

        val originalIndex = pipeline.buildChunkIndex("project", listOf(first, second))
        val shiftedIndex = pipeline.buildChunkIndex(
            "project",
            listOf(first.copy(startLine = 102, endLine = 104), second.copy(startLine = 140, endLine = 142))
        )

        assertEquals(2, originalIndex.chunksByKey.size)
        assertEquals(originalIndex.chunksByKey.keys, shiftedIndex.chunksByKey.keys)
        assertEquals(originalIndex.contentHashByKey, shiftedIndex.contentHashByKey)
        for (stableKey in originalIndex.chunksByKey.keys) {
            assertNotEquals(
                originalIndex.legacyKeyByChunkKey[stableKey],
                shiftedIndex.legacyKeyByChunkKey[stableKey]
            )
        }
    }

    @Test
    fun testVectorBlobRoundTripAndKvCacheTurnFormatting() {
        val original = floatArrayOf(0.25f, -0.5f, 0.75f, 0.125f)
        val entity = com.birkneo.Renai.data.entity.WorkspaceChunkEntity(
            chunkKey = "proj:123",
            projectId = "proj",
            filePath = "src/Main.kt",
            startLine = 1,
            endLine = 10,
            headerHint = "fun main",
            content = "fun main() {}",
            contentHash = "123",
            embeddingBlob = com.birkneo.Renai.data.entity.WorkspaceChunkEntity.fromFloatArray(original)
        )
        val restored = entity.toFloatArray()
        assertArrayEquals(original, restored, 1e-6f)
        val cacheProjection = com.birkneo.Renai.data.entity.WorkspaceChunkVectorCache(
            chunkKey = entity.chunkKey,
            startLine = entity.startLine,
            endLine = entity.endLine,
            embeddingBlob = entity.embeddingBlob
        )
        assertArrayEquals(original, cacheProjection.toFloatArray(), 1e-6f)

        val staticPrompt = com.birkneo.Renai.ai.PromptArchitect.constructStaticSystemPrompt(
            session = null,
            persona = "Kotlin Expert"
        )
        assertFalse(staticPrompt.contains("RELEVANT HISTORICAL CONTEXT"))

        val turnPrompt = com.birkneo.Renai.ai.PromptArchitect.constructUserTurnPrompt(
            userInput = "How does auth work?",
            relevantLtmFragments = listOf("[PROJECT] Project uses JWT authentication."),
            episodicRecallFragments = listOf("User asked: \"Where are tokens stored?\" -> Assistant answered: \"In DataStore\"")
        )
        assertTrue(turnPrompt.contains("[RELEVANT HISTORICAL CONTEXT & FACTS]"))
        assertTrue(turnPrompt.contains("- [PROJECT] Project uses JWT authentication."))
        assertTrue(turnPrompt.contains("[EPISODIC PAST CHAT RECALL]"))
        assertTrue(turnPrompt.contains("[USER MESSAGE]\nHow does auth work?"))
    }

    @Test
    fun testSmallToBigParentExpansionAndOverlappingChunkMerge() {
        val lines = mutableListOf<String>()
        lines.add("package com.example.auth")
        lines.add("")
        lines.add("class TokenValidator {")
        lines.add("    fun verifySignature(jwt: String): Boolean {")
        for (i in 1..40) {
            lines.add("        val step$i = jwt.length + $i")
        }
        lines.add("        return true")
        lines.add("    }")
        lines.add("}")

        val file = WorkspaceFile(
            projectId = "proj",
            path = "src/TokenValidator.kt",
            content = lines.joinToString("\n"),
            language = "kotlin"
        )
        val pipeline = WorkspaceRagPipeline()

        // Two overlapping child chunks in the same file (lines 5-25 and lines 20-40)
        val child1 = CodeChunk("src/TokenValidator.kt", 5, 25, lines.subList(4, 25).joinToString("\n"), "fun verifySignature")
        val child2 = CodeChunk("src/TokenValidator.kt", 20, 40, lines.subList(19, 40).joinToString("\n"), "fun verifySignature")

        val expandedAndMerged = pipeline.expandAndMergeParentContexts(
            chunks = listOf(child1, child2),
            fileByPath = mapOf(file.path to file),
            marginLines = 4,
            maxSpanLines = 55,
            topK = 3
        )

        // Both overlapping child chunks should be merged into a single parent-expanded chunk starting at or above `fun verifySignature`
        assertEquals(1, expandedAndMerged.size)
        val merged = expandedAndMerged[0]
        assertTrue(merged.startLine <= 4)
        assertTrue(merged.endLine >= 40)
        assertTrue(merged.content.contains("fun verifySignature(jwt: String): Boolean"))
        assertEquals(5, merged.matchStartLine)
        assertEquals(40, merged.matchEndLine)
    }

    @Test
    fun parentExpansionUsesLargerSpanAllowanceWhenEngineHasMoreContext() {
        val file = WorkspaceFile(
            projectId = "proj",
            path = "src/Large.kt",
            content = (1..140).joinToString("\n") { "val line$it = $it" },
            language = "kotlin"
        )
        val child = CodeChunk(file.path, 60, 80, (60..80).joinToString("\n") { "val line$it = $it" })
        val pipeline = WorkspaceRagPipeline()

        val compact = pipeline.expandAndMergeParentContexts(
            chunks = listOf(child),
            fileByPath = mapOf(file.path to file),
            marginLines = 100,
            maxSpanLines = 55
        ).single()
        val extended = pipeline.expandAndMergeParentContexts(
            chunks = listOf(child),
            fileByPath = mapOf(file.path to file),
            marginLines = 100,
            maxSpanLines = 103
        ).single()

        assertEquals(55, compact.endLine - compact.startLine + 1)
        assertEquals(103, extended.endLine - extended.startLine + 1)
        assertTrue(extended.content.length > compact.content.length)
    }

    @Test
    fun parentExpansionFindsDistantDeclarationWithoutClippingMatchedChild() {
        val lines = (1..120).map { line ->
            when (line) {
                30 -> "fun processLongDocument() {"
                90 -> "    val matchedResult = parseDocument()"
                else -> "    val unrelatedLine$line = $line"
            }
        }
        val file = WorkspaceFile(
            projectId = "proj",
            path = "src/LongProcessor.kt",
            content = lines.joinToString("\n"),
            language = "kotlin"
        )
        val child = CodeChunk(file.path, 75, 90, lines.subList(74, 90).joinToString("\n"))

        val expanded = WorkspaceRagPipeline().expandAndMergeParentContexts(
            chunks = listOf(child),
            fileByPath = mapOf(file.path to file),
            marginLines = 8,
            maxSpanLines = 65
        ).single()

        assertTrue("distant declaration should be included", expanded.content.contains("fun processLongDocument()"))
        assertTrue("matched child end should remain in context", expanded.content.contains("matchedResult = parseDocument()"))
        assertEquals(30, expanded.startLine)
        assertTrue(expanded.endLine >= 90)
        assertTrue(expanded.endLine - expanded.startLine + 1 <= 65)
    }

    @Test
    fun parentExpansionNeverDropsChildWhenChildExceedsRequestedSpan() {
        val file = WorkspaceFile(
            projectId = "proj",
            path = "src/WideChunk.kt",
            content = (1..50).joinToString("\n") { "val line$it = $it" },
            language = "kotlin"
        )
        val child = CodeChunk(file.path, 10, 35, (10..35).joinToString("\n") { "val line$it = $it" })

        val expanded = WorkspaceRagPipeline().expandAndMergeParentContexts(
            chunks = listOf(child),
            fileByPath = mapOf(file.path to file),
            marginLines = 8,
            maxSpanLines = 10
        ).single()

        assertEquals(10, expanded.startLine)
        assertEquals(35, expanded.endLine)
        assertTrue(expanded.content.contains("val line10 = 10"))
        assertTrue(expanded.content.contains("val line35 = 35"))
    }

    @Test
    fun testLtmConsolidatorAtomicParsingDeduplicationAndSupersession() {
        val rawModelOutput = """
            Here is the consolidated memory:
            - [PREF] User prefers concise Kotlin code without unnecessary comments.
            - [PROJECT] Entry activity is MainActivity.kt using Material3 v1.5.0.
            - [FACT] User is testing on a Pixel 9 device.
            - [FACT] User is testing on a Pixel 10a device.
        """.trimIndent()

        val consolidated = com.birkneo.Renai.ai.LtmConsolidator.normalizeAndDeduplicateLtm(rawModelOutput)
        val fragments = com.birkneo.Renai.ai.LtmConsolidator.splitIntoAtomicFragments(consolidated)

        // Meta preamble ("Here is the consolidated memory:") should be stripped
        assertFalse(consolidated.contains("Here is the consolidated"))
        // Filenames and version numbers with dots (`MainActivity.kt`, `v1.5.0`) must remain intact on one line
        assertTrue(fragments.any { it.contains("MainActivity.kt") && it.contains("v1.5.0") })
        // Newer conflicting fact ("Pixel 10a") should supersede older duplicate ("Pixel 9")
        assertTrue(fragments.any { it.contains("Pixel 10a") })
        assertFalse(fragments.any { it.contains("Pixel 9") })
    }

    @Test
    fun ltmConsolidationPromptFitsBudgetAndKeepsRecentConversationAndRankedFacts() {
        val facts = (1..30).map { "[PROJECT] Relevant project detail $it" }
        val conversation = "Earlier discussion. ".repeat(500) + "\nNewest decision: keep RAG context expandable."
        val tokenEstimator: (String) -> Int = { (it.length + 3) / 4 }

        val prompt = com.birkneo.Renai.ai.LtmConsolidator.buildBudgetedConsolidationPrompt(
            rankedExistingFacts = facts,
            newSegment = conversation,
            maxTokens = 450,
            estimateTokens = tokenEstimator
        )

        assertTrue(tokenEstimator(prompt) <= 450)
        assertTrue(prompt.contains("Newest decision: keep RAG context expandable."))
        assertTrue(prompt.contains("[Earlier conversation omitted]"))
        assertTrue(prompt.contains(facts.first()))
    }

    @Test
    fun ltmRetainsExpandedActiveFactPoolAndArchivesOverflow() {
        val facts = (1..70).map { index ->
            com.birkneo.Renai.data.entity.LtmFactEntity.fromTaggedLine(
                sessionId = "pool",
                taggedLine = "[FACT] Distinct durable detail number $index",
                now = index.toLong()
            )
        }

        val result = com.birkneo.Renai.ai.LtmConsolidator.reconcileFactEntities(
            sessionId = "pool",
            existingActiveFacts = facts,
            rawModelOutput = "NOOP | No new memory changes",
            now = 100,
            embedder = null
        )

        assertEquals(64, result.activeFacts.size)
        assertEquals(6, result.invalidatedFacts.size)
        assertTrue(result.activeFacts.any { it.content.contains("number 70") })
        assertTrue(result.invalidatedFacts.all { it.invalidAt != null })
    }

    @Test
    fun testEpisodicExchangeChunking() {
        val messages = listOf(
            com.birkneo.Renai.data.ChatMessage(id = "1", role = com.birkneo.Renai.data.MessageRole.USER, text = "We should use SQLite FTS5 for code search."),
            com.birkneo.Renai.data.ChatMessage(id = "2", role = com.birkneo.Renai.data.MessageRole.ASSISTANT, text = "Agreed, FTS5 with BM25 ranking is ideal for mobile."),
            com.birkneo.Renai.data.ChatMessage(id = "3", role = com.birkneo.Renai.data.MessageRole.USER, text = "Recent turn 1"),
            com.birkneo.Renai.data.ChatMessage(id = "4", role = com.birkneo.Renai.data.MessageRole.ASSISTANT, text = "Recent turn 2")
        )

        val episodes = com.birkneo.Renai.ai.LtmConsolidator.buildEpisodicExchangeChunks(
            allMessagesChronological = messages,
            seededMessageCount = 2
        )

        assertEquals(1, episodes.size)
        assertTrue(episodes[0].contains("SQLite FTS5"))
        assertTrue(episodes[0].contains("BM25 ranking"))
    }

    @Test
    fun contextualRetrievalQueryResolvesShortFollowUpsFromRecentExchange() {
        val messages = listOf(
            com.birkneo.Renai.data.ChatMessage(
                id = "older",
                role = com.birkneo.Renai.data.MessageRole.USER,
                text = "Unrelated older topic about travel"
            ),
            com.birkneo.Renai.data.ChatMessage(
                id = "prior-user",
                role = com.birkneo.Renai.data.MessageRole.USER,
                text = "How does Room FTS5 index Kotlin source files?"
            ),
            com.birkneo.Renai.data.ChatMessage(
                id = "prior-assistant",
                role = com.birkneo.Renai.data.MessageRole.ASSISTANT,
                text = "Room FTS5 indexes workspace chunks and supports BM25 ranking."
            ),
            com.birkneo.Renai.data.ChatMessage(
                id = "current",
                role = com.birkneo.Renai.data.MessageRole.USER,
                text = "What about that?"
            )
        )

        val retrievalQuery = com.birkneo.Renai.ai.ContextualRetrievalQuery.build(
            currentQuery = "What about that?",
            recentMessagesChronological = messages,
            excludeMessageId = "current"
        )

        assertTrue(retrievalQuery.startsWith("What about that?"))
        assertTrue(retrievalQuery.contains("Room FTS5"))
        assertTrue(retrievalQuery.contains("BM25 ranking"))
        assertFalse(retrievalQuery.contains("travel"))
    }

    @Test
    fun episodicExchangeRetainsMoreDetailWhenGivenALargerSnippetBudget() {
        val messages = buildList {
            add(com.birkneo.Renai.data.ChatMessage(
                id = "old-user",
                role = com.birkneo.Renai.data.MessageRole.USER,
                text = "u".repeat(600)
            ))
            add(com.birkneo.Renai.data.ChatMessage(
                id = "old-assistant",
                role = com.birkneo.Renai.data.MessageRole.ASSISTANT,
                text = "a".repeat(600)
            ))
            repeat(10) { index ->
                add(com.birkneo.Renai.data.ChatMessage(
                    id = "recent-$index",
                    role = if (index % 2 == 0) com.birkneo.Renai.data.MessageRole.USER
                    else com.birkneo.Renai.data.MessageRole.ASSISTANT,
                    text = "Recent turn $index"
                ))
            }
        }

        val episodes = com.birkneo.Renai.ai.LtmConsolidator.buildEpisodicExchangeChunks(
            allMessagesChronological = messages,
            seededMessageCount = 10,
            maxSnippetChars = 600
        )

        assertEquals(1, episodes.size)
        assertTrue(episodes.single().contains("u".repeat(250)))
        assertTrue(episodes.single().contains("a".repeat(250)))
    }

    @Test
    fun testLtmFactEntityReconciliationWithEmbeddingCosineDistanceAndAddUpdateDeleteOperations() {
        // Synthetic embedding map where semantically synonymous facts have high cosine similarity (> 0.90)
        // despite having zero lexical word overlap.
        val syntheticEmbeddings = mapOf(
            "[PREF] User likes dark mode UI." to floatArrayOf(0.95f, 0.10f, 0.0f, 0.0f),
            "[PREF] User exclusively uses the obsidian theme." to floatArrayOf(0.93f, 0.14f, 0.0f, 0.0f),
            "[FACT] User drives a Honda Civic." to floatArrayOf(0.0f, 0.95f, 0.10f, 0.0f),
            "[PROJECT] Database uses Room v8." to floatArrayOf(0.0f, 0.0f, 0.96f, 0.05f),
            "[PROJECT] Database migrated to Room v9 with session_ltm_facts." to floatArrayOf(0.0f, 0.0f, 0.94f, 0.12f),
            "[GOAL] Ship v0.9 release." to floatArrayOf(0.05f, 0.0f, 0.0f, 0.98f)
        )
        val embedder: (String) -> FloatArray = { line ->
            syntheticEmbeddings[line.trim()] ?: floatArrayOf(0.25f, 0.25f, 0.25f, 0.25f)
        }

        val initialFacts = listOf(
            com.birkneo.Renai.data.entity.LtmFactEntity.fromTaggedLine(
                sessionId = "s1",
                taggedLine = "[PREF] User likes dark mode UI.",
                now = 1000L,
                embedding = embedder("[PREF] User likes dark mode UI.")
            ),
            com.birkneo.Renai.data.entity.LtmFactEntity.fromTaggedLine(
                sessionId = "s1",
                taggedLine = "[FACT] User drives a Honda Civic.",
                now = 1001L,
                embedding = embedder("[FACT] User drives a Honda Civic.")
            ),
            com.birkneo.Renai.data.entity.LtmFactEntity.fromTaggedLine(
                sessionId = "s1",
                taggedLine = "[PROJECT] Database uses Room v8.",
                now = 1002L,
                embedding = embedder("[PROJECT] Database uses Room v8.")
            )
        )

        val modelOps = """
            ADD | [PREF] User exclusively uses the obsidian theme.
            UPDATE | Database uses Room v8 -> [PROJECT] Database migrated to Room v9 with session_ltm_facts.
            DELETE | [FACT] User drives a Honda Civic.
            ADD | [GOAL] Ship v0.9 release.
            NOOP | No other changes
        """.trimIndent()

        val result = com.birkneo.Renai.ai.LtmConsolidator.reconcileFactEntities(
            sessionId = "s1",
            existingActiveFacts = initialFacts,
            rawModelOutput = modelOps,
            now = 2000L,
            embedder = embedder
        )

        val activeLines = result.activeFacts.map { it.toTaggedLine() }

        // 1. "obsidian theme" superseded "dark mode UI" via high embedding cosine similarity
        assertTrue(activeLines.contains("[PREF] User exclusively uses the obsidian theme."))
        assertFalse(activeLines.contains("[PREF] User likes dark mode UI."))

        // 2. Explicit UPDATE superseded "Room v8" with "Room v9"
        assertTrue(activeLines.contains("[PROJECT] Database migrated to Room v9 with session_ltm_facts."))
        assertFalse(activeLines.contains("[PROJECT] Database uses Room v8."))

        // 3. Explicit DELETE invalidated "Honda Civic"
        assertFalse(activeLines.contains("[FACT] User drives a Honda Civic."))

        // 4. Explicit ADD inserted new goal
        assertTrue(activeLines.contains("[GOAL] Ship v0.9 release."))

        // 5. Bi-temporal provenance: all 3 replaced/deleted initial facts are preserved in invalidatedFacts with non-null invalidAt
        assertEquals(3, result.invalidatedFacts.size)
        assertTrue(result.invalidatedFacts.all { !it.isActive() && (it.invalidAt ?: 0L) >= 2000L })

        // 6. Verify vector BLOB round-trip on active entities
        val obsidianEntity = result.activeFacts.first { it.content.contains("obsidian") }
        assertArrayEquals(
            syntheticEmbeddings["[PREF] User exclusively uses the obsidian theme."]!!,
            obsidianEntity.toFloatArray(),
            1e-5f
        )
    }
}
