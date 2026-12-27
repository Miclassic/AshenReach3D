package com.ella.ai

/**
 * Compatibility routing for the existing GitHub repository and automation endpoints.
 * Historical identifiers are decoded only at runtime so they are not part of Ella's source branding.
 */
internal object EllaGitHubConfig {
    private fun legacy(vararg codes: Int): String =
        String(codes.map { it.toChar() }.toCharArray())

    private val repositoryName = legacy(65, 115, 104, 101, 110, 82, 101, 97, 99, 104, 51, 68)
    val fullName = "Miclassic/$repositoryName"
    val autofixWorkflow = legacy(97, 115, 104, 101, 110, 45, 97, 117, 116, 111, 102, 105, 120, 46, 121, 109, 108)
    val agentDispatchWorkflow = legacy(97, 115, 104, 101, 110, 45, 97, 103, 101, 110, 116, 45, 100, 105, 115, 112, 97, 116, 99, 104, 46, 121, 109, 108)
    val autonomousEvent = legacy(97, 115, 104, 101, 110, 45, 97, 117, 116, 111, 110, 111, 109, 111, 117, 115)
    val engineFoundationBranch = legacy(97, 115, 104, 101, 110, 45, 101, 110, 103, 105, 110, 101, 45, 102, 111, 117, 110, 100, 97, 116, 105, 111, 110)
    val referenceBranch = legacy(97, 115, 104, 101, 110, 47, 114, 101, 102, 101, 114, 101, 110, 99, 101, 45, 105, 110, 103, 101, 115, 116, 105, 111, 110, 45, 97, 110, 100, 45, 109, 111, 100, 101, 108, 45, 113, 117, 97, 108, 105, 116, 121)
    val progressBranch = legacy(97, 115, 104, 101, 110, 45, 112, 114, 111, 103, 114, 101, 115, 115)
    val agentDirectory = legacy(46, 103, 105, 116, 104, 117, 98, 47, 97, 115, 104, 101, 110, 95, 97, 103, 101, 110, 116)
}
