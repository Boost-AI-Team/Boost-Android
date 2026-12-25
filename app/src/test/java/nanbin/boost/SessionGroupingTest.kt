package nanbin.boost

import nanbin.boost.protocol.SessionSummary
import nanbin.boost.ui.sessions.groupSessions
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionGroupingTest {
    @Test
    fun groupsByProjectAndKeepsOrderWithinEachProject() {
        val sessions = listOf(
            SessionSummary(sessionId = "a1", title = "A1", projectId = "ws_a", projectLabel = "Alpha", workspaceLabel = "alpha"),
            SessionSummary(sessionId = "b1", title = "B1", projectId = "ws_b", projectLabel = "Beta", workspaceLabel = "beta"),
            SessionSummary(sessionId = "a2", title = "A2", projectId = "ws_a", projectLabel = "Alpha", workspaceLabel = "alpha"),
            SessionSummary(sessionId = "u1", title = "Loose", projectId = "unfiled", projectLabel = "未分组"),
        )
        val groups = groupSessions(sessions)
        assertEquals(listOf("ws_a", "ws_b", "unfiled"), groups.map { it.projectId })
        assertEquals(listOf("Alpha", "Beta", "未分组"), groups.map { it.label })
        assertEquals(listOf("a1", "a2"), groups.first().sessions.map { it.sessionId })
    }

    @Test
    fun duplicateLabelsStayAsSeparateProjects() {
        val groups = groupSessions(
            listOf(
                SessionSummary(sessionId = "s1", projectId = "ws_1111aaaa", projectLabel = "Nanbin"),
                SessionSummary(sessionId = "s2", projectId = "ws_2222bbbb", projectLabel = "Nanbin"),
            ),
        )
        assertEquals(2, groups.size)
        assertEquals(2, groups.map { it.label }.toSet().size)
        assertEquals("Nanbin · aaaa", groups[0].label)
        assertEquals("Nanbin · bbbb", groups[1].label)
    }
}
