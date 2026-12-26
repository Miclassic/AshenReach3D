package com.ashen.ai

/**
 * Deterministic intent routing for explicit autonomous engineering requests.
 *
 * The chat model must not be able to silently downgrade an execution request
 * into a text-only response. Normal questions and one-off fixes stay in chat.
 */
object AutonomousIntentRouter {
    private val engineeringTarget = Regex(
        """(?iuU)\b(?:ashen|engine|код|репозитор[\p{L}\p{N}_]*|исходник[\p{L}\p{N}_]*|проект[\p{L}\p{N}_]*)\b"""
    )
    private val actionVerb = Regex(
        """(?iuU)\b(?:проведи|запусти|начни|выполни|сделай|выполнить|запустить|run|start|perform)\\b"""
    )
    private val diagnostic = Regex(
        """(?iuU)\b(?:полную\s+)?(?:автономную\s+)?(?:диагностик[\p{L}\p{N}_]*|провер[\p{L}\p{N}_]*|аудит[\p{L}\p{N}_]*|audit|diagnos(?:is|tics)|check(?:up)?)\b"""
    )
    private val autonomousAction = Regex(
        """(?iuU)\b(?:запусти|начни|оставь|поручи|продолжай|выполняй|run|start|keep)\\b"""
    )
    private val autonomousWork = Regex(
        """(?iuU)\b(?:автономн[\p{L}\p{N}_]*|самостоятельн[\p{L}\p{N}_]*|работать\s+несколько\s+часов|autonomous\s+(?:development|work)|work\s+for\s+hours)\b"""
    )

    fun shouldDispatch(prompt: String): Boolean {
        val text = prompt.trim()
        if (text.isEmpty()) return false
        val explicitDiagnostic = actionVerb.containsMatchIn(text) &&
            diagnostic.containsMatchIn(text) && engineeringTarget.containsMatchIn(text)
        val explicitAutonomousWork = autonomousAction.containsMatchIn(text) &&
            autonomousWork.containsMatchIn(text)
        return explicitDiagnostic || explicitAutonomousWork
    }
}
