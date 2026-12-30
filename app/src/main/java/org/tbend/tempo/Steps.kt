package org.tbend.tempo

/** One subgoal of a reminder or a to-do. */
data class Step(val text: String, val done: Boolean = false)

/**
 * Subgoals (user, 28 Dec 2026: "add subgoals for these that need to be accomplished, also for the reminders"): one line
 * each, `☐ Buy glue` or `☑ Buy glue`, in the entry's description or the to-do's text in Thoughts, so that they sync like
 * any text and read well in Google Calendar and in Thoughts. `- [ ] …`, as an agent may write it, counts too.
 * The times of a repeating reminder share the list but not the ticks: those are for the time in [FOR], and every other
 * time starts with none.
 */
object Steps {
    const val FOR = "Subgoals ticked for:"
    private val LINE = Regex("""\s*(?:([☐☑])|[-*] \[([ xX])])\s*(\S.*?)\s*""")

    fun isLine(line: String): Boolean = LINE.matches(line) || line.trim().startsWith(FOR)

    private fun parse(line: String): Step? =
        LINE.matchEntire(line)?.let { Step(it.groupValues[3], it.groupValues[1] == "☑" || it.groupValues[2].equals("x", true)) }

    /** The subgoals in [text]; for a repeating entry as they are at [begin]. */
    fun of(text: String?, begin: Long? = null): List<Step> {
        val lines = text.orEmpty().lines()
        val steps = lines.mapNotNull(::parse)
        if (begin == null) return steps
        val time = lines.firstOrNull { it.trim().startsWith(FOR) }?.trim()?.removePrefix(FOR)?.trim()?.toLongOrNull()
        return if (time == begin) steps else steps.map { it.copy(done = false) }
    }

    /** [text] with [steps] where the old ones were, or at its end; for a repeating entry ticked at [begin]. */
    fun with(text: String?, steps: List<Step>, begin: Long? = null): String {
        val lines = text.orEmpty().lines()
        val block = steps.mapNotNull { step -> clean(step.text)?.let { (if (step.done) "☑ " else "☐ ") + it } } +
            listOfNotNull(begin?.takeIf { steps.any(Step::done) }?.let { "$FOR $it" })
        val at = lines.indexOfFirst(::isLine)
        if (at < 0) return if (block.isEmpty()) text.orEmpty() else (listOf(text.orEmpty().trimEnd()).filter(String::isNotEmpty) + block).joinToString("\n")
        return (lines.take(at) + block + lines.drop(at).filterNot(::isLine)).joinToString("\n").trimEnd()
    }

    /** One line without a box of its own; null when nothing is left. */
    fun clean(text: String): String? = text.replace(Regex("\\s+"), " ").trim().let { parse(it)?.text ?: it }
        .takeIf { it.isNotEmpty() && it !in setOf("☐", "☑") }

    /** "1 of 3 · next: Buy glue", under a title; null without subgoals. */
    fun label(steps: List<Step>): String? = when {
        steps.isEmpty() -> null
        steps.all(Step::done) -> if (steps.size == 1) "Subgoal done" else "All ${steps.size} subgoals done"
        else -> "${steps.count(Step::done)} of ${steps.size} · next: ${steps.first { !it.done }.text}"
    }

    /** A Thoughts to-do is a title (its first line) and what comes after: only there are subgoals. */
    fun ofTodo(contents: String): List<Step> = of(split(contents).second)
    fun withTodo(contents: String, steps: List<Step>): String = split(contents).let { (title, rest) ->
        with(rest, steps).trim('\n', '\r').let { if (it.isEmpty()) title else if (rest.startsWith("\n")) "$title\n\n$it" else "$title\n$it" }
    }
    fun noteOfTodo(contents: String): String = split(contents).second.lines().filterNot(::isLine).joinToString("\n").trim()

    private fun split(contents: String): Pair<String, String> {
        val text = contents.trimStart('\n', '\r', ' ')
        val end = text.indexOf('\n')
        return if (end < 0) text to "" else text.substring(0, end) to text.substring(end + 1)
    }
}
