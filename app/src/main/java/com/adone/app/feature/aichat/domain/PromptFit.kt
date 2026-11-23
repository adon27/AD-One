package com.adone.app.feature.aichat.domain

/**
 * Keeps a chat inside the model's context window: the oldest turns are left out until the prompt plus room for
 * the answer fits. The system prompt and the newest user message are always kept. Returns null when even
 * those do not fit (the message is too long for this model).
 */
object PromptFit {
    fun fit(
        system: String,
        history: List<WireMessage>,
        thinking: Boolean,
        tokens: ApertusTokens,
        contextTokens: Int,
        answerTokens: Int,
        count: (String) -> Int,
    ): String? {
        if (history.isEmpty()) return null
        val budget = contextTokens - answerTokens - 8
        if (budget <= 0) return null
        var start = 0
        while (start < history.size) {
            // Never start the kept part with an assistant turn.
            while (start < history.size - 1 && history[start].role != "user") start++
            val prompt = ApertusPrompt.format(system, history.subList(start, history.size), thinking, tokens)
            if (count(prompt) <= budget) return prompt
            if (start == history.size - 1) return null
            start++
        }
        return null
    }

    /** Answer length that still fits once the prompt is known (at least 16 tokens). */
    fun answerBudget(contextTokens: Int, promptTokens: Int, wanted: Int): Int =
        minOf(wanted, contextTokens - promptTokens - 8).coerceAtLeast(16)
}
