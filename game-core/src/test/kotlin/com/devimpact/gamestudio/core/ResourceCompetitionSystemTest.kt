package com.devimpact.gamestudio.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ResourceCompetitionSystemTest {
    @Test fun scarceResourcesAreSharedProportionallyWithinPriorityTier() {
        val system = ResourceCompetitionSystem()
        system.registerPool(CompetitiveResourcePool("forest", "wood", 10f, 10f))
        val report = system.compete(listOf(
            ResourceDemand("worker-a", "forest", 8f),
            ResourceDemand("worker-b", "forest", 8f)
        ))
        assertEquals(5f, report.allocationFor("worker-a", "forest")!!.granted, 0.0001f)
        assertEquals(5f, report.allocationFor("worker-b", "forest")!!.granted, 0.0001f)
        assertEquals(0f, system.pool("forest")!!.stock, 0.0001f)
    }

    @Test fun higherPriorityIsSatisfiedBeforeLowerPriority() {
        val system = ResourceCompetitionSystem()
        system.registerPool(CompetitiveResourcePool("well", "water", 7f, 7f))
        val report = system.compete(listOf(
            ResourceDemand("villager", "well", 6f, priority = 1),
            ResourceDemand("visitor", "well", 6f, priority = 0)
        ))
        assertEquals(6f, report.allocationFor("villager", "well")!!.granted, 0.0001f)
        assertEquals(1f, report.allocationFor("visitor", "well")!!.granted, 0.0001f)
    }

    @Test fun weightsChangeProportionalShareWithoutExceedingDemandOrStock() {
        val system = ResourceCompetitionSystem()
        system.registerPool(CompetitiveResourcePool("ore-vein", "iron", 9f, 9f))
        val report = system.compete(listOf(
            ResourceDemand("a", "ore-vein", 10f, weight = 2f),
            ResourceDemand("b", "ore-vein", 10f, weight = 1f)
        ))
        assertEquals(6f, report.allocationFor("a", "ore-vein")!!.granted, 0.0001f)
        assertEquals(3f, report.allocationFor("b", "ore-vein")!!.granted, 0.0001f)
        assertTrue(report.allocations.all { it.granted <= it.requested })
    }

    @Test fun invalidRoundDoesNotConsumeStock() {
        val system = ResourceCompetitionSystem()
        system.registerPool(CompetitiveResourcePool("lake", "water", 5f, 5f))
        assertTrue(runCatching {
            system.compete(listOf(ResourceDemand("a", "missing", 2f)))
        }.isFailure)
        assertEquals(5f, system.pool("lake")!!.stock, 0.0001f)
    }

    @Test fun regenerationIsCappedAndSnapshotRestoresRoundAndPools() {
        val system = ResourceCompetitionSystem()
        system.registerPool(CompetitiveResourcePool("spring", "water", 2f, 10f, 1f))
        system.compete(listOf(ResourceDemand("a", "spring", 2f)))
        assertEquals(5f, system.advance(5f).single().stock, 0.0001f)
        val encoded = Json.encodeToString(ResourceCompetitionSnapshot.serializer(), system.snapshot())
        val restored = ResourceCompetitionSystem(Json.decodeFromString(encoded))
        assertEquals(system.snapshot(), restored.snapshot())
    }

    @Test fun duplicateAgentDemandForSamePoolIsRejected() {
        val system = ResourceCompetitionSystem()
        system.registerPool(CompetitiveResourcePool("field", "food", 5f, 5f))
        assertTrue(runCatching {
            system.compete(listOf(
                ResourceDemand("agent", "field", 1f),
                ResourceDemand("agent", "field", 2f)
            ))
        }.isFailure)
        assertEquals(5f, system.pool("field")!!.stock, 0.0001f)
    }
}
