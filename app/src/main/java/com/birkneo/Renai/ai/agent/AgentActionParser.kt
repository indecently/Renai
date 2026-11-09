package com.birkneo.Renai.ai.agent

/**
 * Robust parser for extracting Thoughts and Structured Actions from
 * on-device Gemma LLM outputs.
 */
object AgentActionParser {

    private val THOUGHT_REGEX = Regex("<think>([\\s\\S]*?)</think>|<thought>([\\s\\S]*?)</thought>", RegexOption.IGNORE_CASE)
    private val ACTION_TAG_REGEX = Regex("<action\\s+name=[\"']([^\"']+)[\"']([\\s\\S]*?)(?:/>|>([\\s\\S]*?)</action>)", RegexOption.IGNORE_CASE)
    private val ARG_TAG_REGEX = Regex("<arg\\s+name=[\"']([^\"']+)[\"']>([\\s\\S]*?)</arg>", RegexOption.IGNORE_CASE)
    private val ATTR_REGEX = Regex("([a-zA-Z0-9_-]+)=[\"']([^\"']*)[\"']")
    private val CODE_BLOCK_FALLBACK = Regex("```(?:[a-zA-Z0-9_\\-+]+)?(?:\\s+file=[\"']([^\"']+)[\"'])?\\n([\\s\\S]*?)```")

    fun parse(rawOutput: String, defaultFilePath: String? = null): ParsedAgentTurn {
        val trimmed = rawOutput.trim()

        // 1. Extract Thought
        val thoughtMatch = THOUGHT_REGEX.find(trimmed)
        val thought = thoughtMatch?.let {
            (it.groupValues[1].ifEmpty { it.groupValues[2] }).trim()
        }

        // 2. Extract Action Tag
        val actionMatch = ACTION_TAG_REGEX.find(trimmed)
        if (actionMatch != null) {
            val actionName = actionMatch.groupValues[1].lowercase().trim()
            val attrsString = actionMatch.groupValues[2].trim()
            val bodyString = actionMatch.groupValues[3].trim()

            // Collect parameters from both XML attributes and <arg> child tags
            val params = mutableMapOf<String, String>()

            // Parse attributes in <action ...>
            ATTR_REGEX.findAll(attrsString).forEach { match ->
                val key = match.groupValues[1].lowercase().trim()
                val value = match.groupValues[2].trim()
                params[key] = value
            }

            // Parse <arg name="...">body</arg>
            if (bodyString.isNotEmpty()) {
                val argMatches = ARG_TAG_REGEX.findAll(bodyString).toList()
                if (argMatches.isNotEmpty()) {
                    argMatches.forEach { argMatch ->
                        val argName = argMatch.groupValues[1].lowercase().trim()
                        val argValue = argMatch.groupValues[2].trim()
                        params[argName] = argValue
                    }
                } else if (!params.containsKey("content") && !params.containsKey("summary")) {
                    // Raw text inside <action> body if no <arg> tags used
                    if (actionName == "final_answer") {
                        params["summary"] = bodyString
                    } else {
                        params["content"] = bodyString
                    }
                }
            }

            val action = mapToAction(actionName, params, defaultFilePath, trimmed)
            return ParsedAgentTurn(thought = thought, action = action, rawText = trimmed)
        }

        // 3. Fallback: Parse Markdown Code Blocks as StageEdit
        val codeMatch = CODE_BLOCK_FALLBACK.find(trimmed)
        if (codeMatch != null) {
            val filePath = codeMatch.groupValues[1].ifEmpty { defaultFilePath ?: "src/Main.kt" }
            val code = codeMatch.groupValues[2]
            return ParsedAgentTurn(
                thought = thought ?: "Proposed code change for $filePath",
                action = AgentAction.StageEdit(path = filePath, proposedContent = code),
                rawText = trimmed
            )
        }

        // 4. Fallback: If no action tags and no code blocks, treat conversational response as FinalAnswer
        val textWithoutThought = trimmed.replace(THOUGHT_REGEX, "").trim()
        if (textWithoutThought.isNotEmpty()) {
            return ParsedAgentTurn(
                thought = thought,
                action = AgentAction.FinalAnswer(summary = textWithoutThought),
                rawText = trimmed
            )
        }

        return ParsedAgentTurn(
            thought = thought,
            action = AgentAction.Malformed(rawText = trimmed, reason = "No action found in response."),
            rawText = trimmed
        )
    }

    private fun stripMarkdownCodeFences(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("```") && trimmed.endsWith("```")) {
            val firstNewline = trimmed.indexOf('\n')
            val lastFence = trimmed.lastIndexOf("```")
            if (firstNewline in 1 until lastFence) {
                return trimmed.substring(firstNewline + 1, lastFence).trimEnd()
            }
        }
        return trimmed
    }

    private fun mapToAction(
        actionName: String,
        params: Map<String, String>,
        defaultFilePath: String?,
        rawText: String
    ): AgentAction {
        return when (actionName) {
            "list_files" -> {
                AgentAction.ListFiles(directory = params["directory"] ?: "")
            }
            "read_file" -> {
                val path = params["path"] ?: defaultFilePath
                if (path.isNullOrBlank()) {
                    AgentAction.Malformed(rawText, "Missing 'path' parameter for read_file action.")
                } else {
                    val startLine = params["start_line"]?.toIntOrNull()
                    val endLine = params["end_line"]?.toIntOrNull()
                    AgentAction.ReadFile(path = path, startLine = startLine, endLine = endLine)
                }
            }
            "create_file" -> {
                val path = params["path"]
                val content = stripMarkdownCodeFences(params["content"] ?: "")
                if (path.isNullOrBlank()) {
                    AgentAction.Malformed(rawText, "Missing 'path' parameter for create_file action.")
                } else {
                    AgentAction.CreateFile(path = path, content = content)
                }
            }
            "stage_edit", "edit_file" -> {
                val path = params["path"] ?: defaultFilePath
                val content = stripMarkdownCodeFences(params["content"] ?: "")
                if (path.isNullOrBlank()) {
                    AgentAction.Malformed(rawText, "Missing 'path' parameter for stage_edit action.")
                } else {
                    AgentAction.StageEdit(path = path, proposedContent = content)
                }
            }
            "delete_file" -> {
                val path = params["path"]
                if (path.isNullOrBlank()) {
                    AgentAction.Malformed(rawText, "Missing 'path' parameter for delete_file action.")
                } else {
                    AgentAction.DeleteFile(path = path)
                }
            }
            "semantic_search", "code_search", "search_code" -> {
                val query = params["query"] ?: params["content"] ?: ""
                if (query.isBlank()) {
                    AgentAction.Malformed(rawText, "Missing 'query' parameter for semantic_search action.")
                } else {
                    AgentAction.SemanticSearch(query = query.trim())
                }
            }
            "web_search", "search_web", "google_search" -> {
                val query = params["query"] ?: params["content"] ?: ""
                if (query.isBlank()) {
                    AgentAction.Malformed(rawText, "Missing 'query' parameter for web_search action.")
                } else {
                    AgentAction.WebSearch(query = query.trim())
                }
            }
            "fetch_web_page", "fetch_page", "read_url", "scrape_url" -> {
                val url = params["url"] ?: params["content"] ?: ""
                if (url.isBlank()) {
                    AgentAction.Malformed(rawText, "Missing 'url' parameter for fetch_web_page action.")
                } else {
                    AgentAction.FetchWebPage(url = url.trim())
                }
            }
            "open_browser", "browse_url" -> {
                val url = params["url"] ?: params["content"] ?: ""
                if (url.isBlank()) {
                    AgentAction.Malformed(rawText, "Missing 'url' parameter for open_browser action.")
                } else {
                    AgentAction.OpenBrowser(url = url.trim())
                }
            }
            "final_answer" -> {
                val summary = params["summary"] ?: params["content"] ?: rawText.substringAfterLast("</action>", rawText)
                AgentAction.FinalAnswer(summary = summary.trim())
            }
            else -> {
                AgentAction.Malformed(rawText, "Unknown action name: '$actionName'")
            }
        }
    }
}
