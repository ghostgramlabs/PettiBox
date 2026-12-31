package com.ghostgramlabs.pettibox.data.metadata

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.nodes.Document

/**
 * What a page says it is, from tags made for search engines. They don't
 * depend on the page's language: a recipe is "Recipe" everywhere.
 */
data class PageFacts(
    /** schema.org and Open Graph types, lowercase: "recipe", "video.movie", "genre:music". */
    val types: Set<String> = emptySet(),
    /** The page's own section, tags and keywords. */
    val topics: List<String> = emptyList(),
    /** Where the link ended up; short links hide the real site. */
    val finalUrl: String? = null
) {
    companion object {
        private const val MAX_TOPICS = 30

        fun from(doc: Document, finalUrl: String?): PageFacts {
            val types = LinkedHashSet<String>()
            fun addType(raw: String?) {
                raw?.substringAfterLast('/')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let(types::add)
            }
            val topics = ArrayList<String>()

            // Only what the page is about: its top-level items, not the
            // products and videos nested inside or listed next to them.
            fun read(node: Any?, depth: Int) {
                when (node) {
                    is JSONArray -> for (i in 0 until node.length()) read(node.opt(i), depth)
                    is JSONObject -> {
                        when (val t = node.opt("@type")) {
                            is JSONArray -> for (i in 0 until t.length()) addType(t.optString(i))
                            is String -> addType(t)
                        }
                        for (key in listOf("articleSection", "genre", "recipeCategory", "keywords")) {
                            when (val v = node.opt(key)) {
                                is JSONArray -> for (i in 0 until v.length()) topics += v.optString(i)
                                is String -> topics += v.split(',')
                            }
                        }
                        if (depth < 2) {
                            read(node.opt("@graph"), depth + 1)
                            read(node.opt("mainEntity"), depth + 1)
                        }
                    }
                }
            }
            doc.select("script[type=application/ld+json]").forEach { script ->
                runCatching { read(JSONTokener(script.data().trim()).nextValue(), 0) }
            }
            // The older way of saying the same thing; nested items don't count.
            doc.select("[itemscope][itemtype]:not([itemprop])").take(5).forEach { addType(it.attr("itemtype")) }
            addType(doc.select("meta[property=og:type]").attr("content"))

            // YouTube names a video's category here ("Music", "Education").
            doc.select("meta[itemprop=genre]").eachAttr("content").forEach { types += "genre:" + it.trim().lowercase() }
            topics += doc.select("meta[property=article:section], meta[property=article:tag]").eachAttr("content")
            // The last one: YouTube lists its own site-wide keywords before the video's.
            topics += doc.select("meta[name=keywords]").last()?.attr("content").orEmpty().split(',')

            return PageFacts(
                types = types,
                topics = topics.map { it.trim() }.filter { it.length in 2..60 }.distinct().take(MAX_TOPICS),
                finalUrl = finalUrl
            )
        }
    }
}
