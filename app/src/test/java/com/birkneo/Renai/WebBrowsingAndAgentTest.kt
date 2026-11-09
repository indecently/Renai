package com.birkneo.Renai

import com.birkneo.Renai.ai.agent.AgentAction
import com.birkneo.Renai.ai.agent.AgentActionParser
import com.birkneo.Renai.data.web.DuckDuckGoSearchScraper
import com.birkneo.Renai.data.web.HtmlToMarkdownConverter
import com.birkneo.Renai.data.web.WebBrowsingManager
import com.birkneo.Renai.data.web.WebSearchResult
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test

class WebBrowsingAndAgentTest {

    @Test
    fun testUnwrapDuckDuckGoRedirectUrl() {
        val scraper = DuckDuckGoSearchScraper(OkHttpClient())
        
        val ddgRedirect = "//duckduckgo.com/l/?uddg=https%3A%2F%2Fdeveloper.android.com%2Fdevelop%2Fui%2Fcompose&rut=abc123xyz"
        val cleanUrl = scraper.unwrapDuckDuckGoUrl(ddgRedirect)
        assertEquals("https://developer.android.com/develop/ui/compose", cleanUrl)

        val directUrl = "https://kotlinlang.org/docs/home.html"
        assertEquals(directUrl, scraper.unwrapDuckDuckGoUrl(directUrl))
    }

    @Test
    fun testParseDuckDuckGoHtmlResults() {
        val scraper = DuckDuckGoSearchScraper(OkHttpClient())

        val mockHtml = """
            <!DOCTYPE html>
            <html>
            <body>
                <div class="results">
                    <!-- Sponsored result should be ignored -->
                    <div class="result result--ad">
                        <a class="result__title" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fad.com">Ad Title</a>
                        <div class="result__snippet">Ad text</div>
                    </div>

                    <!-- Organic result 1 -->
                    <div class="result results_links_deep">
                        <h2 class="result__title">
                            <a class="result__url" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fdeveloper.android.com%2Fcompose">Jetpack Compose UI</a>
                        </h2>
                        <a class="result__snippet">Build modern, declarative Android UIs with Jetpack Compose and Kotlin.</a>
                    </div>

                    <!-- Organic result 2 -->
                    <div class="result web-result">
                        <a class="result__title" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fkotlinlang.org">Kotlin Programming Language</a>
                        <div class="result__snippet">Concise, modern, and safe programming language for Android and multiplatform.</div>
                    </div>
                </div>
            </body>
            </html>
        """.trimIndent()

        val results = scraper.parseSearchResults(mockHtml, maxResults = 5)
        assertEquals(2, results.size)

        assertEquals("Jetpack Compose UI", results[0].title)
        assertEquals("https://developer.android.com/compose", results[0].url)
        assertTrue(results[0].snippet.contains("declarative Android UIs"))

        assertEquals("Kotlin Programming Language", results[1].title)
        assertEquals("https://kotlinlang.org", results[1].url)
        assertTrue(results[1].snippet.contains("Concise, modern, and safe"))
    }

    @Test
    fun testHtmlToMarkdownConversionAndNoiseStripping() {
        val converter = HtmlToMarkdownConverter()

        val rawHtml = """
            <!DOCTYPE html>
            <html>
            <head><title>Test Article</title></head>
            <body>
                <nav id="nav"><ul><li><a href="/home">Home</a></li><li><a href="/about">About</a></li></ul></nav>
                <div class="cookie-banner">Please accept cookies to continue.</div>
                <article>
                    <h1>Understanding Jetpack Compose</h1>
                    <p>Jetpack Compose is Android's recommended modern toolkit for building native UI.</p>
                    <div class="ad">Buy our sponsored phones now!</div>
                    <h2>Key Benefits</h2>
                    <ul>
                        <li>Declarative programming model</li>
                        <li>Less boilerplate code</li>
                    </ul>
                    <pre><code>val name = "Compose"
println("Hello, " + name)</code></pre>
                    <p>For more details, check the <a href="https://android.com">official site</a>.</p>
                </article>
                <footer>Copyright 2026 Android Inc.</footer>
            </body>
            </html>
        """.trimIndent()

        val markdown = converter.convert(rawHtml, baseUrl = "https://android.com", maxTokens = 1000)

        // Verifies noise is removed
        assertFalse(markdown.contains("cookie-banner"))
        assertFalse(markdown.contains("Please accept cookies"))
        assertFalse(markdown.contains("Buy our sponsored phones"))
        assertFalse(markdown.contains("Copyright 2026"))

        // Verifies headings and content preserved
        assertTrue(markdown.contains("# Understanding Jetpack Compose"))
        assertTrue(markdown.contains("## Key Benefits"))
        assertTrue(markdown.contains("- Declarative programming model"))
        assertTrue(markdown.contains("- Less boilerplate code"))
        assertTrue(markdown.contains("[official site](https://android.com)"))
        assertTrue(markdown.contains("```"))
    }

    @Test
    fun testHtmlToMarkdownTokenBudgetTruncation() {
        val converter = HtmlToMarkdownConverter()
        val longContent = StringBuilder().apply {
            repeat(100) { i ->
                append("Paragraph $i: On-device models have limited context window size, which requires strict budgeting.\n\n")
            }
        }.toString()

        val html = "<article>$longContent</article>"
        val maxTokens = 100
        val converted = converter.convert(html, maxTokens = maxTokens)

        assertTrue(converted.length < longContent.length)
        assertTrue(converted.contains("[...Content truncated to fit context budget...]"))
    }

    @Test
    fun testParseWebSearchAgentAction() {
        val raw = """
            <thought>The user is asking about the latest release of Compose BOM 2026.</thought>
            <action name="web_search">
                <arg name="query">Compose BOM 2026 release notes</arg>
            </action>
        """.trimIndent()

        val parsed = AgentActionParser.parse(raw)
        assertEquals("The user is asking about the latest release of Compose BOM 2026.", parsed.thought)
        assertTrue(parsed.action is AgentAction.WebSearch)
        val action = parsed.action as AgentAction.WebSearch
        assertEquals("Compose BOM 2026 release notes", action.query)
    }

    @Test
    fun testParseFetchWebPageAgentAction() {
        val raw = """
            <thought>I should inspect the exact API documentation.</thought>
            <action name="fetch_web_page" url="https://developer.android.com/reference/kotlin/androidx/compose/material3/package-summary"/>
        """.trimIndent()

        val parsed = AgentActionParser.parse(raw)
        assertTrue(parsed.action is AgentAction.FetchWebPage)
        val action = parsed.action as AgentAction.FetchWebPage
        assertEquals("https://developer.android.com/reference/kotlin/androidx/compose/material3/package-summary", action.url)
    }

    @Test
    fun testParseOpenBrowserAgentAction() {
        val raw = """
            <action name="open_browser">
                <arg name="url">https://github.com/google/mediapipe</arg>
            </action>
        """.trimIndent()

        val parsed = AgentActionParser.parse(raw)
        assertTrue(parsed.action is AgentAction.OpenBrowser)
        val action = parsed.action as AgentAction.OpenBrowser
        assertEquals("https://github.com/google/mediapipe", action.url)
    }

    @Test
    fun testFormatSearchResultsForModel() {
        val manager = WebBrowsingManager(OkHttpClient())
        val searchResults = listOf(
            WebSearchResult("Android 16 Features", "https://android.com/16", "Android 16 introduces new AI capabilities."),
            WebSearchResult("LiteRT 0.18 Docs", "https://ai.google.dev/litert", "LiteRT delivers optimized on-device inference.")
        )

        val formatted = manager.formatSearchResultsForModel("Android 16 LiteRT", searchResults)
        assertTrue(formatted.contains("[Web Search Results for: \"Android 16 LiteRT\"]"))
        assertTrue(formatted.contains("**Android 16 Features**"))
        assertTrue(formatted.contains("URL: https://android.com/16"))
        assertTrue(formatted.contains("**LiteRT 0.18 Docs**"))
    }
}
