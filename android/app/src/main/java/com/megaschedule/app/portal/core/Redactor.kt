package com.megaschedule.app.portal.core

import org.jsoup.Jsoup
import org.jsoup.nodes.Attribute
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Produces a redacted copy of an unrecognised portal page for debugging:
 * keeps tag/class structure and known structural labels, masks all other text
 * (names, roll numbers, marks → x/0), strips scripts, tokens and input values.
 */
object SampleRedactor {
    private val KEEP_TEXTS = setOf(
        "topic", "status", "start time", "end time", "present", "absent", "late",
        "title", "obtained marks", "total marks", "date time",
        "quizzes", "assignments", "lab assignments", "midterm marks", "lab midterm marks", "final marks",
        "no final marks are available.", "no assignments yet", "no quizzes available.",
    )
    private val KEEP_FRAGMENTS = listOf("no assignments yet", "no final marks", "no quizzes")

    fun redact(html: String): String {
        val doc = Jsoup.parse(html)
        doc.select("script, noscript").remove()
        doc.select("input").forEach { it.removeAttr("value") }
        doc.select("meta").forEach { it.removeAttr("content") }
        doc.body()?.let { scrub(it) }
        return doc.outerHtml()
    }

    private fun scrub(node: Node) {
        for (child in node.childNodes().toList()) {
            when (child) {
                is TextNode -> {
                    val t = clean(child.wholeText)
                    if (t.isNotEmpty() && !isStructural(t)) {
                        child.text(mask(t))
                    }
                }
                is Element -> {
                    for (attr in child.attributes().asList().toList()) {
                        sanitizeAttribute(child, attr)
                    }
                    scrub(child)
                }
            }
        }
    }

    private fun sanitizeAttribute(el: Element, attr: Attribute) {
        val key = attr.key.lowercase()
        when {
            // Keep the handler name/shape for diagnostics, but mask its contents (no tokens/data).
            key.startsWith("on") -> el.attr(attr.key, mask(clean(attr.value)))
            key == "value" -> el.attr(attr.key, "")
            key == "src" || key == "srcset" || key == "action" || key == "formaction" -> el.attr(attr.key, mask(clean(attr.value)))
            key == "href" -> el.attr(attr.key, stripQuery(attr.value))
            key == "title" || key == "placeholder" || key == "alt" || key == "aria-label" -> {
                val v = clean(attr.value)
                if (v.isNotEmpty() && !isStructural(v)) el.attr(attr.key, mask(v))
            }
            else -> Unit // class, id, data-*, role, colspan, etc. are structure, not personal content
        }
    }

    private fun stripQuery(href: String): String {
        val v = href.substringBefore('#')
        return if (v.startsWith("javascript:", ignoreCase = true)) "" else v.substringBefore('?')
    }

    private fun clean(s: String): String = s.trim()

    private fun isStructural(text: String): Boolean {
        val l = text.lowercase()
        if (l in KEEP_TEXTS) return true
        return KEEP_FRAGMENTS.any { l.contains(it) }
    }

    private fun mask(text: String): String = buildString(text.length) {
        for (ch in text) {
            append(
                when {
                    ch in '0'..'9' -> '0'
                    ch in 'a'..'z' || ch in 'A'..'Z' -> 'x'
                    else -> ch
                },
            )
        }
    }
}
