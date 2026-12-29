package com.ella.ai

import org.junit.Assert.*
import org.junit.Test

class FirstGameSimulationTest {
    @Test fun movementIsDeterministic() {
        val a=FirstGameSimulation(); val b=FirstGameSimulation()
        repeat(60) { a.advance(1f/60f,FirstGameInput(moveX=1f)); b.advance(1f/60f,FirstGameInput(moveX=1f)) }
        assertEquals(a.state.playerX,b.state.playerX,1e-6f); assertTrue(a.state.playerX > -2.65f)
    }
    @Test fun raiderDropsSuppliesAfterThreeHits() {
        val s=FirstGameSimulation(); s.state.playerX=-0.72f; s.state.playerZ=-1.55f
        repeat(3) { if(it>0)repeat(5){s.advance(0.1f)}; assertTrue(s.attack()) }
        assertEquals(0f,s.state.enemyHealth,0f); assertEquals(2,s.state.wood); assertEquals(2,s.state.food)
    }
    @Test fun driftwoodPaysForRaftAndModule() {
        val s=FirstGameSimulation(); s.state.enemyHealth=0f
        s.state.playerX=-3.45f; s.state.playerZ=-2.55f
        assertTrue(s.interact()); assertEquals(5,s.state.wood)
        s.state.playerX=0f; s.state.playerZ=-0.18f
        assertTrue(s.build()); assertEquals(2,s.state.wood)
        s.state.onRaft=true; assertTrue(s.build()); assertEquals(1,s.state.raftModules); assertEquals(0,s.state.wood)
    }
    @Test fun buoyancyRemainsFinite() {
        val s=FirstGameSimulation(); s.state.raftBuilt=true
        repeat(240){s.advance(1f/60f)}
        assertTrue(s.state.raftY.isFinite()); assertTrue(s.state.raftPitch.isFinite()); assertTrue(s.state.raftRoll.isFinite())
        assertTrue(s.state.raftY in -3f..3f)
    }
    @Test fun foodAndWaterRestoreNeeds() {
        val s=FirstGameSimulation(); s.state.hunger=40f; s.state.thirst=40f
        assertTrue(s.eat()); assertTrue(s.drink()); assertTrue(s.state.hunger>40f); assertTrue(s.state.thirst>40f)
        val before=s.state.hunger; repeat(600){s.advance(1f/60f)}; assertTrue(s.state.hunger<before)
    }
    @Test fun farmNeedsWaterAndCanBeHarvested() {
        val s=FirstGameSimulation(); s.state.enemyHealth=0f; s.state.playerX=-2.15f; s.state.playerZ=-0.62f; s.state.wood=2
        assertTrue(s.build()); assertTrue(s.interact())
        repeat(5400){s.advance(1f/60f)}
        assertEquals(1f,s.state.gardenGrowth,1e-4f); val food=s.state.food
        assertTrue(s.interact()); assertEquals(food+3,s.state.food)
    }
    @Test fun occupiedRaftSurvivesWave() {
        val s=FirstGameSimulation(); s.state.raftBuilt=true; s.state.raftModules=1; s.state.onRaft=true
        s.state.elapsedSeconds=54.9f
        repeat(3000){s.advance(1f/60f)}
        assertTrue(s.state.waveStarted); assertTrue(s.state.waveSurvived); assertTrue(s.state.playerHealth>0f)
    }
    @Test fun offlineWorldProgresses() {
        val s=FirstGameSimulation(); s.state.gardenBuilt=true; s.state.gardenWatered=true
        s.applyOfflineProgress(90f)
        assertEquals(1f,s.state.gardenGrowth,1e-5f); assertTrue(s.state.hunger<100f); assertTrue(s.state.thirst<100f)
    }
    @Test fun invalidDeltasAreIgnored() {
        val s=FirstGameSimulation(); val x=s.state.playerX
        s.advance(Float.NaN,FirstGameInput(moveX=1f)); s.advance(Float.POSITIVE_INFINITY,FirstGameInput(moveX=1f)); s.advance(-1f,FirstGameInput(moveX=1f))
        assertEquals(x,s.state.playerX,0f); assertFalse(s.state.gameOver)
    }
}

    @Test fun idleSwimmingConsumesStaminaAndZeroStaminaCausesDrowningDamage() {
        val s=FirstGameSimulation(); s.state.playerX=4.2f; s.state.playerZ=4.2f; s.state.stamina=10f
        repeat(60) { s.advance(1f/60f) }
        assertTrue(s.state.stamina < 10f)
        s.state.stamina=0f
        val health=s.state.playerHealth
        repeat(60) { s.advance(1f/60f) }
        assertTrue(s.state.playerHealth < health)
    }
}
