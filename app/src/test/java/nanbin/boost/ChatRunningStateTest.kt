package nanbin.boost

import nanbin.boost.ui.chat.runningAfterDurableEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v2.4.1: the stop button is shown only while a turn is running. */
class ChatRunningStateTest {
    @Test
    fun turnBoundariesDriveTheRunningFlag() {
        assertTrue(runningAfterDurableEvent(false, "turn.started"))
        assertFalse(runningAfterDurableEvent(true, "turn.ended"))
    }

    @Test
    fun otherDurableEventsKeepTheCurrentRunningFlag() {
        assertTrue(runningAfterDurableEvent(true, "message.user"))
        assertTrue(runningAfterDurableEvent(true, "assistant.message"))
        assertTrue(runningAfterDurableEvent(true, "tool.call"))
        assertTrue(runningAfterDurableEvent(true, "tool.result"))
        assertFalse(runningAfterDurableEvent(false, "message.user"))
        assertFalse(runningAfterDurableEvent(false, "assistant.message"))
    }
}
