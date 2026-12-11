package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.*
import org.junit.Assert.*
import org.junit.Test

class CharacterValidationDiagnosticsTest {
    private fun mesh() = MeshSculpting.createFromPrimitive(GameObjectType.CUBE, 8)

    @Test fun validatesRealCharacterMeshAndAutoRig() {
        val mesh = mesh()
        val character = GameObject(
            name = "Validation Fixture",
            type = GameObjectType.CHARACTER,
            mesh = MeshComponent(GameObjectType.CUBE),
            editableMesh = mesh,
            autoRig = AutoRigging.generate(mesh)
        )
        val report = CharacterValidationEngine.validate(GameObjectSceneDocument(objects = listOf(character)), "test-document", 7L)
        assertEquals("test-document", report.documentId)
        assertEquals(7L, report.revision)
        assertTrue(report.checks.any { it.id == "mesh.geometry" && it.inspected == mesh.vertices.size })
        assertTrue(report.checks.any { it.id == "skeleton.autorig" })
        assertTrue(report.checks.any { it.id == "skinning.weights" })
        assertFalse(report.issues.any { it.code == "NO_EDITABLE_MESH" })
    }

    @Test fun reportsMissingParentAsAnActualDiagnostic() {
        val character = GameObject(
            name = "Broken Parent",
            type = GameObjectType.CHARACTER,
            mesh = MeshComponent(GameObjectType.CUBE),
            parentId = "missing-parent"
        )
        val report = CharacterValidationEngine.validate(GameObjectSceneDocument(objects = listOf(character)), "document", 2L)
        val issue = report.issues.single { it.code == "MISSING_PARENT" }
        assertEquals(DiagnosticSeverity.ERROR, issue.severity)
        assertEquals(character.id, issue.objectId)
        assertTrue(issue.evidence.contains("missing-parent"))
    }

    @Test fun reportsUnsupportedRigInsteadOfClaimingSuccess() {
        val character = GameObject(
            name = "Unrigged",
            type = GameObjectType.CHARACTER,
            mesh = MeshComponent(GameObjectType.CUBE)
        )
        val report = CharacterValidationEngine.validate(GameObjectSceneDocument(objects = listOf(character)), "document", 1L)
        assertTrue(report.issues.any { it.code == "NO_RIG_DATA" && it.severity == DiagnosticSeverity.NOT_VERIFIED })
        assertTrue(report.notVerifiable.any { it.contains("general body skeleton") })
    }

    @Test fun unrelatedFindingDoesNotFailSiblingValidatorInSameCategory() {
        val character = GameObject(
            name = "",
            type = GameObjectType.CHARACTER,
            mesh = MeshComponent(GameObjectType.CUBE),
            editableMesh = mesh()
        )
        val report = CharacterValidationEngine.validate(
            GameObjectSceneDocument(objects = listOf(character)),
            "validator-isolation",
            1L
        )
        assertTrue(report.issues.any { it.validatorId == "character.name" && it.code == "EMPTY_NAME" })
        assertEquals("PASS", report.checks.single { it.id == "character.ids" }.status)
    }

    @Test fun diagnosticReportCanBeSerializedAsJson() {
        val character = GameObject(
            name = "JSON",
            type = GameObjectType.CHARACTER,
            mesh = MeshComponent(GameObjectType.CUBE),
            editableMesh = mesh()
        )
        val report = CharacterValidationEngine.validate(GameObjectSceneDocument(objects = listOf(character)), "doc", 3L)
        val encoded = CharacterValidationEngine.encode(report)
        assertTrue(encoded.contains("\"documentId\": \"doc\""))
        assertTrue(encoded.contains("\"issues\""))
        assertTrue(encoded.contains("\"checks\""))
    }

    @Test fun facialBlendShapeBindMismatchIsReported() {
        val mesh = mesh()
        val character = GameObject(
            name = "Facial Bind Test",
            type = GameObjectType.CHARACTER,
            mesh = MeshComponent(GameObjectType.CUBE),
            editableMesh = mesh,
            facialBlendShapes = FacialBlendShapeComponent(
                bindVertexCount = mesh.vertices.size,
                targetDeltas = mapOf("smile" to List(mesh.vertices.size) { Float3() })
            )
        )
        val report = CharacterValidationEngine.validate(GameObjectSceneDocument(objects = listOf(character)), "facial-doc", 5L)
        assertTrue(report.issues.any { it.code == "FACIAL_BLEND_BIND_MISMATCH" })
        assertTrue(report.checks.any { it.id == "facial.blend-shapes" })
    }

    @Test fun validatorRegistryCoversEveryExecutedCheck() {
        val character = GameObject(
            name = "Registry Test",
            type = GameObjectType.CHARACTER,
            mesh = MeshComponent(GameObjectType.CUBE)
        )
        val report = CharacterValidationEngine.validate(GameObjectSceneDocument(objects = listOf(character)), "registry-doc", 1L)
        val registered = CharacterValidationValidatorRegistry.validators.map { it.id }.toSet()
        assertTrue(report.checks.all { it.id in registered })
        assertTrue(CharacterValidationValidatorRegistry.validators.any { it.id == "dependencies.references" })
    }
}
