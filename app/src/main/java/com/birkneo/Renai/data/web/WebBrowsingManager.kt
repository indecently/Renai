package com.birkneo.Renai.data.web

import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Dns
import java.util.concurrent.TimeUnit

class WebBrowsingManager(
    private val httpClient: OkHttpClient = defaultClient()
) {
    companion object {
        private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        private const val MAX_PAGE_BYTES = 2 * 1024 * 1024
        private const val MAX_FETCH_DURATION_MS = 25_000L
        private const val MAX_REDIRECTS = 5
        private const val MAX_CACHE_ENTRIES = 64
        private val REDIRECT_CODES = setOf(300, 301, 302, 303, 307, 308)

        private fun defaultClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .callTimeout(25, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }
    }

    private val scraper = DuckDuckGoSearchScraper(httpClient)
    private val markdownConverter = HtmlToMarkdownConverter()

    private val SEARCH_CACHE_TTL_MS = 5 * 60 * 1000L // 5 minutes
    private val PAGE_CACHE_TTL_MS = 10 * 60 * 1000L   // 10 minutes
    private val searchCache = BoundedTtlCache<SearchCacheKey, List<WebSearchResult>>(
        maxEntries = MAX_CACHE_ENTRIES,
        ttlMillis = SEARCH_CACHE_TTL_MS
    )
    private val pageCache = BoundedTtlCache<PageCacheKey, String>(
        maxEntries = MAX_CACHE_ENTRIES,
        ttlMillis = PAGE_CACHE_TTL_MS
    )

    private data class SearchCacheKey(val query: String, val maxResults: Int)
    private data class PageCacheKey(val url: String, val maxTokens: Int)

    internal fun getDebugCacheStats(): Map<String, String> = mapOf(
        "searchCacheSize" to searchCache.size().toString(),
        "pageCacheSize" to pageCache.size().toString(),
        "maxEntries" to MAX_CACHE_ENTRIES.toString(),
        "searchTtlMs" to SEARCH_CACHE_TTL_MS.toString(),
        "pageTtlMs" to PAGE_CACHE_TTL_MS.toString()
    )

    internal fun clearCachesForDebug() {
        searchCache.clear()
        pageCache.clear()
    }

    /**
     * Executes DuckDuckGo web search with caching.
     */
    fun search(query: String, maxResults: Int = 4): Result<List<WebSearchResult>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return Result.success(emptyList())

        com.birkneo.Renai.debug.DebugFaultHooks.current().mockWebSearchJson?.takeIf { it.isNotBlank() }?.let { mock ->
            com.birkneo.Renai.di.GemmaContainer.getDebugBridgeOrNull()?.emit(
                subsystem = "web",
                name = "mock_search",
                message = "Returned debug mock search payload for '$trimmed'"
            )
            return Result.success(listOf(WebSearchResult(title = "Debug Mock Result", url = "https://example.invalid/mock", snippet = mock)))
        }

        val cacheKey = SearchCacheKey(trimmed, maxResults)
        searchCache.get(cacheKey)?.let {
            com.birkneo.Renai.di.GemmaContainer.getDebugBridgeOrNull()?.emit(
                subsystem = "web",
                name = "search_cache_hit",
                message = "Search cache hit for '$trimmed'"
            )
            return Result.success(it)
        }

        val result = scraper.search(trimmed, maxResults)
        result.onSuccess { list ->
            if (list.isNotEmpty()) {
                searchCache.put(cacheKey, list)
            }
            com.birkneo.Renai.di.GemmaContainer.getDebugBridgeOrNull()?.emit(
                subsystem = "web",
                name = "search_complete",
                message = "Search '${trimmed}' returned ${list.size} results"
            )
        }.onFailure { err ->
            com.birkneo.Renai.di.GemmaContainer.getDebugBridgeOrNull()?.emit(
                subsystem = "web",
                name = "search_error",
                message = err.message ?: "Search failed",
                level = "WARN"
            )
        }
        return result
    }

    /**
     * Fetches raw HTML of a web page.
     */
    fun fetchRawHtml(url: String): Result<String> {
        val trimmedUrl = url.trim()
        val initialUrl = WebAddressPolicy.parseHttpUrl(trimmedUrl)
            ?: return Result.failure(IllegalArgumentException("Enter a valid public HTTP or HTTPS URL."))

        return runCatching {
            val guardedClient = httpClient.newBuilder()
                .callTimeout(MAX_FETCH_DURATION_MS, TimeUnit.MILLISECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .connectionPool(ConnectionPool())
                .dns(object : Dns {
                    override fun lookup(hostname: String) = WebAddressPolicy.resolvePublicHost(hostname)
                })
                .build()

            var currentUrl = initialUrl
            val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(MAX_FETCH_DURATION_MS)
            for (redirectCount in 0..MAX_REDIRECTS) {
                WebAddressPolicy.requirePublicLiteralAddress(currentUrl.host)
                val remainingNanos = deadlineNanos - System.nanoTime()
                check(remainingNanos > 0) { "The page took too long to load." }
                val attemptClient = guardedClient.newBuilder()
                    .callTimeout(remainingNanos, TimeUnit.NANOSECONDS)
                    .build()
                val request = Request.Builder()
                    .url(currentUrl)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.5")
                    .build()

                attemptClient.newCall(request).execute().use { response ->
                    if (response.code in REDIRECT_CODES) {
                        check(redirectCount < MAX_REDIRECTS) { "The page redirected too many times." }
                        val location = response.header("Location")
                            ?: error("The page returned a redirect without a destination.")
                        val nextUrl = currentUrl.resolve(location)
                            ?: error("The page returned an invalid redirect destination.")
                        check(nextUrl.scheme == "http" || nextUrl.scheme == "https") {
                            "The page redirected to an unsupported URL protocol."
                        }
                        check(currentUrl.scheme != "https" || nextUrl.scheme == "https") {
                            "The page attempted to downgrade from HTTPS to HTTP."
                        }
                        check(WebAddressPolicy.parseHttpUrl(nextUrl.toString()) != null) {
                            "The page redirected to an invalid or private network URL."
                        }
                        WebAddressPolicy.requirePublicLiteralAddress(nextUrl.host)
                        currentUrl = nextUrl
                    } else {
                        check(response.isSuccessful) { "HTTP ${response.code}: ${response.message}" }
                        val body = response.body ?: error("The page returned an empty response.")
                        val contentType = body.contentType()
                        check(contentType == null || contentType.type == "text" ||
                            contentType.subtype == "xhtml+xml" || contentType.subtype == "xml"
                        ) { "The URL did not return an HTML or text page." }
                        return@runCatching readBoundedResponseBody(
                            body,
                            MAX_PAGE_BYTES,
                            "The page is larger than the 2 MB web browsing limit."
                        )
                    }
                }
            }
            error("Could not load the page.")
        }
    }

    /**
     * Fetches a web page and converts it into distilled Markdown with a token budget.
     */
    fun fetchPageMarkdown(url: String, maxTokens: Int = 800): Result<String> {
        val trimmedUrl = url.trim()
        val cacheKey = PageCacheKey(trimmedUrl, maxTokens)
        pageCache.get(cacheKey)?.let { return Result.success(it) }

        val htmlResult = fetchRawHtml(trimmedUrl)
        return htmlResult.map { html ->
            val markdown = markdownConverter.convert(html, baseUrl = trimmedUrl, maxTokens = maxTokens)
            if (markdown.isNotBlank()) {
                pageCache.put(cacheKey, markdown)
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
