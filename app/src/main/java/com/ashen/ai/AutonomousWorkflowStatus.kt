package com.ashen.ai

/** Maps GitHub's authoritative workflow status/conclusion to a terminal UI state. */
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
