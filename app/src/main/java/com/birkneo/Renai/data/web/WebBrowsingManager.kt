package com.birkneo.Renai.data.web

import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class WebBrowsingManager(
    private val httpClient: OkHttpClient = defaultClient()
) {
    companion object {
        private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

        private fun defaultClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }
    }

    private val scraper = DuckDuckGoSearchScraper(httpClient)
    private val markdownConverter = HtmlToMarkdownConverter()

    // Caches to avoid duplicate network queries
    private val searchCache = ConcurrentHashMap<String, Pair<Long, List<WebSearchResult>>>()
    private val pageCache = ConcurrentHashMap<String, Pair<Long, String>>()

    private val SEARCH_CACHE_TTL_MS = 5 * 60 * 1000L // 5 minutes
    private val PAGE_CACHE_TTL_MS = 10 * 60 * 1000L   // 10 minutes

    /**
     * Executes DuckDuckGo web search with caching.
     */
    fun search(query: String, maxResults: Int = 4): Result<List<WebSearchResult>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return Result.success(emptyList())

        val now = System.currentTimeMillis()
        val cached = searchCache[trimmed]
        if (cached != null && (now - cached.first) < SEARCH_CACHE_TTL_MS) {
            return Result.success(cached.second)
        }

        val result = scraper.search(trimmed, maxResults)
        result.onSuccess { list ->
            if (list.isNotEmpty()) {
                searchCache[trimmed] = Pair(now, list)
            }
        }
        return result
    }

    /**
     * Fetches raw HTML of a web page.
     */
    fun fetchRawHtml(url: String): Result<String> {
        val trimmedUrl = url.trim()
        if (!trimmedUrl.startsWith("http://") && !trimmedUrl.startsWith("https://")) {
            return Result.failure(IllegalArgumentException("Invalid URL protocol. Must start with http:// or https://"))
        }

        return runCatching {
            val request = Request.Builder()
                .url(trimmedUrl)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.5")
                .build()

            val response = httpClient.newCall(request).execute()
            if (!response.isSuccessful) {
                throw IllegalStateException("HTTP ${response.code}: ${response.message}")
            }

            response.body?.string() ?: ""
        }
    }

    /**
     * Fetches a web page and converts it into distilled Markdown with a token budget.
     */
    fun fetchPageMarkdown(url: String, maxTokens: Int = 800): Result<String> {
        val trimmedUrl = url.trim()
        val now = System.currentTimeMillis()
        val cacheKey = "$trimmedUrl:$maxTokens"
        val cached = pageCache[cacheKey]
        if (cached != null && (now - cached.first) < PAGE_CACHE_TTL_MS) {
            return Result.success(cached.second)
        }

        val htmlResult = fetchRawHtml(trimmedUrl)
        return htmlResult.map { html ->
            val markdown = markdownConverter.convert(html, baseUrl = trimmedUrl, maxTokens = maxTokens)
            if (markdown.isNotBlank()) {
                pageCache[cacheKey] = Pair(now, markdown)
            }
            markdown
        }
    }

    /**
     * Formats search results into a clean string for injecting into the model's turn context.
     */
    fun formatSearchResultsForModel(query: String, results: List<WebSearchResult>): String {
        if (results.isEmpty()) {
            return "[No relevant web search results found for: \"$query\"]"
        }

        return buildString {
            append("[Web Search Results for: \"").append(query).append("\"]\n")
            results.forEachIndexed { index, res ->
                append("${index + 1}. **${res.title}**\n")
                append("   URL: ${res.url}\n")
                if (res.snippet.isNotBlank()) {
                    append("   Summary: ${res.snippet}\n")
                }
            }
        }
    }
}
