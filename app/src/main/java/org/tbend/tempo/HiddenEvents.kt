package org.tbend.tempo

import java.text.Normalizer
import java.util.Locale

enum class HideScope { ONCE, SERIES, TITLE, WORDS }

/** The stored selector is independent of its display label and of the current date range. */
data class HideRule(val scope: HideScope, val calendarId: Long, val value: String, val label: String) {
    companion object {
        fun once(item: Item, label: String) = HideRule(HideScope.ONCE, item.calendarId, item.key, label)
        fun series(item: Item) = HideRule(HideScope.SERIES, item.calendarId,
            requireNotNull(item.seriesId).toString(), item.shownTitle)
        fun title(item: Item) = HideRule(HideScope.TITLE, item.calendarId, canonical(item.shownTitle), item.shownTitle)
        fun words(item: Item, input: String): HideRule? {
            val terms = tokens(input)
            if (terms.isEmpty()) return null
            return HideRule(HideScope.WORDS, item.calendarId, terms.sorted().joinToString(" "), input.trim())
        }
    }
}

private val spaces = Regex("\\s+")
private val words = Regex("[\\p{L}\\p{M}\\p{N}]+")
private fun canonical(s: String) = Normalizer.normalize(s, Normalizer.Form.NFKC)
    .trim().lowercase(Locale.ROOT).replace(spaces, " ")
private fun tokens(s: String) = words.findAll(canonical(s)).map { it.value }.toSet()

/** Keep dates and sequence numbers editable, but start with the stable words of a title. */
fun suggestedWords(title: String): String {
    val parts = words.findAll(title).map { it.value }.toList()
    return parts.filterNot { word -> word.all(Char::isDigit) }.ifEmpty { parts }.distinct().joinToString(" ")
}

class HiddenEvents(rules: Collection<HideRule>) {
    // The key of an occurrence includes Android's globally unique event ID and start time.
    private val once = rules.filter { it.scope == HideScope.ONCE }.map { it.value }.toSet()
    private val series = rules.filter { it.scope == HideScope.SERIES }.map { it.calendarId to it.value }.toSet()
    private val titles = rules.filter { it.scope == HideScope.TITLE }.map { it.calendarId to it.value }.toSet()
    private val wordSets = rules.filter { it.scope == HideScope.WORDS && it.value.isNotBlank() }
        .groupBy({ it.calendarId }, { it.value.split(' ') })

    /** Reviewing completed reminders still respects explicit hide rules. */
    fun isVisible(item: Item, showCompleted: Boolean = false): Boolean =
        !matches(item) && (showCompleted || !item.done)

    fun matches(item: Item): Boolean {
        if (item.key in once) return true
        if (item.seriesId != null && (item.calendarId to item.seriesId.toString()) in series) return true
        if (titles.isNotEmpty() && (item.calendarId to canonical(item.shownTitle)) in titles) return true
        val filters = wordSets[item.calendarId] ?: return false
        val terms = tokens(item.shownTitle)
        return filters.any { terms.containsAll(it) }
    }
}
