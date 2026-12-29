package com.ella.ai

import kotlin.math.*

data class FirstGameInput(val moveX: Float = 0f, val moveY: Float = 0f)

data class FirstGameState(
    var elapsedSeconds: Float = 0f,
    var playerX: Float = -2.65f, var playerY: Float = 0.48f, var playerZ: Float = -1.72f,
    var playerHealth: Float = 100f, var stamina: Float = 100f,
    var hunger: Float = 100f, var thirst: Float = 100f,
    var wood: Int = 0, var food: Int = 1, var cleanWater: Int = 1,
    var driftwoodAvailable: Boolean = true, var berriesAvailable: Boolean = true,
    var waterBarrelAvailable: Boolean = true,
    var enemyX: Float = -0.72f, var enemyZ: Float = -1.55f, var enemyHealth: Float = 54f,
    var enemyAttackCooldown: Float = 0f, var playerAttackCooldown: Float = 0f,
    var raftBuilt: Boolean = false, var raftX: Float = 0.62f, var raftY: Float = -0.25f,
    var raftZ: Float = -0.18f, var raftVelocityX: Float = 0f, var raftVelocityY: Float = 0f,
    var raftVelocityZ: Float = 0f, var raftPitch: Float = 0f, var raftRoll: Float = 0f,
    var raftModules: Int = 0, var onRaft: Boolean = false,
    var gardenBuilt: Boolean = false, var gardenWatered: Boolean = false, var gardenGrowth: Float = 0f,
    var waveStarted: Boolean = false, var waveSurvived: Boolean = false,
    var gameCompleted: Boolean = false, var gameOver: Boolean = false,
    var message: String = "Найди припасы и отбейся от мародёра."
)

/** Playable vertical-slice simulation with a stable four-point buoyancy approximation. */
class FirstGameSimulation(
    val state: FirstGameState = FirstGameState(),
    initialWaterState: WaterState = WaterState(
        level = -0.35f, seaState = 0.14f, tsunamiAmplitude = 0f,
        tsunamiCenter = -8f, tsunamiCenterVelocity = 0f
    )
) {
    companion object {
        const val FIXED_STEP = 1f / 60f
        private const val BEACON_X = 3.72f
        private const val BEACON_Z = -3.62f
        fun distance(ax: Float, az: Float, bx: Float, bz: Float): Float {
            val dx = ax - bx; val dz = az - bz
            return sqrt(dx * dx + dz * dz)
        }
    }

    val water = WaterRuntime(initialWaterState, FIXED_STEP, 6)
    private var accumulator = 0f

    fun advance(realDeltaSeconds: Float, input: FirstGameInput = FirstGameInput()) {
        if (state.gameOver || !realDeltaSeconds.isFinite() || realDeltaSeconds <= 0f) return
        accumulator += realDeltaSeconds.coerceIn(0f, 0.1f)
        var steps = 0
        while (accumulator + 1e-6f >= FIXED_STEP && steps < 6) {
            step(input); accumulator -= FIXED_STEP; steps++
        }
    }

    private fun step(input: FirstGameInput) {
        val dt = FIXED_STEP
        state.elapsedSeconds += dt
        state.playerAttackCooldown = (state.playerAttackCooldown - dt).coerceAtLeast(0f)
        updateWater()
        water.advance(dt)
        updateRaft(dt, input)
        updatePlayer(dt, input)
        updateEnemy(dt)
        if (state.gardenBuilt && state.gardenWatered && state.gardenGrowth < 1f)
            state.gardenGrowth = (state.gardenGrowth + dt / 90f).coerceAtMost(1f)
        state.hunger = (state.hunger - 0.022f * dt).coerceAtLeast(0f)
        state.thirst = (state.thirst - 0.038f * dt).coerceAtLeast(0f)
        if (state.hunger <= 0f) state.playerHealth -= 1.6f * dt
        if (state.thirst <= 0f) state.playerHealth -= 2.8f * dt
        if (state.playerHealth < 100f && state.hunger > 35f && state.thirst > 35f)
            state.playerHealth = (state.playerHealth + 0.12f * dt).coerceAtMost(100f)
        updateWave()
        if (state.raftBuilt && state.waveSurvived &&
            distance(state.raftX, state.raftZ, BEACON_X, BEACON_Z) < 0.92f) {
            state.gameCompleted = true
            state.message = "Маяк достигнут. Первое испытание пройдено!"
        }
        if (state.playerHealth <= 0f) {
            state.playerHealth = 0f; state.gameOver = true
            state.message = "Ты потерял сознание. Перезапусти демо, чтобы попробовать снова."
        }
    }

    private fun updateWater() {
        val t = state.elapsedSeconds
        val amplitude = when {
            t < 55f -> 0f
            t < 68f -> 0.45f * ((t - 55f) / 13f)
            t < 96f -> 1.85f
            t < 122f -> 1.85f * (1f - (t - 96f) / 26f)
            else -> 0f
        }.coerceAtLeast(0f)
        if (t >= 55f && !state.waveStarted) {
            state.waveStarted = true
            state.message = "ОТЛИВ! Большая волна приближается. Уходи на плот!"
        }
        water.updateEnvironment(
            level = -0.35f, seaState = if (t >= 55f) 0.42f else 0.14f,
            tsunamiAmplitude = amplitude,
            tsunamiCenter = if (state.waveStarted) water.state.tsunamiCenter else -8f,
            tsunamiCenterVelocity = if (t >= 55f && t < 122f) 0.42f else 0f
        )
    }

    private fun updateRaft(dt: Float, input: FirstGameInput) {
        if (!state.raftBuilt) return
        if (state.onRaft) {
            state.raftVelocityX += input.moveX.coerceIn(-1f, 1f) * 2.1f * dt
            state.raftVelocityZ -= input.moveY.coerceIn(-1f, 1f) * 2.1f * dt
        }
        val hw = 0.82f; val hl = 0.82f + state.raftModules * 0.72f
        val points = arrayOf(
            water.sample(state.raftX - hw, state.raftZ - hl),
            water.sample(state.raftX + hw, state.raftZ - hl),
            water.sample(state.raftX - hw, state.raftZ + hl),
            water.sample(state.raftX + hw, state.raftZ + hl)
        )
        val avg = points.sumOf { it.surfaceHeight.toDouble() }.toFloat() / 4f
        val front = (points[0].surfaceHeight + points[1].surfaceHeight) * 0.5f
        val back = (points[2].surfaceHeight + points[3].surfaceHeight) * 0.5f
        val left = (points[0].surfaceHeight + points[2].surfaceHeight) * 0.5f
        val right = (points[1].surfaceHeight + points[3].surfaceHeight) * 0.5f
        val targetY = avg + 0.10f - state.raftModules * 0.012f
        val ay = (targetY - state.raftY) * 13f - state.raftVelocityY * 5.2f
        state.raftVelocityY = (state.raftVelocityY + ay * dt).coerceIn(-2.2f, 2.2f)
        state.raftY += state.raftVelocityY * dt
        state.raftPitch += (atan2(front - back, hl * 2f).coerceIn(-0.32f, 0.32f) - state.raftPitch) * min(1f, dt * 5.5f)
        state.raftRoll += (atan2(left - right, hw * 2f).coerceIn(-0.32f, 0.32f) - state.raftRoll) * min(1f, dt * 5.5f)
        val crest = points.maxOf { it.tsunamiRidgeFactor }
        if (crest > 0.18f && water.state.tsunamiAmplitude > 0.5f) {
            val stability = 1f / (1f + state.raftModules * 0.7f)
            state.raftVelocityX += WaterMath.TSUNAMI_DIR_X * crest * stability * 0.16f * dt
            state.raftVelocityZ += WaterMath.TSUNAMI_DIR_Z * crest * stability * 0.16f * dt
        }
        state.raftVelocityX *= exp(-1.35f * dt)
        state.raftVelocityZ *= exp(-1.35f * dt)
        state.raftX = (state.raftX + state.raftVelocityX * dt).coerceIn(-4.45f, 4.45f)
        state.raftZ = (state.raftZ + state.raftVelocityZ * dt).coerceIn(-4.45f, 4.45f)
        if (state.onRaft) {
            state.playerX = state.raftX; state.playerZ = state.raftZ
            state.playerY = state.raftY + 0.51f
        }
    }

    private fun onLand(x: Float = state.playerX, z: Float = state.playerZ) =
        (((x + 2.2f) / 2.12f) * ((x + 2.2f) / 2.12f) +
            ((z + 1.7f) / 1.72f) * ((z + 1.7f) / 1.72f)) <= 0.88f &&
            water.sample(x, z).surfaceHeight < 0.10f

    private fun updatePlayer(dt: Float, input: FirstGameInput) {
        if (state.onRaft) {
            state.playerX = state.raftX; state.playerZ = state.raftZ
            state.playerY = state.raftY + 0.51f
            return
        }
        val mx = input.moveX.coerceIn(-1f, 1f)
        val mz = -input.moveY.coerceIn(-1f, 1f)
        val magnitude = sqrt(mx * mx + mz * mz).coerceAtMost(1f)
        val swimming = !onLand()
        val speed = if (swimming) 1.15f else 2.05f
        state.playerX = (state.playerX + mx * speed * dt).coerceIn(-4.6f, 4.6f)
        state.playerZ = (state.playerZ + mz * speed * dt).coerceIn(-4.6f, 4.6f)
        state.playerY = if (onLand()) 0.48f else water.sample(state.playerX, state.playerZ).surfaceHeight + 0.08f
        if (swimming) {
            val drainRate = if (magnitude > 0.05f) 4.8f else 1.2f
            state.stamina = (state.stamina - drainRate * dt).coerceAtLeast(0f)
        } else {
            state.stamina = (state.stamina + 8.5f * dt).coerceAtMost(100f)
        }
        if (swimming && state.stamina <= 0f) state.playerHealth -= 5.5f * dt
    }

    private fun onLand() = onLand(state.playerX, state.playerZ)

    private fun updateEnemy(dt: Float) {
        if (state.enemyHealth <= 0f || state.onRaft) return
        state.enemyAttackCooldown = (state.enemyAttackCooldown - dt).coerceAtLeast(0f)
        val d = distance(state.enemyX, state.enemyZ, state.playerX, state.playerZ)
        if (d > 3.5f) return
        if (d > 0.72f) {
            val inv = 1f / max(d, 0.001f)
            state.enemyX += (state.playerX - state.enemyX) * inv * 0.48f * dt
            state.enemyZ += (state.playerZ - state.enemyZ) * inv * 0.48f * dt
        } else if (state.enemyAttackCooldown <= 0f) {
            state.playerHealth -= 6.5f
            state.enemyAttackCooldown = 1.15f
            state.message = "Мародёр атакует! Отступи и нанеси ответный удар."
        }
    }

    private fun updateWave() {
        val t = state.elapsedSeconds
        if (t in 68f..98f && !state.onRaft) {
            state.playerHealth -= 1.35f * FIXED_STEP
            state.stamina = (state.stamina - 2.8f * FIXED_STEP).coerceAtLeast(0f)
            state.message = "ШТОРМОВОЙ ВАЛ! Держись за опору или забирайся на плот."
        } else if (t in 68f..98f && state.onRaft && state.raftModules == 0) {
            state.playerHealth -= 0.18f * FIXED_STEP
        }
        if (t > 99f && !state.waveSurvived && state.playerHealth > 0f) {
            state.waveSurvived = state.raftBuilt && (state.onRaft || state.raftModules > 0)
            state.message = if (state.waveSurvived) "Волна прошла. Теперь доберись до сигнального маяка."
                else "Волна отступила. Плот ещё можно построить и добраться до маяка."
        }
    }

    fun attack(): Boolean {
        if (state.gameOver || state.enemyHealth <= 0f || state.playerAttackCooldown > 0f) return false
        if (distance(state.playerX, state.playerZ, state.enemyX, state.enemyZ) > 1.42f) {
            state.message = "Мародёр слишком далеко."; return false
        }
        state.enemyHealth = (state.enemyHealth - 24f).coerceAtLeast(0f)
        state.playerAttackCooldown = 0.42f
        if (state.enemyHealth <= 0f) {
            state.wood += 2; state.food += 1
            state.message = "Мародёр повержен. Ты забрал 2 древесины и припасы."
        } else state.message = "Удар! У мародёра осталось " + state.enemyHealth.toInt() + " здоровья."
        return true
    }

    fun interact(): Boolean {
        if (state.gameOver) return false
        if (state.onRaft) {
            state.onRaft = false
            state.playerX = (state.raftX - 0.92f).coerceIn(-4.5f, 4.5f)
            state.playerZ = state.raftZ
            state.playerY = if (onLand()) 0.48f else water.sample(state.playerX, state.playerZ).surfaceHeight + 0.08f
            state.message = "Ты спрыгнул с плота."; return true
        }
        if (state.raftBuilt && distance(state.playerX, state.playerZ, state.raftX, state.raftZ) < 1.55f) {
            state.onRaft = true; state.playerX = state.raftX; state.playerZ = state.raftZ
            state.playerY = state.raftY + 0.51f
            state.message = "Ты на плоту. Джойстик теперь управляет его движением."; return true
        }
        if (state.enemyHealth > 0f && distance(state.playerX, state.playerZ, state.enemyX, state.enemyZ) < 1.05f) {
            state.message = "Сначала отбейся от мародёра."; return false
        }
        if (state.driftwoodAvailable && distance(state.playerX, state.playerZ, -3.45f, -2.55f) < 1.18f) {
            state.driftwoodAvailable = false; state.wood += 5
            state.message = "Собрано 5 единиц плавника."; return true
        }
        if (state.berriesAvailable && distance(state.playerX, state.playerZ, -1.05f, -2.75f) < 1.15f) {
            state.berriesAvailable = false; state.food += 2
            state.message = "Собраны ягоды: +2 еды."; return true
        }
        if (state.waterBarrelAvailable && distance(state.playerX, state.playerZ, -3.25f, -0.62f) < 0.78f) {
            state.waterBarrelAvailable = false; state.cleanWater += 2
            state.message = "Найдена чистая вода: +2 запаса."; return true
        }
        if (state.gardenBuilt && distance(state.playerX, state.playerZ, -2.15f, -0.62f) < 1.35f) {
            if (state.gardenGrowth >= 1f) {
                state.food += 3; state.gardenGrowth = 0f; state.gardenWatered = false
                state.message = "Урожай собран: +3 еды. Грядку можно полить снова."; return true
            }
            if (!state.gardenWatered && state.cleanWater > 0) {
                state.cleanWater--; state.gardenWatered = true
                state.message = "Грядка полита. Урожай созреет примерно за 90 секунд."; return true
            }
            state.message = if (state.gardenWatered) "Растения растут: " + (state.gardenGrowth * 100).toInt() + "%."
                else "Нужна чистая вода для полива."
            return false
        }
        state.message = "Рядом нет доступного объекта. Подойди ближе."; return false
    }

    fun build(): Boolean {
        if (state.gameOver) return false
        if (state.onRaft) {
            if (state.raftModules >= 2) { state.message = "Плот уже расширен до предела демо."; return false }
            if (state.wood < 2) { state.message = "Для модуля нужно 2 древесины."; return false }
            state.wood -= 2; state.raftModules++
            state.message = "Добавлен плавучий модуль. Плот стал устойчивее."; return true
        }
        if (!state.raftBuilt && distance(state.playerX, state.playerZ, 0.62f, -0.18f) < 2.75f) {
            if (state.wood < 3) { state.message = "Для плота нужно 3 древесины."; return false }
            state.wood -= 3; state.raftBuilt = true
            state.raftY = water.sample(state.raftX, state.raftZ).surfaceHeight + 0.08f
            state.message = "Плот построен. Подойди и нажми «Действие», чтобы забраться."; return true
        }
        if (onLand() && !state.gardenBuilt && distance(state.playerX, state.playerZ, -2.15f, -0.62f) < 2f) {
            if (state.wood < 2) { state.message = "Для грядки нужно 2 древесины."; return false }
            state.wood -= 2; state.gardenBuilt = true
            state.message = "Грядка установлена. Нажми «Действие» рядом с ней, чтобы полить."; return true
        }
        state.message = if (state.raftBuilt && !state.onRaft) "Для расширения плота нужно подняться на него."
            else "Подойди к береговой площадке для плота или к месту грядки."
        return false
    }

    fun eat(): Boolean {
        if (state.food <= 0 || state.hunger >= 96f) {
            state.message = if (state.food <= 0) "Еды нет." else "Ты пока не голоден."; return false
        }
        state.food--; state.hunger = (state.hunger + 34f).coerceAtMost(100f)
        state.message = "Ты поел. Голод уменьшился."; return true
    }

    fun drink(): Boolean {
        if (state.cleanWater <= 0 || state.thirst >= 96f) {
            state.message = if (state.cleanWater <= 0) "Чистой воды нет." else "Жажда пока не мучает."; return false
        }
        state.cleanWater--; state.thirst = (state.thirst + 42f).coerceAtMost(100f)
        state.message = "Ты выпил чистую воду."; return true
    }

    fun applyOfflineProgress(seconds: Float) {
        if (!seconds.isFinite() || seconds <= 0f || state.gameOver || state.gameCompleted) return
        val elapsed = seconds.coerceIn(0f, 6f * 60f * 60f)
        val previousWorldTime = state.elapsedSeconds
        state.elapsedSeconds += elapsed
        state.hunger = (state.hunger - elapsed * 0.022f).coerceAtLeast(0f)
        state.thirst = (state.thirst - elapsed * 0.038f).coerceAtLeast(0f)
        if (state.hunger <= 0f) state.playerHealth -= elapsed * 0.001f
        if (state.thirst <= 0f) state.playerHealth -= elapsed * 0.0018f
        val exposedSeconds = (min(state.elapsedSeconds, 98f) - max(previousWorldTime, 68f)).coerceAtLeast(0f)
        if (!state.onRaft) {
            state.playerHealth -= exposedSeconds * 1.35f
            state.stamina = (state.stamina - exposedSeconds * 2.8f).coerceAtLeast(0f)
        } else if (state.raftModules == 0) {
            state.playerHealth -= exposedSeconds * 0.18f
        }
        if (state.gardenBuilt && state.gardenWatered)
            state.gardenGrowth = (state.gardenGrowth + elapsed / 90f).coerceAtMost(1f)
        val activeWaveSeconds = (min(state.elapsedSeconds, 122f) - max(previousWorldTime, 55f)).coerceAtLeast(0f)
        val t = state.elapsedSeconds
        val amplitude = when {
            t < 55f -> 0f
            t < 68f -> 0.45f * ((t - 55f) / 13f)
            t < 96f -> 1.85f
            t < 122f -> 1.85f * (1f - (t - 96f) / 26f)
            else -> 0f
        }.coerceAtLeast(0f)
        val oldWater = water.state
        water.reset(oldWater.copy(
            seaState = if (t >= 55f) 0.62f else 0.32f,
            tsunamiAmplitude = amplitude,
            tsunamiCenter = oldWater.tsunamiCenter + activeWaveSeconds * 0.42f,
            tsunamiCenterVelocity = if (t >= 55f && t < 122f) 0.42f else 0f,
            simulationTimeSeconds = oldWater.simulationTimeSeconds + elapsed
        ))
        if (t >= 55f) state.waveStarted = true
        if (t > 99f && !state.waveSurvived && state.playerHealth > 0f)
            state.waveSurvived = state.raftBuilt && (state.onRaft || state.raftModules > 0)
        state.playerHealth = state.playerHealth.coerceAtLeast(0f)
        if (state.playerHealth <= 0f) {
            state.gameOver = true; state.message = "Во время отсутствия ты потерял сознание. Начни новое прохождение."
        } else if (elapsed > 60f) state.message = "Мир жил дальше, пока тебя не было."
    }

    fun objectiveText(): String = when {
        state.gameOver -> "ПОРАЖЕНИЕ · начни заново"
        state.gameCompleted -> "ДЕМО ПРОЙДЕНО · маяк достигнут"
        state.enemyHealth > 0f -> "1/4 · Отбейся от мародёра"
        state.wood < 3 && !state.raftBuilt -> "2/4 · Собери древесину у берега"
        !state.raftBuilt -> "2/4 · Построй плот (3 дерева)"
        !state.onRaft && !state.waveSurvived -> "3/4 · Поднимись на плот до прихода волны"
        state.elapsedSeconds < 99f && !state.waveSurvived -> "3/4 · Переживи большую волну"
        !state.waveSurvived -> "3/4 · Построй и займи плот"
        else -> "4/4 · Доберись на плоту до сигнального маяка"
    }

    fun waveStatus(): String = when {
        state.elapsedSeconds < 55f -> "Штиль · волна через " + max(0, (55f - state.elapsedSeconds).toInt()) + " с"
        state.elapsedSeconds < 68f -> "ОТЛИВ · готовься к большой волне"
        state.elapsedSeconds < 99f -> "ОПАСНОСТЬ · большая волна"
        else -> "Волна прошла"
    }
}
