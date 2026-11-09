package com.birkneo.Renai.data.web

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

class HtmlToMarkdownConverter {

    companion object {
        private val NOISE_TAGS = listOf(
            "script", "style", "noscript", "svg", "canvas", "iframe",
            "form", "input", "button", "nav", "footer", "header", "aside"
        )

        private val NOISE_CLASSES_AND_IDS = listOf(
            ".ad", ".ads", ".advertisement", ".sidebar", ".cookie",
            ".popup", ".banner", ".menu", ".nav", "#nav", "#menu",
            "#header", "#footer", ".social-share", ".newsletter",
            ".comments", "#comments", ".disclaimer"
        )
    }

    /**
     * Converts raw HTML into clean, structured Markdown suitable for on-device LLM context.
     * Enforces a token/character budget to prevent blowing up the LiteRT context window.
     */
    fun convert(html: String, baseUrl: String = "", maxTokens: Int = 800): String {
        if (html.isBlank()) return ""

        val document = Jsoup.parse(html, baseUrl)
        cleanDocument(document)

        val mainElement = findMainContentElement(document)
        val markdownBuilder = StringBuilder()
        
        convertNodeToMarkdown(mainElement, markdownBuilder)

        val rawMarkdown = markdownBuilder.toString()
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()

        return enforceTokenBudget(rawMarkdown, maxTokens)
    }

    /**
     * Strips noise tags, ads, and navigation menus from the Jsoup document.
     */
    private fun cleanDocument(doc: Document) {
        for (tag in NOISE_TAGS) {
            doc.select(tag).remove()
        }
        for (selector in NOISE_CLASSES_AND_IDS) {
            doc.select(selector).remove()
        }
    }

    /**
     * Finds the primary article/body container in the document.
     */
    private fun findMainContentElement(doc: Document): Element {
        val candidates = listOf(
            "article",
            "main",
            "[role=main]",
            ".post-content",
            ".article-content",
            ".entry-content",
            ".content",
            "#content"
        )

        for (selector in candidates) {
            val candidate = doc.selectFirst(selector)
            if (candidate != null && candidate.text().length > 150) {
                return candidate
            }
        }

        return doc.body()
    }

    /**
     * Recursive converter that traverses DOM elements into Markdown syntax.
     */
    private fun convertNodeToMarkdown(node: Node, builder: StringBuilder) {
        when (node) {
            is TextNode -> {
                val text = node.text()
                if (text.isNotBlank()) {
                    builder.append(text)
                } else if (text.isNotEmpty() && builder.isNotEmpty() && !builder.endsWith(" ") && !builder.endsWith("\n")) {
                    builder.append(" ")
                }
            }
            is Element -> {
                val tag = node.normalName()
                when (tag) {
                    "h1" -> renderHeading(node, 1, builder)
                    "h2" -> renderHeading(node, 2, builder)
                    "h3" -> renderHeading(node, 3, builder)
                    "h4" -> renderHeading(node, 4, builder)
                    "h5" -> renderHeading(node, 5, builder)
                    "h6" -> renderHeading(node, 6, builder)
                    "p" -> {
                        builder.append("\n\n")
                        convertChildren(node, builder)
                        builder.append("\n\n")
                    }
                    "br" -> builder.append("\n")
                    "hr" -> builder.append("\n\n---\n\n")
                    "strong", "b" -> {
                        builder.append("**")
                        convertChildren(node, builder)
                        builder.append("**")
                    }
                    "em", "i" -> {
                        builder.append("*")
                        convertChildren(node, builder)
                        builder.append("*")
                    }
                    "code" -> {
                        if (node.parent()?.normalName() != "pre") {
                            builder.append("`")
                            convertChildren(node, builder)
                            builder.append("`")
                        } else {
                            convertChildren(node, builder)
                        }
                    }
                    "pre" -> {
                        builder.append("\n\n```\n")
                        builder.append(node.wholeText().trim())
                        builder.append("\n```\n\n")
                    }
                    "blockquote" -> {
                        builder.append("\n\n> ")
                        val inner = StringBuilder()
                        convertChildren(node, inner)
                        builder.append(inner.toString().trim().replace("\n", "\n> "))
                        builder.append("\n\n")
                    }
                    "ul", "ol" -> {
                        builder.append("\n")
                        convertChildren(node, builder)
                        builder.append("\n")
                    }
                    "li" -> {
                        builder.append("\n- ")
                        convertChildren(node, builder)
                    }
                    "a" -> {
                        val href = node.absUrl("href").ifEmpty { node.attr("href") }
                        val linkText = StringBuilder()
                        convertChildren(node, linkText)
                        val text = linkText.toString().trim()
                        if (text.isNotEmpty() && href.isNotBlank() && (href.startsWith("http://") || href.startsWith("https://"))) {
                            builder.append("[$text]($href)")
                        } else {
                            builder.append(text)
                        }
                    }
                    else -> {
                        convertChildren(node, builder)
                    }
                }
            }
        }
    }

    private fun renderHeading(element: Element, level: Int, builder: StringBuilder) {
        builder.append("\n\n").append("#".repeat(level)).append(" ")
        convertChildren(element, builder)
        builder.append("\n\n")
    }

    private fun convertChildren(element: Element, builder: StringBuilder) {
        for (child in element.childNodes()) {
            convertNodeToMarkdown(child, builder)
        }
    }

    /**
     * Enforces token context budget (roughly ~3.2 characters per token)
     * and trims cleanly to the nearest paragraph/sentence boundary.
     */
    fun enforceTokenBudget(text: String, maxTokens: Int): String {
        val maxChars = (maxTokens * 3.2).toInt().coerceAtLeast(400)
        if (text.length <= maxChars) {
            return text
        }

        val truncatedSub = text.substring(0, maxChars)
        val lastParagraph = truncatedSub.lastIndexOf("\n\n")
        val lastPeriod = truncatedSub.lastIndexOf(". ")

        val cutIndex = when {
            lastParagraph > maxChars / 2 -> lastParagraph
            lastPeriod > maxChars / 2 -> lastPeriod + 1
            else -> maxChars
        }

        return truncatedSub.substring(0, cutIndex).trim() + "\n\n[...Content truncated to fit context budget...]"
    }
}
