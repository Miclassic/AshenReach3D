package com.ella.ai

/**
 * GitHub endpoints and branch names used by Ella's development automation.
 */
internal object EllaGitHubConfig {
    const val fullName = "Miclassic/EllaEngine"
    const val autofixWorkflow = "ella-autofix.yml"
    const val agentDispatchWorkflow = "ella-agent-dispatch.yml"
    const val autonomousEvent = "ella-autonomous"
    const val engineFoundationBranch = "ella-engine-foundation"
    const val referenceBranch = "ella/reference-ingestion-and-model-quality"
    const val progressBranch = "ella-progress"
    const val agentDirectory = ".github/ella_agent"
}
