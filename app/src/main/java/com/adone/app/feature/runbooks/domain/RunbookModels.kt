package com.adone.app.feature.runbooks.domain

/** One step of a checklist. [command] is text to copy into a terminal; it is never run by the app. */
data class Step(val id: String, val text: String, val note: String = "", val command: String = "")

/** A reusable step-by-step checklist. */
data class Runbook(
    val id: String,
    val title: String,
    val description: String = "",
    val tag: String = "",
    val steps: List<Step> = emptyList(),
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

/** A step as it was when the run started; [doneAt] is the moment it was ticked (0 = not done). */
data class RunStep(val text: String, val note: String = "", val command: String = "", val doneAt: Long = 0)

/**
 * One time a runbook was worked through. The steps are a copy, so editing or deleting the runbook later
 * does not change the history. [finishedAt] is 0 while the run is in progress.
 */
data class Run(
    val id: String,
    val runbookId: String,
    val title: String,
    val steps: List<RunStep> = emptyList(),
    val note: String = "",
    val startedAt: Long = 0,
    val finishedAt: Long = 0,
)

data class RunbooksData(val runbooks: List<Runbook> = emptyList(), val runs: List<Run> = emptyList())

data class TemplateStep(val text: String, val note: String = "", val command: String = "")

/** A starter runbook shipped with the app. */
data class RunbookTemplate(val key: String, val title: String, val description: String, val tag: String, val steps: List<TemplateStep>)
