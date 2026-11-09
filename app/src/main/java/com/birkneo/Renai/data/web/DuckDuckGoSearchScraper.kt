package com.birkneo.Renai.data.web

import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

class DuckDuckGoSearchScraper(
    private val httpClient: OkHttpClient
) {
    companion object {
        private const val DDG_HTML_ENDPOINT = "https://html.duckduckgo.com/html/"
        private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        private const val MAX_SEARCH_RESPONSE_BYTES = 1024 * 1024
    }

    /**
     * Executes a zero-API-key web search against DuckDuckGo static HTML endpoint
     * and extracts title, clean URL, and snippet.
     */
    fun search(query: String, maxResults: Int = 5): Result<List<WebSearchResult>> {
        if (query.isBlank()) {
            return Result.success(emptyList())
        }

        return runCatching {
            val formBody = FormBody.Builder()
                .add("q", query.trim())
                .add("b", "")
                .build()

            val request = Request.Builder()
                .url(DDG_HTML_ENDPOINT)
                .post(formBody)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.5")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@runCatching emptyList()
                }

                val body = response.body ?: return@runCatching emptyList()
                val html = readBoundedResponseBody(
                    body,
                    MAX_SEARCH_RESPONSE_BYTES,
                    "The search service returned a response larger than 1 MB."
                )
                parseSearchResults(html, maxResults)
            }
        }
    }

    fun parseSearchResults(html: String, maxResults: Int = 5): List<WebSearchResult> {
        val document = Jsoup.parse(html)
        val resultElements = document.select("div.results .result, div.results_links_deep, div.web-result")
        val results = mutableListOf<WebSearchResult>()

        for (elem in resultElements) {
            if (results.size >= maxResults) break

            // Skip ads or sponsored links
            if (elem.hasClass("result--ad") || elem.hasClass("results__badge")) continue

            val titleElem = elem.selectFirst("a.result__url, a.result__title, h2.result__title a")
            val snippetElem = elem.selectFirst("a.result__snippet, div.result__snippet")

            val title = titleElem?.text()?.trim() ?: ""
            val rawHref = titleElem?.attr("href")?.trim() ?: ""
            val snippet = snippetElem?.text()?.trim() ?: ""

            if (title.isNotEmpty() && rawHref.isNotEmpty()) {
                val cleanUrl = unwrapDuckDuckGoUrl(rawHref)
                if (cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) {
                    results.add(
                        WebSearchResult(
                            title = title,
                            url = cleanUrl,
                            snippet = snippet
                        )
                    )
                }
            }
        }

        return results
    }

    fun unwrapDuckDuckGoUrl(rawUrl: String): String {
        return try {
            val uddgMatch = Regex("[?&]uddg=([^&]+)").find(rawUrl)
            if (uddgMatch != null) {
                URLDecoder.decode(uddgMatch.groupValues[1], StandardCharsets.UTF_8.name())
            } else if (rawUrl.startsWith("//")) {
                "https:$rawUrl"
            } else {
                rawUrl
            }
        } catch (e: Exception) {
            rawUrl
        }
    }
}
