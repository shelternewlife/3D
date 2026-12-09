package com.devimpact.gamestudio.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ResourceGatheringSystemTest {
    private data class Fixture(val scene: GameObjectScene, val character: GameObject, val system: ResourceGatheringSystem)
    private fun fixture(): Fixture {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Gatherer")
        val system = ResourceGatheringSystem()
        system.define(ResourceDefinition(NaturalResourceKind.TREE, "wood", 10, 10f, GatheringTool.AXE, 2f, 30f))
        system.define(ResourceDefinition(NaturalResourceKind.ROCK, "stone", 8, 8f, GatheringTool.PICKAXE, 2f))
        system.define(ResourceDefinition(NaturalResourceKind.IRON_ORE, "iron_ore", 6, 6f, GatheringTool.PICKAXE, 2f))
        system.define(ResourceDefinition(NaturalResourceKind.COPPER_ORE, "copper_ore", 6, 6f, GatheringTool.PICKAXE, 2f))
        system.define(ResourceDefinition(NaturalResourceKind.COAL, "coal", 8, 8f, GatheringTool.PICKAXE, 2f))
        system.define(ResourceDefinition(NaturalResourceKind.FIBER_PLANT, "fiber", 8, 8f, GatheringTool.SICKLE, 2f, 20f))
        system.define(ResourceDefinition(NaturalResourceKind.HERB, "herb", 5, 5f, GatheringTool.HANDS, 1f, 15f))
        system.define(ResourceDefinition(NaturalResourceKind.WATER_SOURCE, "water", 20, 10f, GatheringTool.BUCKET, 2f, 10f))
        return Fixture(scene, character, system)
    }
    @Test fun harvestingCreatesSceneNodesAndCollectsFiniteResources() {
        val (scene, character, system) = fixture()
        val node = system.spawn(scene, "oak-1", NaturalResourceKind.TREE, Float3())
        assertNotNull(scene.find("oak-1").let { null }) // node identity is independent from scene object's generated id
        val result = system.harvest(scene, character.id, node.id, GatheringTool.AXE, 5f)
        assertEquals(10, result.itemsCollected)
        assertTrue(result.depleted)
        assertFalse(scene.children("").any())
        assertEquals(10, system.inventory(character.id).items["wood"])
    }
    @Test fun wrongToolAndOutOfRangeAreRejected() {
        val (scene, character, system) = fixture()
        val node = system.spawn(scene, "rock-1", NaturalResourceKind.ROCK, Float3())
        assertNotNull(runCatching { system.harvest(scene, character.id, node.id, GatheringTool.HANDS, 1f) }.exceptionOrNull())
        character.transform = character.transform.copy(position = Float3(20f,0f,0f))
        assertNotNull(runCatching { system.harvest(scene, character.id, node.id, GatheringTool.PICKAXE, 1f) }.exceptionOrNull())
    }
    @Test fun partialHarvestAndDepletionAreTracked() {
        val (scene, character, system) = fixture()
        val node = system.spawn(scene, "rock-2", NaturalResourceKind.ROCK, Float3())
        val first = system.harvest(scene, character.id, node.id, GatheringTool.PICKAXE, 1f)
        assertEquals(2, first.itemsCollected)
        assertFalse(first.depleted)
        val final = system.harvest(scene, character.id, node.id, GatheringTool.PICKAXE, 3f)
        assertTrue(final.depleted)
        assertEquals(8, system.inventory(character.id).items["stone"])
    }
    @Test fun depletedResourcesRegenerateAfterConfiguredTime() {
        val (scene, character, system) = fixture()
        val node = system.spawn(scene, "tree-1", NaturalResourceKind.TREE, Float3())
        system.harvest(scene, character.id, node.id, GatheringTool.AXE, 5f)
        assertTrue(system.advance(scene, 29f).isEmpty())
        val restored = system.advance(scene, 1f).single()
        assertTrue(restored.active)
        assertEquals(10, restored.remainingYield)
        system.syncScene(scene)
    }
    @Test fun snapshotRestorePreservesNodesDefinitionsAndGatheredInventory() {
        val (scene, character, system) = fixture()
        val node = system.spawn(scene, "tree-2", NaturalResourceKind.TREE, Float3())
        system.harvest(scene, character.id, node.id, GatheringTool.AXE, 1f)
        val json = Json.encodeToString(GatheringSnapshot.serializer(), system.snapshot())
        val restored = ResourceGatheringSystem(Json.decodeFromString(json))
        assertEquals(system.snapshot(), restored.snapshot())
    }
}
