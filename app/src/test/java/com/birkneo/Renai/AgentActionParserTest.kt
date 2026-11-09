package com.birkneo.Renai

import com.birkneo.Renai.ai.agent.AgentAction
import com.birkneo.Renai.ai.agent.AgentActionParser
import org.junit.Assert.*
import org.junit.Test

class AgentActionParserTest {

    @Test
    fun testParseThoughtAndReadFileAction() {
        val raw = """
            <thought>
            I need to check the contents of MainActivity.kt first.
            </thought>
            <action name="read_file" path="src/MainActivity.kt" start_line="1" end_line="30"/>
        """.trimIndent()

        val parsed = AgentActionParser.parse(raw)
        assertEquals("I need to check the contents of MainActivity.kt first.", parsed.thought)
        assertTrue(parsed.action is AgentAction.ReadFile)
        val action = parsed.action as AgentAction.ReadFile
        assertEquals("src/MainActivity.kt", action.path)
        assertEquals(1, action.startLine)
        assertEquals(30, action.endLine)
    }

    @Test
    fun testParseListFilesAction() {
        val raw = """
            <thought>Let's see what files exist in this project.</thought>
            <action name="list_files"/>
        """.trimIndent()

        val parsed = AgentActionParser.parse(raw)
        assertEquals("Let's see what files exist in this project.", parsed.thought)
        assertTrue(parsed.action is AgentAction.ListFiles)
    }

    @Test
    fun testParseCreateFileAction() {
        val raw = """
            <thought>Creating a new utility file.</thought>
            <action name="create_file" path="src/Utils.kt">
            package com.example
            fun add(a: Int, b: Int) = a + b
            </action>
        """.trimIndent()

        val parsed = AgentActionParser.parse(raw)
        assertEquals("Creating a new utility file.", parsed.thought)
        assertTrue(parsed.action is AgentAction.CreateFile)
        val action = parsed.action as AgentAction.CreateFile
        assertEquals("src/Utils.kt", action.path)
        assertTrue(action.content.contains("fun add"))
    }

    @Test
    fun testParseStageEditActionWithArgs() {
        val raw = """
            <thought>Modifying Main.kt to implement requested greeting.</thought>
            <action name="stage_edit">
            <arg name="path">src/Main.kt</arg>
            <arg name="content">
            fun greeting() = "Hello ReAct"
            </arg>
            </action>
        """.trimIndent()

        val parsed = AgentActionParser.parse(raw)
        assertTrue(parsed.action is AgentAction.StageEdit)
        val action = parsed.action as AgentAction.StageEdit
        assertEquals("src/Main.kt", action.path)
        assertTrue(action.proposedContent.contains("Hello ReAct"))
    }

    @Test
    fun testParseFinalAnswerAction() {
        val raw = """
            <thought>The changes have been staged and verified.</thought>
            <action name="final_answer">
            Successfully added the greeting function to Main.kt.
            </action>
        """.trimIndent()

        val parsed = AgentActionParser.parse(raw)
        assertTrue(parsed.action is AgentAction.FinalAnswer)
        val action = parsed.action as AgentAction.FinalAnswer
        assertTrue(action.summary.contains("Successfully added"))
    }

    @Test
    fun testParseMarkdownCodeBlockFallback() {
        val raw = """
            Here is the updated code for Main.kt:
            ```kotlin file="src/Main.kt"
            package com.example
            fun main() {}
            ```
        """.trimIndent()

        val parsed = AgentActionParser.parse(raw)
        assertTrue(parsed.action is AgentAction.StageEdit)
        val action = parsed.action as AgentAction.StageEdit
        assertEquals("src/Main.kt", action.path)
        assertTrue(action.proposedContent.contains("fun main()"))
    }

    @Test
    fun testParseSemanticSearchAction() {
        val raw = """
            <thought>I should search for where database authentication is defined.</thought>
            <action name="semantic_search" query="user authentication"/>
        """.trimIndent()

        val parsed = AgentActionParser.parse(raw)
        assertTrue(parsed.action is AgentAction.SemanticSearch)
        val action = parsed.action as AgentAction.SemanticSearch
        assertEquals("user authentication", action.query)
    }

    @Test
    fun testParseMalformedAction() {
        val raw = """
            <action name="unknown_tool_call"/>
        """.trimIndent()

        val parsed = AgentActionParser.parse(raw)
        assertTrue(parsed.action is AgentAction.Malformed)
    }
}
