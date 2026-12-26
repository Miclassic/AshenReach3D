package com.ashen.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutonomousWorkflowStatusTest {
    @Test fun runningWorkflowIsNeverTerminal() {
        assertNull(AutonomousWorkflowStatus.terminalState("in_progress", ""))
        assertNull(AutonomousWorkflowStatus.terminalState("queued", ""))
    }

    @Test fun successRequiresCompletedRunAndSuccessConclusion() {
        assertEquals("DONE", AutonomousWorkflowStatus.terminalState("completed", "success"))
        assertTrue(AutonomousWorkflowStatus.isSuccessful("completed", "success"))
        assertFalse(AutonomousWorkflowStatus.isSuccessful("in_progress", "success"))
        assertFalse(AutonomousWorkflowStatus.isSuccessful("completed", "failure"))
    }

    @Test fun cancellationIsDistinctFromFailure() {
        assertEquals("CANCELLED", AutonomousWorkflowStatus.terminalState("completed", "cancelled"))
        assertEquals("FAILED", AutonomousWorkflowStatus.terminalState("completed", "timed_out"))
        assertEquals("FAILED", AutonomousWorkflowStatus.terminalState("completed", "action_required"))
    }

    @Test fun unknownCompletedConclusionFailsSafely() {
        assertEquals("FAILED", AutonomousWorkflowStatus.terminalState("completed", ""))
    }
}
