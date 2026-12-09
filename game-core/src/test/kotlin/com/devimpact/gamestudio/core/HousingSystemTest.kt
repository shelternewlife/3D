package com.devimpact.gamestudio.core

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class HousingSystemTest {
    private data class Fixture(val scene: GameObjectScene, val worker: GameObject, val system: HousingSystem, val home: HomeResidence)

    private fun fixture(): Fixture {
        val scene = GameObjectScene()
        val worker = scene.create(GameObjectType.CHARACTER, "Resident")
        val system = HousingSystem()
        val home = system.createHome(scene, worker.id, "Starter Home")
        return Fixture(scene, worker, system, home)
    }

    @Test fun createsRealResidentialGeometryAndCollisionObjects() {
        val (scene, _, _, home) = fixture()
        val objects = scene.subtree(home.sceneRootId)
        assertTrue(objects.size >= 7)
        assertTrue(objects.any { it.name == "House Floor" && it.collider?.enabled == true })
        assertTrue(objects.any { it.name == "North Wall" && it.collider?.enabled == true })
        assertTrue(objects.any { it.name == "Front Door" && it.collider != null })
    }

    @Test fun bedAndChairDriveActualSurvivalRestAndSleepStates() {
        val (scene, worker, system, home) = fixture()
        val bed = system.addFurniture(scene, home.id, HomeFurnitureKind.BED, Float3())
        val chair = system.addFurniture(scene, home.id, HomeFurnitureKind.CHAIR, Float3(1f, 0f, 0f))
        val initial = SurvivalNeedsSystem.create(scene, worker.id)
        val sleeping = system.use(scene, home.id, worker.id, bed.id, HomeUseAction.START_SLEEP, initial).survivalUpdate!!.state
        assertTrue(sleeping.sleeping)
        val awake = system.use(scene, home.id, worker.id, bed.id, HomeUseAction.WAKE_UP, sleeping).survivalUpdate!!.state
        assertFalse(awake.sleeping)
        val seated = system.use(scene, home.id, worker.id, chair.id, HomeUseAction.SIT, awake).survivalUpdate!!.state
        assertTrue(seated.resting)
        val standing = system.use(scene, home.id, worker.id, chair.id, HomeUseAction.STAND_UP, seated).survivalUpdate!!.state
        assertFalse(standing.resting)
    }

    @Test fun storageFurnitureAddsAndRemovesRealItemQuantities() {
        val (scene, worker, system, home) = fixture()
        val storage = system.addFurniture(scene, home.id, HomeFurnitureKind.STORAGE, Float3())
        system.use(scene, home.id, worker.id, storage.id, HomeUseAction.STORE_ITEM, item = HomeItemStack("wood", 12))
        assertEquals(12, system.furniture(home.id).first { it.id == storage.id }.storage.single().quantity)
        val result = system.use(scene, home.id, worker.id, storage.id, HomeUseAction.TAKE_ITEM, item = HomeItemStack("wood", 5))
        assertEquals(5, result.takenItem!!.quantity)
        assertEquals(7, result.furniture.storage.single().quantity)
        system.use(scene, home.id, worker.id, storage.id, HomeUseAction.TAKE_ITEM, item = HomeItemStack("wood", 7))
        assertTrue(system.furniture(home.id).first { it.id == storage.id }.storage.isEmpty())
    }

    @Test fun doorChangesItsActualColliderAndLampChangesLightOutput() {
        val (scene, worker, system, home) = fixture()
        val door = system.furniture(home.id).first { it.kind == HomeFurnitureKind.DOOR }
        system.use(scene, home.id, worker.id, door.id, HomeUseAction.OPEN)
        assertFalse(scene.find(door.sceneObjectId)!!.collider!!.enabled)
        system.use(scene, home.id, worker.id, door.id, HomeUseAction.CLOSE)
        assertTrue(scene.find(door.sceneObjectId)!!.collider!!.enabled)
        val lamp = system.addFurniture(scene, home.id, HomeFurnitureKind.LAMP, Float3())
        system.use(scene, home.id, worker.id, lamp.id, HomeUseAction.TOGGLE_LIGHT)
        assertTrue(scene.find(lamp.sceneObjectId)!!.light!!.enabled)
        assertTrue(scene.find(lamp.sceneObjectId)!!.light!!.intensity > 0f)
    }

    @Test fun residentsCannotBelongToTwoHomesAndSnapshotRestoresFurnitureState() {
        val (scene, worker, system, home) = fixture()
        val guest = scene.create(GameObjectType.CHARACTER, "Guest")
        system.addOccupant(home.id, guest.id, scene)
        val second = system.createHome(scene, scene.create(GameObjectType.CHARACTER, "Owner Two").id, "Second Home", Float3(20f, 0f, 0f))
        assertNotNull(runCatching { system.addOccupant(second.id, guest.id, scene) }.exceptionOrNull())
        val storage = system.addFurniture(scene, home.id, HomeFurnitureKind.STORAGE, Float3())
        system.use(scene, home.id, worker.id, storage.id, HomeUseAction.STORE_ITEM, item = HomeItemStack("food", 3))
        val encoded = Json.encodeToString(HousingSnapshot.serializer(), system.snapshot())
        val restored = HousingSystem(Json.decodeFromString<HousingSnapshot>(encoded))
        assertEquals(3, restored.furniture(home.id).first { it.id == storage.id }.storage.single().quantity)
        assertEquals(setOf(worker.id, guest.id), restored.home(home.id)!!.occupants)
    }

    @Test fun furnitureCannotBeUsedByNonResidentsOrFromFarAway() {
        val (scene, worker, system, home) = fixture()
        val bed = system.addFurniture(scene, home.id, HomeFurnitureKind.BED, Float3())
        val outsider = scene.create(GameObjectType.CHARACTER, "Outsider")
        val outsiderState = SurvivalNeedsSystem.create(scene, outsider.id)
        assertNotNull(runCatching {
            system.use(scene, home.id, outsider.id, bed.id, HomeUseAction.START_SLEEP, outsiderState)
        }.exceptionOrNull())
        worker.transform = worker.transform.copy(position = Float3(100f, 0f, 0f))
        assertNotNull(runCatching {
            system.use(scene, home.id, worker.id, bed.id, HomeUseAction.START_SLEEP, SurvivalNeedsSystem.create(scene, worker.id))
        }.exceptionOrNull())
    }
}
