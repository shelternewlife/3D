package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class ObjectRelationshipSystemTest {
    private fun sceneWithObjects(): Triple<GameObjectScene, GameObject, GameObject> {
        val scene = GameObjectScene()
        val first = scene.create(GameObjectType.CUBE, "Crate")
        val second = scene.create(GameObjectType.SPHERE, "Switch")
        return Triple(scene, first, second)
    }

    @Test fun storesAndQueriesDirectedAndUndirectedRelationships() {
        val (scene, crate, switch) = sceneWithObjects()
        val graph = ObjectRelationshipSystem()
        graph.connect(scene, crate.id, switch.id, ObjectRelationType.TARGETS, 0.8f)
        graph.connect(scene, crate.id, switch.id, ObjectRelationType.CONNECTED_TO)
        assertEquals(switch.id, graph.outgoing(crate.id, ObjectRelationType.TARGETS).single().targetObjectId)
        assertEquals(crate.id, graph.find(switch.id, crate.id, ObjectRelationType.CONNECTED_TO)!!.sourceObjectId.let {
            // Undirected links retain their insertion orientation while lookup is symmetric.
            it
        })
        assertEquals(2, graph.relationshipsOf(crate.id).size)
        assertEquals(crate.id, graph.relatedObjects(scene, switch.id, ObjectRelationType.TARGETS).single().objectId)
    }

    @Test fun rejectsMissingObjectsSelfLinksAndContainmentCycles() {
        val (scene, a, b) = sceneWithObjects()
        val c = scene.create(GameObjectType.CUBE, "Third")
        val graph = ObjectRelationshipSystem()
        assertThrows(IllegalStateException::class.java) {
            graph.connect(scene, a.id, "missing", ObjectRelationType.TARGETS)
        }
        assertThrows(IllegalArgumentException::class.java) {
            graph.connect(scene, a.id, a.id, ObjectRelationType.CONNECTED_TO)
        }
        graph.connect(scene, a.id, b.id, ObjectRelationType.CONTAINS)
        graph.connect(scene, b.id, c.id, ObjectRelationType.CONTAINS)
        assertThrows(IllegalArgumentException::class.java) {
            graph.connect(scene, c.id, a.id, ObjectRelationType.CONTAINS)
        }
    }

    @Test fun updatesStrengthAndEnabledStateWithoutLosingTheLink() {
        val (scene, a, b) = sceneWithObjects()
        val graph = ObjectRelationshipSystem()
        graph.connect(scene, a.id, b.id, ObjectRelationType.SUPPORTS, 0.25f, "brace")
        graph.connect(scene, a.id, b.id, ObjectRelationType.SUPPORTS, 0.9f, "reinforced")
        assertEquals(1, graph.allRelationships().size)
        assertEquals(0.9f, graph.find(a.id, b.id, ObjectRelationType.SUPPORTS)!!.strength, 0.0001f)
        assertTrue(graph.setEnabled(a.id, b.id, ObjectRelationType.SUPPORTS, false))
        assertTrue(graph.relatedObjects(scene, a.id).isEmpty())
        assertEquals(1, graph.relatedObjects(scene, a.id, includeDisabled = true).size)
    }

    @Test fun snapshotRestoreAndRemovalKeepGraphConsistent() {
        val (scene, a, b) = sceneWithObjects()
        val graph = ObjectRelationshipSystem()
        graph.connect(scene, a.id, b.id, ObjectRelationType.OWNS)
        val restored = ObjectRelationshipSystem(graph.snapshot())
        assertNotNull(restored.find(a.id, b.id, ObjectRelationType.OWNS))
        assertEquals(1, restored.removeObject(a.id))
        assertTrue(restored.allRelationships().isEmpty())
    }

    @Test fun pruneMissingObjectsRemovesStaleLinks() {
        val (scene, a, b) = sceneWithObjects()
        val graph = ObjectRelationshipSystem()
        graph.connect(scene, a.id, b.id, ObjectRelationType.CONNECTED_TO)
        scene.remove(b.id)
        assertEquals(1, graph.pruneMissingObjects(scene))
        assertTrue(graph.allRelationships().isEmpty())
    }
}
