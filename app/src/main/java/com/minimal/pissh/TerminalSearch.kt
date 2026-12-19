package com.minimal.pissh

import androidx.compose.ui.text.AnnotatedString

data class TerminalSearchMatch(
    val row: Int,
    val startCol: Int,
    val endColExclusive: Int
)

fun findSearchMatches(
    lines: List<AnnotatedString>,
    query: String,
    ignoreCase: Boolean = true
): List<TerminalSearchMatch> {
    if (query.isEmpty() || lines.isEmpty()) return emptyList()
    val matches = ArrayList<TerminalSearchMatch>()
    for (rowIdx in lines.indices) {
        val text = lines[rowIdx].text
        if (text.length < query.length) continue
        var startIndex = 0
        while (startIndex <= text.length - query.length) {
            val found = text.indexOf(query, startIndex = startIndex, ignoreCase = ignoreCase)
            if (found < 0) break
            val end = found + query.length
            matches.add(TerminalSearchMatch(row = rowIdx, startCol = found, endColExclusive = end))
            startIndex = end
        }
    }
    return matches
}

fun getSearchHighlightsForRow(
    matches: List<TerminalSearchMatch>,
    activeMatchIndex: Int,
    row: Int
): List<Pair<IntRange, Boolean>> {
    if (matches.isEmpty()) return emptyList()
    var result: MutableList<Pair<IntRange, Boolean>>? = null
    for (idx in matches.indices) {
        val m = matches[idx]
        if (m.row == row && m.endColExclusive > m.startCol) {
            if (result == null) result = ArrayList()
            result.add((m.startCol until m.endColExclusive) to (idx == activeMatchIndex))
        }
    }
    return result ?: emptyList()
}
