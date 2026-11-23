package com.adone.app.feature.runbooks.domain

/** Limits and every operation on runbooks and runs. Pure: no Android, no clock, no storage. */
object RunbookRules {
    const val MAX_RUNBOOKS = 200
    const val MAX_STEPS = 60
    /** The newest runs are kept; older finished ones are dropped. */
    const val MAX_RUNS = 300
    const val MAX_TITLE = 100
    const val MAX_DESCRIPTION = 500
    const val MAX_TAG = 30
    const val MAX_STEP = 300
    const val MAX_NOTE = 1000
    const val MAX_COMMAND = 2000

    /** Removes control characters (keeps line breaks when [multiline]) and cuts to [max]. */
    fun clean(value: String, max: Int, multiline: Boolean = false): String =
        value.filter { c -> c >= ' ' && c != '\u007F' || (multiline && c == '\n') }.trim().take(max)

    fun titleError(title: String): String? = when {
        title.isBlank() -> "Give the runbook a title"
        title.trim().length > MAX_TITLE -> "Use at most $MAX_TITLE characters"
        else -> null
    }

    fun stepError(text: String): String? = when {
        text.isBlank() -> "Say what to do in this step"
        text.trim().length > MAX_STEP -> "Use at most $MAX_STEP characters"
        else -> null
    }

    fun step(id: String, text: String, note: String, command: String) =
        Step(id, clean(text, MAX_STEP), clean(note, MAX_NOTE, multiline = true), clean(command, MAX_COMMAND, multiline = true))

    // ---- Editing ----

    /** The list with the item at [from] moved to position [to]. An index outside the list changes nothing. */
    fun <T> move(list: List<T>, from: Int, to: Int): List<T> {
        if (from !in list.indices || to !in list.indices || from == to) return list
        val out = list.toMutableList()
        out.add(to, out.removeAt(from))
        return out
    }

    /** "Launch", then "Launch (copy)", "Launch (copy 2)"…: a title none of [taken] has. */
    fun copyTitle(title: String, taken: Collection<String>): String {
        val base = title.trim().replace(Regex("""\s*\(copy( \d+)?\)$"""), "").ifEmpty { "Runbook" }
        val used = taken.map { it.trim().lowercase() }.toSet()
        var n = 1
        while (n < 1000) {
            val suffix = if (n == 1) " (copy)" else " (copy $n)"
            val candidate = base.take(MAX_TITLE - suffix.length) + suffix
            if (candidate.lowercase() !in used) return candidate
            n++
        }
        return base.take(MAX_TITLE)
    }

    /** A separate copy: new id, new step ids, a title that says it is a copy. */
    fun duplicate(source: Runbook, taken: Collection<String>, now: Long, newId: () -> String): Runbook =
        source.copy(id = newId(), title = copyTitle(source.title, taken), steps = source.steps.take(MAX_STEPS).map { it.copy(id = newId()) }, createdAt = now, updatedAt = now)

    fun fromTemplate(t: RunbookTemplate, taken: Collection<String>, now: Long, newId: () -> String): Runbook {
        val used = taken.map { it.trim().lowercase() }.toSet()
        return Runbook(
            id = newId(), title = if (t.title.lowercase() in used) copyTitle(t.title, taken) else clean(t.title, MAX_TITLE),
            description = clean(t.description, MAX_DESCRIPTION, multiline = true), tag = clean(t.tag, MAX_TAG),
            steps = t.steps.take(MAX_STEPS).map { step(newId(), it.text, it.note, it.command) }, createdAt = now, updatedAt = now,
        )
    }

    // ---- Runs ----

    fun startRun(book: Runbook, now: Long, id: String): Run =
        Run(id = id, runbookId = book.id, title = book.title, steps = book.steps.take(MAX_STEPS).map { RunStep(it.text, it.note, it.command) }, startedAt = now)

    /** Ticks the step at [index] with the time [now], or clears the tick. A finished run and a wrong index change nothing. */
    fun toggle(run: Run, index: Int, now: Long): Run {
        if (run.finishedAt > 0 || index !in run.steps.indices) return run
        return run.copy(steps = run.steps.mapIndexed { i, s -> if (i != index) s else s.copy(doneAt = if (s.doneAt > 0) 0 else now.coerceAtLeast(1)) })
    }

    fun doneCount(run: Run): Int = run.steps.count { it.doneAt > 0 }

    /** 0..1; a run without steps counts as complete. */
    fun progress(run: Run): Float = if (run.steps.isEmpty()) 1f else doneCount(run).toFloat() / run.steps.size

    fun isComplete(run: Run): Boolean = run.steps.all { it.doneAt > 0 }

    fun finish(run: Run, now: Long): Run = if (run.finishedAt > 0) run else run.copy(finishedAt = now.coerceAtLeast(1))

    fun reopen(run: Run): Run = run.copy(finishedAt = 0)

    /** "3 of 8 done", "All 8 done". */
    fun progressText(run: Run): String {
        val done = doneCount(run)
        return when {
            run.steps.isEmpty() -> "No steps"
            done == run.steps.size -> "All ${run.steps.size} done"
            else -> "$done of ${run.steps.size} done"
        }
    }

    /** [runs] with [run] added, newest first, cut to [MAX_RUNS]: runs still in progress are kept before finished ones. */
    fun withRun(runs: List<Run>, run: Run): List<Run> {
        val all = (listOf(run) + runs.filter { it.id != run.id }).sortedByDescending { it.startedAt }
        if (all.size <= MAX_RUNS) return all
        val keep = (all.filter { it.finishedAt == 0L } + all.filter { it.finishedAt != 0L }).take(MAX_RUNS).map { it.id }.toSet()
        return all.filter { it.id in keep }
    }

    // ---- Text to share ----

    private fun StringBuilder.stepBody(note: String, command: String) {
        if (note.isNotBlank()) note.lines().forEach { append("     ").append(it).append('\n') }
        if (command.isNotBlank()) command.lines().forEach { append("     $ ").append(it).append('\n') }
    }

    fun shareText(book: Runbook): String {
        val sb = StringBuilder()
        sb.append(book.title).append('\n')
        if (book.tag.isNotBlank()) sb.append("Tag: ").append(book.tag).append('\n')
        if (book.description.isNotBlank()) sb.append(book.description).append('\n')
        sb.append('\n')
        book.steps.forEachIndexed { i, s ->
            sb.append(i + 1).append(". ").append(s.text).append('\n')
            sb.stepBody(s.note, s.command)
        }
        return sb.toString()
    }

    /** A run as text. [time] turns epoch millis into the text to show (local date and time). */
    fun shareText(run: Run, time: (Long) -> String): String {
        val sb = StringBuilder()
        sb.append(run.title).append('\n')
        sb.append("Started: ").append(time(run.startedAt)).append('\n')
        sb.append(if (run.finishedAt > 0) "Finished: " + time(run.finishedAt) else "In progress").append('\n')
        sb.append(progressText(run)).append("\n\n")
        run.steps.forEachIndexed { i, s ->
            sb.append(if (s.doneAt > 0) "[x] " else "[ ] ").append(i + 1).append(". ").append(s.text)
            if (s.doneAt > 0) sb.append("  (").append(time(s.doneAt)).append(')')
            sb.append('\n')
            sb.stepBody(s.note, s.command)
        }
        if (run.note.isNotBlank()) sb.append("\nNotes\n").append(run.note).append('\n')
        return sb.toString()
    }

    // ---- Search ----

    /** True when [query] is empty or appears in the title, description, tag or any step. Case does not matter. */
    fun matches(book: Runbook, query: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        return book.title.lowercase().contains(q) || book.description.lowercase().contains(q) || book.tag.lowercase().contains(q) ||
            book.steps.any { it.text.lowercase().contains(q) || it.note.lowercase().contains(q) || it.command.lowercase().contains(q) }
    }

    fun search(books: List<Runbook>, query: String, limit: Int): List<Runbook> =
        if (query.isBlank() || limit <= 0) emptyList() else books.filter { matches(it, query) }.sortedByDescending { it.updatedAt }.take(limit)
}
