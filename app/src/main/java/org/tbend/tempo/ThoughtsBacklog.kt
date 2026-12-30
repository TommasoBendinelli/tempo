package org.tbend.tempo

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import java.time.LocalDate

/** A Backlog item read from Thoughts (`content://org.tbend.thoughts.backlog/items`). */
data class BacklogItem(
    val id: String,
    val title: String,
    val subtitle: String,
    /** Its whole text: the title, notes and subgoals. */
    val contents: String = title,
) {
    val steps: List<Step> get() = Steps.ofTodo(contents)
    val note: String get() = Steps.noteOfTodo(contents)
}

/** Reads Thoughts' visible Backlog to-dos so Tempo's Reminders tab can display them too, and writes their subgoals. */
object ThoughtsBacklog {
    const val AUTHORITY = "org.tbend.thoughts.backlog"
    val URI: Uri = Uri.parse("content://$AUTHORITY/items")

    fun load(context: Context): List<BacklogItem> {
        if (context.packageManager.resolveContentProvider(AUTHORITY, 0) == null) return emptyList()
        val today = LocalDate.now()
        return runCatching {
            context.contentResolver.query(URI, null, null, null, null)?.use { c ->
                val id = c.getColumnIndexOrThrow("id")
                val title = c.getColumnIndexOrThrow("title")
                val contents = c.getColumnIndex("contents")
                val checkWhere = c.getColumnIndexOrThrow("check_where")
                val date = c.getColumnIndexOrThrow("calendar_date")
                val time = c.getColumnIndexOrThrow("calendar_time")
                buildList {
                    while (c.moveToNext()) {
                        val itemId = c.getString(id).orEmpty()
                        val itemTitle = c.getString(title).orEmpty().trim()
                        if (itemTitle.isEmpty()) continue
                        val where = c.getString(checkWhere).orEmpty().trim()
                        val calDate = c.getString(date).orEmpty().trim()
                        val calTime = c.getString(time).orEmpty().trim()
                        val datePart = calDate.takeIf(String::isNotEmpty)?.let {
                            runCatching { Days.date(LocalDate.parse(it), today) }.getOrDefault(it)
                        }
                        val sub = listOfNotNull(
                            datePart?.let { if (calTime.isNotEmpty()) "$it, ${calTime.take(5)}" else it },
                            where.takeIf(String::isNotEmpty),
                        ).joinToString(" · ")
                        add(BacklogItem(itemId, itemTitle, sub, (if (contents < 0) null else c.getString(contents)) ?: itemTitle))
                    }
                }
            }.orEmpty()
        }.getOrDefault(emptyList())
    }

    /** Writes the subgoals into the to-do's text as it is now; Thoughts refuses when it changes at the same moment. */
    fun setSteps(context: Context, id: String, steps: List<Step>) {
        repeat(2) {
            val now = load(context).firstOrNull { it.id == id } ?: error("The to-do is gone from Thoughts")
            val next = Steps.withTodo(now.contents, steps)
            if (next.trim() == now.contents.trim()) return
            val values = ContentValues().apply { put("contents", next); put("expected_contents", now.contents) }
            val rows = try { context.contentResolver.update(Uri.withAppendedPath(URI, Uri.encode(id)), values, null, null) }
                catch (_: UnsupportedOperationException) { error("Update Thoughts first") }
            if (rows > 0) return
        }
        error("The to-do changed in Thoughts. Open it again.")
    }
}
