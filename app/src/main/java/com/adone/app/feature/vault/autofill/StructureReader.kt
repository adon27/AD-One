package com.adone.app.feature.vault.autofill

import android.app.assist.AssistStructure
import android.view.View
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue

/** The text fields of one screen: [nodes] for detection, and per `FieldNode.token` the Android id and (for a save) value. */
internal class ParsedStructure(val nodes: List<FieldNode>, val ids: List<AutofillId>, val values: List<AutofillValue?>) {
    fun idOf(node: FieldNode?): AutofillId? = node?.let { ids.getOrNull(it.token) }

    /** Text typed into [node], or "" - only available when the structure was read with values. */
    fun textOf(node: FieldNode?): String {
        val v = node?.let { values.getOrNull(it.token) } ?: return ""
        return if (v.isText) v.textValue.toString() else ""
    }
}

/** Converts Android's view tree into [FieldNode]s. Reads structure only: field contents are never looked at unless [read] is asked to keep them for a save. */
internal object StructureReader {
    // Bounds against a hostile or enormous screen: the walk is iterative (no recursion to overflow) and stops here.
    private const val MAX_VIEWS = 6000
    private const val MAX_FIELDS = 200
    private const val MAX_TEXT = 200
    private const val MAX_ATTRS = 40

    private class Frame(val node: AssistStructure.ViewNode, val domain: String, val scheme: String)

    fun read(structure: AssistStructure, keepValues: Boolean): ParsedStructure {
        val nodes = ArrayList<FieldNode>()
        val ids = ArrayList<AutofillId>()
        val values = ArrayList<AutofillValue?>()
        val stack = ArrayDeque<Frame>()
        for (w in structure.windowNodeCount - 1 downTo 0) {
            structure.getWindowNodeAt(w)?.rootViewNode?.let { stack.addLast(Frame(it, "", "")) }
        }
        var visited = 0
        while (stack.isNotEmpty() && visited < MAX_VIEWS && nodes.size < MAX_FIELDS) {
            visited++
            val frame = stack.removeLast()
            val n = frame.node
            if (n.visibility != View.VISIBLE) continue // an invisible view hides everything inside it
            // A web page and each frame inside it report their own address; fields inherit the nearest one above.
            val own = n.webDomain
            val domain = if (own.isNullOrBlank()) frame.domain else own.trim().take(MAX_TEXT)
            val scheme = if (own.isNullOrBlank()) frame.scheme else n.webScheme.orEmpty().trim().take(16)

            val id = n.autofillId
            if (id != null && n.autofillType == View.AUTOFILL_TYPE_TEXT) {
                val html = n.htmlInfo
                val attrs = HashMap<String, String>()
                html?.attributes?.let { list ->
                    for (pair in list) {
                        if (attrs.size >= MAX_ATTRS) break
                        val name = pair?.first ?: continue
                        attrs[name.lowercase().take(40)] = (pair.second ?: "").take(MAX_TEXT)
                    }
                }
                nodes += FieldNode(
                    token = ids.size,
                    hints = n.autofillHints?.filterNotNull()?.take(10)?.map { it.take(60) } ?: emptyList(),
                    htmlTag = html?.tag.orEmpty().take(20),
                    htmlAttrs = attrs,
                    inputType = n.inputType,
                    idEntry = n.idEntry.orEmpty().take(MAX_TEXT),
                    hintText = n.hint.orEmpty().take(MAX_TEXT),
                    isFocused = n.isFocused,
                    webDomain = domain,
                    webScheme = scheme,
                )
                ids += id
                values += if (keepValues) n.autofillValue else null
            }
            // Pushed last-to-first so children come off the stack in reading order.
            for (c in n.childCount - 1 downTo 0) n.getChildAt(c)?.let { stack.addLast(Frame(it, domain, scheme)) }
        }
        return ParsedStructure(nodes, ids, values)
    }
}
