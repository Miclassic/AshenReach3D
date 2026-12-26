package com.ashen.ai

/**
 * Maps GitHub's authoritative workflow-run status/conclusion to a terminal UI state.
 * Job completion alone is not sufficient: the workflow run itself must be completed.
 */
object AutonomousWorkflowStatus {
    fun terminalState(status: String, conclusion: String): String? {
        if (!status.equals("completed", ignoreCase = true)) return null
        return when (conclusion.lowercase()) {
            "success" -> "DONE"
            "cancelled" -> "CANCELLED"
            else -> "FAILED"
        }
    }

    fun isSuccessful(status: String, conclusion: String): Boolean =
        terminalState(status, conclusion) == "DONE"
}
