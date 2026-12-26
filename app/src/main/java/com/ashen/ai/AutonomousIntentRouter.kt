package com.ashen.ai

/**
 * Deterministic intent routing for explicit autonomous engineering requests.
 *
 * A negative instruction about launching Actions/agents always wins over
 * diagnostic keywords. Ordinary AI/provider diagnostics stay in chat.
 */
object AutonomousIntentRouter {
    private val engineeringTarget = Regex(
        """(?iu)\\b(?:ashen|engine|код|репозитор[\\p{L}\\p{N}_]*|исходник[\\p{L}\\p{N}_]*|проект[\\p{L}\\p{N}_]*)\\b"""
    )
    private val actionVerb = Regex(
        """(?iu)\\b(?:проведи|запусти|начни|выполни|сделай|выполнить|запустить|run|start|perform)\\b"""
    )
    private val diagnostic = Regex(
        """(?iu)\\b(?:полную\\s+)?(?:автономную\\s+)?(?:диагностик[\\p{L}\\p{N}_]*|провер[\\p{L}\\p{N}_]*|аудит[\\p{L}\\p{N}_]*|audit|diagnos(?:is|tics)|check(?:up)?)\\b"""
    )
    private val autonomousAction = Regex(
        """(?iu)\\b(?:запусти|начни|оставь|поручи|продолжай|выполняй|run|start|keep)\\b"""
    )
    private val autonomousWork = Regex(
        """(?iu)\\b(?:автономн[\\p{L}\\p{N}_]*|самостоятельн[\\p{L}\\p{N}_]*|работать\\s+несколько\\s+часов|autonomous\\s+(?:development|work)|work\\s+for\\s+hours)\\b"""
    )
    private val explicitExecutionProhibition = Regex(
        """(?iu)\\b(?:не\\s+(?:запускай|запускать|запускайте|используй|использовать|вызывай|вызывать)|без\\s+(?:запуска|использования|вызова)|do\\s+not\\s+(?:run|launch|dispatch|start|invoke)|don't\\s+(?:run|launch|dispatch|start|invoke)|never\\s+(?:run|launch|dispatch|start|invoke))\\b.{0,100}\\b(?:github\\s+actions?|workflow|автономн[\\p{L}\\p{N}_]*\\s+агент|автономн[\\p{L}\\p{N}_]*\\s+режим)\\b|\\b(?:github\\s+actions?|workflow|автономн[\\p{L}\\p{N}_]*\\s+агент|автономн[\\p{L}\\p{N}_]*\\s+режим)\\b.{0,100}\\b(?:не\\s+запускай|не\\s+запускать|без\\s+запуска|do\\s+not\\s+run|don't\\s+run)\\b"""
    )

    fun shouldDispatch(prompt: String): Boolean {
        val text = prompt.trim()
        if (text.isEmpty()) return false
        if (explicitExecutionProhibition.containsMatchIn(text)) return false

        val explicitDiagnostic = actionVerb.containsMatchIn(text) &&
            diagnostic.containsMatchIn(text) && engineeringTarget.containsMatchIn(text)
        val explicitAutonomousWork = autonomousAction.containsMatchIn(text) &&
            autonomousWork.containsMatchIn(text)
        return explicitDiagnostic || explicitAutonomousWork
    }
}
