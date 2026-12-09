package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class CharacterObjectInteractionSystemTest {
    private fun character(scene: GameObjectScene, name: String, position: Float3 = Float3()): String {
        val obj = scene.create(GameObjectType.CHARACTER, name)
        obj.transform = ObjectTransform(position = position)
        return obj.id
    }

    private fun system(
        inventory: InventoryCapacitySystem = InventoryCapacitySystem(),
        doors: DoorWindowToolSystem = DoorWindowToolSystem(),
        resources: ResourceGatheringSystem = ResourceGatheringSystem(),
        destruction: EnvironmentDestructionSystem = EnvironmentDestructionSystem(),
        initial: CharacterObjectInteractionSnapshot = CharacterObjectInteractionSnapshot()
    ) = CharacterObjectInteractionSystem(inventory, doors, resources, destruction, initial)

    @Test fun nearbyFindsWorldDropsAndPickupMovesThemIntoCharacterInventory() {
        val scene = GameObjectScene()
        val actor = character(scene, "Player")
        val inventory = InventoryCapacitySystem()
        inventory.defineItem(CarryItemDefinition("wood", "Wood", 0.5f))
        inventory.add(actor, "wood", 3)
        val drop = inventory.drop(scene, actor, "wood", 2).worldDrop!!
        val interactions = system(inventory)

        val nearby = interactions.nearby(scene, actor)
        assertTrue(nearby.any { it.targetId == drop.id && CharacterInteractionAction.PICK_UP in it.availableActions })
        val result = interactions.interact(scene, actor, CharacterInteractionAction.PICK_UP, drop.id)
        assertTrue(result.success)
        assertEquals(3, inventory.inventory(actor).items["wood"])
        assertNull(scene.find(drop.sceneObjectId))
        assertEquals(1, interactions.recentEvents().size)
    }

    @Test fun charactersCanTransferItemsOnlyWhenWithinInteractionRange() {
        val scene = GameObjectScene()
        val giver = character(scene, "Giver")
        val receiver = character(scene, "Receiver", Float3(1f, 0f, 0f))
        val inventory = InventoryCapacitySystem()
        inventory.defineItem(CarryItemDefinition("bandage", "Bandage", 0.1f))
        inventory.add(giver, "bandage", 2)
        val interactions = system(inventory)

        val result = interactions.interact(scene, giver, CharacterInteractionAction.TRANSFER,
            receiver, itemId = "bandage", quantity = 1)
        assertTrue(result.success)
        assertEquals(1, inventory.inventory(giver).items["bandage"])
        assertEquals(1, inventory.inventory(receiver).items["bandage"])

        val tooFar = interactions.interact(scene, giver, CharacterInteractionAction.TRANSFER,
            receiver, itemId = "bandage", quantity = 1, interactionRadius = 0.25f)
        assertFalse(tooFar.success)
        assertEquals(1, inventory.inventory(receiver).items["bandage"])
    }

    @Test fun interactionOpensAndClosesARealHingedDoor() {
        val scene = GameObjectScene()
        val actor = character(scene, "Player")
        val doors = DoorWindowToolSystem()
        val door = doors.createDoor(scene, "front-door", Float3(1f, 0f, 0f))
        val interactions = system(doors = doors)

        val opened = interactions.interact(scene, actor, CharacterInteractionAction.OPEN_CLOSE, door.id)
        assertTrue(opened.success)
        assertEquals(true, opened.doorOpen)
        assertEquals(95f, scene.find(door.pivotObjectId)!!.transform.rotationDegrees.y, 0.001f)

        val closed = interactions.interact(scene, actor, CharacterInteractionAction.OPEN_CLOSE, door.id)
        assertTrue(closed.success)
        assertEquals(false, closed.doorOpen)
        assertEquals(0f, scene.find(door.pivotObjectId)!!.transform.rotationDegrees.y, 0.001f)
    }

    @Test fun harvestingUsesTheExistingResourceNodeAndAddsCollectedYield() {
        val scene = GameObjectScene()
        val actor = character(scene, "Gatherer")
        val resources = ResourceGatheringSystem()
        resources.define(ResourceDefinition(NaturalResourceKind.HERB, "herb", 4, 1f,
            GatheringTool.HANDS, 1f))
        val node = resources.spawn(scene, "herb-patch", NaturalResourceKind.HERB,
            Float3(1f, 0f, 0f))
        val interactions = system(resources = resources)

        val result = interactions.interact(scene, actor, CharacterInteractionAction.HARVEST,
            node.id, tool = GatheringTool.HANDS, workSeconds = 1f)
        assertTrue(result.success)
        assertEquals(4, result.resourceYield)
        assertEquals(4, resources.inventory(actor).items["herb"])
        assertFalse(resources.node(node.id)!!.active)
        assertFalse(scene.find(node.sceneObjectId)!!.active)
    }

    @Test fun lightInteractionChangesTheActualSceneLightState() {
        val scene = GameObjectScene()
        val actor = character(scene, "Player")
        val lamp = scene.create(GameObjectType.CUBE, "Lamp")
        lamp.transform = ObjectTransform(position = Float3(1f, 0f, 0f))
        lamp.collider = ColliderComponent()
        lamp.light = LightComponent(enabled = true)
        val interactions = system()

        val result = interactions.interact(scene, actor, CharacterInteractionAction.TOGGLE_LIGHT, lamp.id)
        assertTrue(result.success)
        assertEquals(false, lamp.light!!.enabled)
        assertEquals(false, result.lightEnabled)
    }

    @Test fun failedInteractionsAreRecordedAndSnapshotsRestoreHistory() {
        val scene = GameObjectScene()
        val actor = character(scene, "Player")
        val interactions = system()
        val result = interactions.interact(scene, actor, CharacterInteractionAction.PICK_UP, "missing-drop")
        assertFalse(result.success)
        val snapshot = interactions.snapshot()
        val restored = system(initial = snapshot)
        assertEquals(snapshot, restored.snapshot())
        assertEquals(1, snapshot.events.size)
        assertFalse(snapshot.events.single().success)
    }
}
