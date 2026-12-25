package nanbin.boost.ui.sessions

import nanbin.boost.protocol.SessionSummary

/** One project section on the session list page. */
data class SessionGroup(
    val projectId: String,
    val label: String,
    val sessions: List<SessionSummary>,
)

/**
 * Groups the server's updatedAt-desc list by its DSH project metadata while
 * keeping the relative session order inside every project. Old servers (no
 * projectId) fall back to workspaceLabel and finally to "未分组".
 */
fun groupSessions(sessions: List<SessionSummary>): List<SessionGroup> {
    val grouped = LinkedHashMap<String, MutableList<SessionSummary>>()
    for (session in sessions) {
        val projectId = session.projectId?.takeIf { it.isNotBlank() }
            ?: session.workspaceLabel?.takeIf { it.isNotBlank() }?.let { "label:" + it }
            ?: "unfiled"
        grouped.getOrPut(projectId) { mutableListOf() }.add(session)
    }
    val labels = grouped.mapValues { (_, items) ->
        items.firstOrNull()?.projectLabel?.takeIf { it.isNotBlank() }
            ?: items.firstOrNull()?.workspaceLabel?.takeIf { it.isNotBlank() }
            ?: "未分组"
    }
    val labelCounts = labels.values.groupingBy { it }.eachCount()
    return grouped.map { (projectId, items) ->
        val base = labels.getValue(projectId)
        // Different DSH workspaces may share a title; keep them distinct.
        val uniqueLabel = if ((labelCounts[base] ?: 0) > 1 && projectId != "unfiled") {
            base + " · " + projectId.takeLast(4)
        } else base
        SessionGroup(projectId, uniqueLabel, items.toList())
    }
}
