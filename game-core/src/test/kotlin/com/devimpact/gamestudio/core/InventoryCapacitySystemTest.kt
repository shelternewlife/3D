package com.devimpact.gamestudio.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class InventoryCapacitySystemTest {
    private fun system(): InventoryCapacitySystem = InventoryCapacitySystem().apply {
        defineItem(CarryItemDefinition("wood", "Wood", 2f, 10))
        defineItem(CarryItemDefinition("stone", "Stone", 5f, 5))
        defineItem(CarryItemDefinition("berry", "Berry", 0.1f, 20))
    }

    @Test fun weightAndStackSlotsAreEnforcedAtomically() {
        val s = system()
        s.add("c1", "wood", 10)
        assertEquals(20f, s.currentWeight("c1"), 0.001f)
        assertEquals(1, s.usedSlots("c1"))
        assertNotNull(runCatching { s.add("c1", "stone", 3) }.exceptionOrNull())
        assertEquals(10, s.inventory("c1").items["wood"])
        assertFalse(s.inventory("c1").items.containsKey("stone"))
    }

    @Test fun stackOverflowConsumesAdditionalSlots() {
        val s = system()
        val small = CarryInventory("c1", maxWeightKg = 100f, maxSlots = 1)
        val restored = InventoryCapacitySystem(CarryInventorySnapshot(
            definitions = s.definitions(), inventories = listOf(small)
        ))
        assertNotNull(runCatching { restored.add("c1", "berry", 21) }.exceptionOrNull())
        assertFalse(restored.inventory("c1").items.containsKey("berry"))
    }

    @Test fun transferChecksDestinationBeforeChangingEitherInventory() {
        val s = system()
        s.add("a", "wood", 10)
        assertNotNull(runCatching { s.transfer("a", "b", "wood", 10) }.exceptionOrNull())
        assertEquals(10, s.inventory("a").items["wood"])
        assertTrue(s.inventory("b").items.isEmpty())
        s.setCapacityBonus("b", 10f)
        s.transfer("a", "b", "wood", 5)
        assertEquals(5, s.inventory("a").items["wood"])
        assertEquals(5, s.inventory("b").items["wood"])
    }

    @Test fun droppedItemsBecomePickableWorldObjects() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Carrier")
        val s = system()
        s.add(character.id, "berry", 4)
        val dropped = s.drop(scene, character.id, "berry", 3)
        assertEquals(1, s.inventory(character.id).items["berry"])
        val drop = dropped.worldDrop!!
        assertNotNull(scene.find(drop.sceneObjectId))
        s.pickup(scene, character.id, drop.id)
        assertEquals(4, s.inventory(character.id).items["berry"])
        assertNull(scene.find(drop.sceneObjectId))
        assertTrue(s.worldDrops().isEmpty())
    }

    @Test fun encumbranceChangesRealCharacterMovementStats() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Carrier")
        val s = system()
        s.add(character.id, "wood", 10)
        val effects = s.applyToCharacter(scene, character.id, 5f, 2f)
        assertTrue(effects.weightRatio > 0.5f)
        assertTrue(character.character!!.moveSpeed < 5f)
        assertTrue(character.character!!.jumpHeight < 2f)
        assertTrue(effects.sprintAllowed)
        s.setCapacityBonus(character.id, 0f)
        assertFalse(s.applyToCharacter(scene, character.id, 5f, 2f).sprintAllowed.not())
    }

    @Test fun snapshotRoundTripPreservesDefinitionsInventoryAndDrops() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Carrier")
        val s = system()
        s.add(character.id, "wood", 2)
        s.drop(scene, character.id, "wood", 1)
        val encoded = Json.encodeToString(CarryInventorySnapshot.serializer(), s.snapshot())
        val restored = InventoryCapacitySystem(Json.decodeFromString(encoded))
        assertEquals(s.snapshot(), restored.snapshot())
    }
}
