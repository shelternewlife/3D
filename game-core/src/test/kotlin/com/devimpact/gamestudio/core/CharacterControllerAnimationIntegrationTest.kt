package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class CharacterControllerAnimationIntegrationTest {
    private fun riggedCharacter(): Pair<GameObjectScene,String> {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER,"Test Character")
        scene.setEditableMesh(character.id,MeshSculpting.createFromPrimitive(GameObjectType.CAPSULE))
        scene.generateAutoRig(character.id)
        listOf("Idle","Walk","Run","Jump").forEach { name ->
            scene.createRigAnimationClip(character.id,name,1f,30)
            scene.recordRigAnimationKeyframe(character.id,name,0f)
            scene.recordRigAnimationKeyframe(character.id,name,0.5f)
        }
        scene.createAnimationStateMachine(character.id,mapOf("Idle" to "Idle","Walk" to "Walk","Run" to "Run","Jump" to "Jump"))
        scene.enableCharacterController(character.id)
        return scene to character.id
    }

    @Test fun movementInputDrivesTransformAndAnimationSpeedAutomatically() {
        val (scene,id)=riggedCharacter()
        scene.setCharacterMoveInput(id,0.5f,0f)
        repeat(20) {
            scene.advanceCharacterControllers(0.05f)
            scene.advanceRigAnimations(0.05f)
        }
        val character=scene.find(id)!!
        assertTrue(character.transform.position.x > 0.5f)
        assertTrue((character.animationStateMachine!!.parameters["speed"] ?: 0f) > 0.1f)
        assertEquals(0.5f,character.animationStateMachine!!.parameters["directionX"]!!,0.05f)
        assertEquals("Walk",character.animationStateMachine!!.currentState)
    }

    @Test fun jumpAndGravityUpdateGroundedStateAndStateMachine() {
        val (scene,id)=riggedCharacter()
        assertTrue(scene.requestCharacterJump(id))
        scene.advanceCharacterControllers(0.05f)
        scene.advanceRigAnimations(0.05f)
        val airborne=scene.find(id)!!
        assertFalse(airborne.characterControllerState!!.grounded)
        assertTrue(airborne.transform.position.y > 0f)
        assertEquals("Jump",airborne.animationStateMachine!!.currentState)
        repeat(80) {
            scene.advanceCharacterControllers(0.05f)
            scene.advanceRigAnimations(0.05f)
        }
        val landed=scene.find(id)!!
        assertTrue(landed.characterControllerState!!.grounded)
        assertTrue(landed.transform.position.y > 0f)
        val rig = landed.autoRig!!
        val leftFoot = rig.bones.indexOfFirst { it.name == "Foot_L" }
        assertTrue(landed.transform.position.y + AutoRigging.posedTail(rig,leftFoot).y >= -0.001f)
        assertEquals(1f,landed.animationStateMachine!!.parameters["grounded"]!!,0.001f)
    }

    @Test fun staticColliderBlocksHorizontalMovementAndCanProvideGroundHeight() {
        val scene=GameObjectScene()
        val character=scene.create(GameObjectType.CHARACTER,"Mover")
        scene.setEditableMesh(character.id,MeshSculpting.createFromPrimitive(GameObjectType.CAPSULE))
        scene.enableCharacterController(character.id)
        val wall=scene.create(GameObjectType.CUBE,"Wall")
        scene.setTransform(wall.id,ObjectTransform(Float3(0.6f,0.5f,0f)))
        scene.setCharacterMoveInput(character.id,1f,0f)
        repeat(30) { scene.advanceCharacterControllers(0.05f) }
        assertTrue(scene.find(character.id)!!.transform.position.x < 0.3f)
    }

    @Test fun controllerAndFootIkSampleElevatedTriangleMeshGround() {
        val scene=GameObjectScene()
        val platform=scene.create(GameObjectType.PLANE,"Raised Platform")
        scene.setEditableMesh(platform.id,MeshSculpting.createFromPrimitive(GameObjectType.PLANE))
        scene.setTransform(platform.id,ObjectTransform(Float3(0f,0.25f,0f)))
        val character=scene.create(GameObjectType.CHARACTER,"Grounded Character")
        scene.setEditableMesh(character.id,MeshSculpting.createFromPrimitive(GameObjectType.CAPSULE))
        scene.generateAutoRig(character.id)
        scene.enableCharacterController(character.id)
        val rig=scene.find(character.id)!!.autoRig!!
        val foot=rig.bones.indexOfFirst { it.name=="Foot_L" }
        val worldFootY=scene.find(character.id)!!.transform.position.y+AutoRigging.posedTail(rig,foot).y
        assertEquals(0.25f,worldFootY,0.03f)
    }

    @Test fun footIkStoresWorldSpaceStanceAnchorsAndSurvivesSerialization() {
        val (scene,id)=riggedCharacter()
        scene.enableCharacterController(id,FootIkSettings(enabled=true,weight=1f))
        scene.setCharacterMoveInput(id,1f,0f)
        repeat(4) {
            scene.advanceCharacterControllers(0.05f)
            scene.advanceRigAnimations(0.05f)
        }
        val firstAnchor=scene.find(id)!!.footPlantState!!.leftAnchorWorld
            ?: scene.find(id)!!.footPlantState!!.rightAnchorWorld
            ?: error("Foot IK did not create a stance anchor.")
        repeat(2) {
            scene.advanceCharacterControllers(0.05f)
            scene.advanceRigAnimations(0.05f)
        }
        val character=scene.find(id)!!
        val retainedAnchor=character.footPlantState!!.leftAnchorWorld ?: character.footPlantState!!.rightAnchorWorld
        assertEquals(firstAnchor,retainedAnchor)
        assertTrue(character.footIkSettings!!.enabled)
        val contact=character.footPlantState!!.leftContact ?: character.footPlantState!!.rightContact
            ?: error("Foot contact detector did not report a physical surface hit.")
        assertTrue(contact.distance <= character.footIkSettings!!.contactTolerance)
        assertTrue(contact.normalWorld.y > 0.5f)
        assertTrue(contact.surfaceId.isNotBlank())
        assertTrue(character.animationStateMachine!!.parameters["leftFootContact"] == 1f ||
            character.animationStateMachine!!.parameters["rightFootContact"] == 1f)
        val encoded=kotlinx.serialization.json.Json.encodeToString(GameObjectSceneDocument.serializer(),scene.document())
        val decoded=kotlinx.serialization.json.Json.decodeFromString(GameObjectSceneDocument.serializer(),encoded)
        val restored=decoded.objects.single { it.id==id }
        assertNotNull(restored.characterControllerState)
        assertNotNull(restored.footIkSettings)
        assertNotNull(restored.footPlantState)
        val restoredContact=restored.footPlantState!!.leftContact ?: restored.footPlantState!!.rightContact
            ?: error("Serialized foot contact was not restored.")
        assertEquals(contact.surfaceId,restoredContact.surfaceId)
        assertEquals(contact.pointWorld,restoredContact.pointWorld)
        assertEquals(contact.normalWorld,restoredContact.normalWorld)
    }
    @Test fun footContactDetectionReportsBothFeetAgainstRaisedMeshSurface() {
        val scene=GameObjectScene()
        val platform=scene.create(GameObjectType.PLANE,"Contact Platform")
        scene.setEditableMesh(platform.id,MeshSculpting.createFromPrimitive(GameObjectType.PLANE))
        scene.setTransform(platform.id,ObjectTransform(Float3(0f,0.3f,0f)))
        val character=scene.create(GameObjectType.CHARACTER,"Foot Probe Character")
        scene.setEditableMesh(character.id,MeshSculpting.createFromPrimitive(GameObjectType.CAPSULE))
        scene.generateAutoRig(character.id)
        scene.enableCharacterController(character.id,FootIkSettings(enabled=true,weight=1f))
        scene.advanceRigAnimations(1f/60f)

        val state=scene.find(character.id)!!.footPlantState!!
        val left=state.leftContact ?: error("Left foot did not detect the platform.")
        val right=state.rightContact ?: error("Right foot did not detect the platform.")
        assertEquals(platform.id,left.surfaceId)
        assertEquals(platform.id,right.surfaceId)
        assertEquals(0.3f,left.pointWorld.y,0.025f)
        assertEquals(0.3f,right.pointWorld.y,0.025f)
        assertTrue(left.normalWorld.y > 0.99f)
        assertTrue(right.normalWorld.y > 0.99f)
        assertTrue(state.leftPlanted && state.rightPlanted)
    }

    @Test fun footContactRejectsSurfacesSteeperThanConfiguredWalkableSlope() {
        val scene=GameObjectScene()
        val platform=scene.create(GameObjectType.PLANE,"Steep Surface")
        scene.setEditableMesh(platform.id,MeshSculpting.createFromPrimitive(GameObjectType.PLANE))
        scene.setTransform(platform.id,ObjectTransform(Float3(0f,2f,0f),Float3(0f,0f,70f)))
        val character=scene.create(GameObjectType.CHARACTER,"Slope Probe Character")
        scene.setEditableMesh(character.id,MeshSculpting.createFromPrimitive(GameObjectType.CAPSULE))
        scene.generateAutoRig(character.id)
        scene.setTransform(character.id,ObjectTransform(Float3(0f,2.1f,0f)))
        scene.enableCharacterController(character.id,FootIkSettings(
            enabled=true,weight=1f,maximumSlopeDegrees=50f,probeDistance=0.3f
        ))
        scene.advanceRigAnimations(1f/60f)

        val state=scene.find(character.id)!!.footPlantState!!
        assertNull(state.leftContact)
        assertNull(state.rightContact)
        assertFalse(state.leftPlanted)
        assertFalse(state.rightPlanted)
    }

    @Test fun idleFeetRemainPlantedAcrossRepeatedStandingFrames() {
        val (scene,id)=riggedCharacter()
        scene.enableCharacterController(id,FootIkSettings(enabled=true,weight=1f))
        scene.advanceCharacterControllers(1f/60f)
        repeat(3) { scene.advanceRigAnimations(1f/60f) }
        val initial=scene.find(id)!!.footPlantState!!
        val leftAnchor=initial.leftAnchorWorld ?: error("Standing left foot was not locked.")
        val rightAnchor=initial.rightAnchorWorld ?: error("Standing right foot was not locked.")
        repeat(30) { scene.advanceRigAnimations(1f/60f) }
        val final=scene.find(id)!!.footPlantState!!
        assertTrue(final.leftPlanted && final.rightPlanted)
        assertEquals(leftAnchor,final.leftAnchorWorld)
        assertEquals(rightAnchor,final.rightAnchorWorld)
        assertNotNull(final.leftContact)
        assertNotNull(final.rightContact)
    }

    @Test fun plantedFootRemainsInWorldSpaceWhenCharacterRootMovesSlightly() {
        val (scene,id)=riggedCharacter()
        scene.enableCharacterController(id,FootIkSettings(enabled=true,weight=1f,maxCorrection=0.6f))
        scene.advanceCharacterControllers(1f/60f)
        scene.advanceRigAnimations(1f/60f)
        val before=scene.find(id)!!
        val anchor=before.footPlantState!!.leftAnchorWorld ?: error("Left stance foot was not locked.")
        val footIndex=before.autoRig!!.bones.indexOfFirst { it.name=="Foot_L" }
        val beforeFoot=AutoRigging.posedTail(before.autoRig!!,footIndex)
        assertEquals(anchor.x,before.transform.position.x+beforeFoot.x,0.025f)
        val moved=before.transform.copy(position=Float3(before.transform.position.x+0.04f,before.transform.position.y+0.06f,before.transform.position.z))
        scene.setTransform(id,moved)
        scene.advanceRigAnimations(1f/60f)
        val after=scene.find(id)!!
        val afterAnchor=after.footPlantState!!.leftAnchorWorld
        val afterFoot=AutoRigging.posedTail(after.autoRig!!,footIndex)
        assertEquals(anchor,afterAnchor)
        assertEquals(anchor.x,after.transform.position.x+afterFoot.x,0.025f)
        assertEquals(anchor.y,after.transform.position.y+afterFoot.y,0.025f)
        assertEquals(anchor.z,after.transform.position.z+afterFoot.z,0.025f)
    }

    @Test fun footHeightAdaptsToSlopedTerrainWithHeelCenterToeProbes() {
        val scene=GameObjectScene()
        val terrain=scene.create(GameObjectType.TERRAIN,"Sloped Foot Terrain")
        val base=MeshSculpting.createFromPrimitive(GameObjectType.PLANE,4)
        val slope=base.copy(vertices=base.vertices.map { point ->
            Float3(point.x,point.x*0.25f,point.z)
        })
        scene.setEditableMesh(terrain.id,slope)
        scene.setTransform(terrain.id,ObjectTransform(Float3(0f,0.15f,0f)))

        val character=scene.create(GameObjectType.CHARACTER,"Terrain Walker")
        scene.setEditableMesh(character.id,MeshSculpting.createFromPrimitive(GameObjectType.CAPSULE))
        scene.generateAutoRig(character.id)
        scene.enableCharacterController(character.id,FootIkSettings(
            enabled=true,weight=1f,terrainProbeRadius=0.12f,soleOffset=0.025f
        ))
        scene.advanceRigAnimations(1f/60f)

        val result=scene.find(character.id)!!
        val left=result.footPlantState!!.leftContact ?: error("Left foot did not sample sloped terrain.")
        val right=result.footPlantState!!.rightContact ?: error("Right foot did not sample sloped terrain.")
        assertEquals(terrain.id,left.surfaceId)
        assertEquals(terrain.id,right.surfaceId)
        assertEquals(0.15f+left.pointWorld.x*0.25f,left.pointWorld.y,0.015f)
        assertEquals(0.15f+right.pointWorld.x*0.25f,right.pointWorld.y,0.015f)
        assertTrue(left.normalWorld.x < -0.1f)
        assertTrue(right.normalWorld.x < -0.1f)
        assertTrue(result.footPlantState!!.leftPlanted && result.footPlantState!!.rightPlanted)
    }

    @Test fun terrainProbeRadiusIsValidatedAndCanBeDisabledForPointSampling() {
        assertEquals(0f,FootIkSettings(terrainProbeRadius=0f).terrainProbeRadius,0f)
        assertEquals(0.075f,FootIkSettings().terrainProbeRadius,0f)
        assertThrows(IllegalArgumentException::class.java) {
            FootIkSettings(terrainProbeRadius=0.3f)
        }
    }

    @Test fun characterControllerClimbsWalkableStepAndDescendsBackToGround() {
        val scene=GameObjectScene()
        val character=scene.create(GameObjectType.CHARACTER,"Stair Walker")
        scene.enableCharacterController(character.id)
        val step=scene.create(GameObjectType.CUBE,"Low Step")
        scene.setTransform(step.id,ObjectTransform(
            position=Float3(0.6f,0.1f,0f),scale=Float3(0.5f,0.2f,2f)
        ))
        scene.setCharacterMoveInput(character.id,1f,0f)

        var highestRootY=scene.find(character.id)!!.transform.position.y
        repeat(3) {
            scene.advanceCharacterControllers(0.05f)
            highestRootY=maxOf(highestRootY,scene.find(character.id)!!.transform.position.y)
        }
        assertTrue("Controller should step onto a 0.2-unit stair.",highestRootY>1.05f)
        repeat(12) { scene.advanceCharacterControllers(0.05f) }
        val descended=scene.find(character.id)!!
        assertTrue(descended.transform.position.x>1.5f)
        assertEquals(0.9f,descended.transform.position.y,0.035f)
        assertTrue(descended.characterControllerState!!.grounded)
    }

    @Test fun characterControllerBlocksStepsAboveConfiguredStepHeight() {
        val scene=GameObjectScene()
        val character=scene.create(GameObjectType.CHARACTER,"Blocked Stair Walker")
        scene.enableCharacterController(character.id)
        val tallStep=scene.create(GameObjectType.CUBE,"Unclimbable Step")
        scene.setTransform(tallStep.id,ObjectTransform(
            position=Float3(0.6f,0.3f,0f),scale=Float3(0.5f,0.6f,2f)
        ))
        scene.setCharacterMoveInput(character.id,1f,0f)
        repeat(12) { scene.advanceCharacterControllers(0.05f) }
        val blocked=scene.find(character.id)!!
        assertTrue("A 0.6-unit obstacle must exceed the default 0.35 step limit.",blocked.transform.position.x<0.3f)
        assertEquals(0.9f,blocked.transform.position.y,0.035f)
    }

    @Test fun characterControllerFollowsWalkableTriangleMeshSlope() {
        val scene=GameObjectScene()
        val slope=scene.create(GameObjectType.PLANE,"Walkable Slope")
        val base=MeshSculpting.createFromPrimitive(GameObjectType.PLANE,8)
        scene.setEditableMesh(slope.id,base.copy(vertices=base.vertices.map { p ->
            Float3(p.x,p.x,p.z)
        }))
        scene.setTransform(slope.id,ObjectTransform(scale=Float3(4f,1f,4f)))
        val character=scene.create(GameObjectType.CHARACTER,"Slope Walker")
        scene.enableCharacterController(character.id)
        scene.setCharacterMoveInput(character.id,1f,0f)
        repeat(6) { scene.advanceCharacterControllers(0.05f) }
        val moved=scene.find(character.id)!!
        assertTrue(moved.transform.position.x>0.8f)
        assertTrue("Root height should track the rising ground.",moved.transform.position.y>1.05f)
        assertTrue(moved.characterControllerState!!.grounded)
    }

    @Test fun characterControllerRejectsSlopeSteeperThanWalkableLimit() {
        val scene=GameObjectScene()
        val slope=scene.create(GameObjectType.PLANE,"Unwalkable Slope")
        val base=MeshSculpting.createFromPrimitive(GameObjectType.PLANE,8)
        scene.setEditableMesh(slope.id,base.copy(vertices=base.vertices.map { p ->
            Float3(p.x,p.x*6f,p.z)
        }))
        scene.setTransform(slope.id,ObjectTransform(scale=Float3(4f,1f,4f)))
        val character=scene.create(GameObjectType.CHARACTER,"Slope Limit Walker")
        scene.enableCharacterController(character.id)
        scene.setCharacterMoveInput(character.id,1f,0f)
        repeat(8) { scene.advanceCharacterControllers(0.05f) }
        val stopped=scene.find(character.id)!!
        assertTrue("A slope above 50 degrees must not be traversed uphill.",stopped.transform.position.x<0.3f)
        assertTrue("The controller should remain supported and slide downhill.",stopped.characterControllerState!!.grounded)
        assertTrue("Gravity projected onto this rising +X slope should slide toward -X.",stopped.transform.position.x<0f)
        assertTrue("The root must continue following the sloped surface while sliding.",stopped.transform.position.y<0.9f)
    }

    @Test fun characterTraversalSettingsRejectInvalidStepAndSlopeValues() {
        assertEquals(0.35f,CharacterComponent().stepHeight,0f)
        assertEquals(0.55f,CharacterComponent().stepDownDistance,0f)
        assertThrows(IllegalArgumentException::class.java) { CharacterComponent(stepHeight=1.5f) }
        assertThrows(IllegalArgumentException::class.java) { CharacterComponent(stepDownDistance=-0.1f) }
        assertThrows(IllegalArgumentException::class.java) { CharacterComponent(maximumSlopeDegrees=90f) }
    }

    @Test fun characterTraversalSettingsCanBeChangedOnTheLiveSceneObject() {
        val scene=GameObjectScene()
        val character=scene.create(GameObjectType.CHARACTER,"Configurable Traverser")
        val configured=CharacterComponent(
            height=2f,radius=0.4f,stepHeight=0.5f,stepDownDistance=0.7f,maximumSlopeDegrees=45f
        )
        scene.setCharacterSettings(character.id,configured)
        val updated=scene.find(character.id)!!
        assertEquals(configured,updated.character)
        assertEquals(0.4f,updated.collider!!.radius,0f)
        assertEquals(2f,updated.collider!!.height,0f)
    }

    @Test fun gaitPhaseAdvancesFromActualGroundDistanceAndAlternatesFootStance() {
        val (scene,id)=riggedCharacter()
        val initial=scene.find(id)!!.characterControllerState!!.gaitPhase
        scene.setCharacterMoveInput(id,1f,0f)
        repeat(8) {
            scene.advanceCharacterControllers(0.05f)
            scene.advanceRigAnimations(0.05f)
        }
        val character=scene.find(id)!!
        val state=character.characterControllerState!!
        assertTrue("Gait phase must advance from actual displacement.",state.gaitPhase>initial)
        assertTrue("The animation graph must expose the distance-driven gait phase.",
            (character.animationStateMachine!!.parameters["gaitPhase"] ?: 0f)>initial)
        val left=character.animationStateMachine!!.parameters["leftFootStance"]!!
        val right=character.animationStateMachine!!.parameters["rightFootStance"]!!
        assertTrue("Walking must alternate stance and swing between the two feet.",left!=right)
    }

    @Test fun walkClipPlaybackRateTracksActualCharacterSpeed() {
        val (scene,id)=riggedCharacter()
        scene.setCharacterSettings(id,CharacterComponent(moveSpeed=3f,gaitReferenceSpeed=1.5f))
        scene.setCharacterMoveInput(id,0.5f,0f)
        repeat(24) {
            scene.advanceCharacterControllers(0.05f)
            scene.advanceRigAnimations(0.05f)
        }
        val character=scene.find(id)!!
        val actualSpeed=kotlin.math.sqrt(
            character.characterControllerState!!.velocity.x*character.characterControllerState!!.velocity.x+
                character.characterControllerState!!.velocity.z*character.characterControllerState!!.velocity.z
        )
        assertTrue(actualSpeed>1f)
        assertEquals(actualSpeed/1.5f,character.rigAnimation!!.speed,0.08f)
        assertEquals("Walk",character.animationStateMachine!!.currentState)
    }

    @Test fun gaitConfigurationRejectsInvalidStrideAndStanceValues() {
        assertEquals(1.4f,CharacterComponent().strideLength,0f)
        assertEquals(2f,CharacterComponent().gaitReferenceSpeed,0f)
        assertEquals(0.62f,CharacterComponent().stanceRatio,0f)
        assertThrows(IllegalArgumentException::class.java) { CharacterComponent(strideLength=0.1f) }
        assertThrows(IllegalArgumentException::class.java) { CharacterComponent(gaitReferenceSpeed=0f) }
        assertThrows(IllegalArgumentException::class.java) { CharacterComponent(stanceRatio=0.9f) }
        assertThrows(IllegalArgumentException::class.java) { CharacterControllerState(gaitPhase=1.2f) }
    }

    @Test fun locomotionTransitionsBlendWalkRunAndIdleWithSpeedHysteresis() {
        val (scene,id)=riggedCharacter()
        scene.setCharacterMoveInput(id,0.7f,0f)
        repeat(24) {
            scene.advanceCharacterControllers(0.05f)
            scene.advanceRigAnimations(0.05f)
        }
        assertEquals("Walk",scene.find(id)!!.animationStateMachine!!.currentState)

        scene.setCharacterMoveInput(id,1f,0f)
        repeat(24) {
            scene.advanceCharacterControllers(0.05f)
            scene.advanceRigAnimations(0.05f)
        }
        assertEquals("Run",scene.find(id)!!.animationStateMachine!!.currentState)

        // This speed lies in the hysteresis band: a running character stays in Run.
        scene.setCharacterMoveInput(id,0.75f,0f)
        repeat(8) {
            scene.advanceCharacterControllers(0.05f)
            scene.advanceRigAnimations(0.05f)
        }
        assertEquals("Run",scene.find(id)!!.animationStateMachine!!.currentState)

        scene.setCharacterMoveInput(id,0.6f,0f)
        repeat(24) {
            scene.advanceCharacterControllers(0.05f)
            scene.advanceRigAnimations(0.05f)
        }
        assertEquals("Walk",scene.find(id)!!.animationStateMachine!!.currentState)

        scene.setCharacterMoveInput(id,0f,0f)
        repeat(40) {
            scene.advanceCharacterControllers(0.05f)
            scene.advanceRigAnimations(0.05f)
        }
        assertEquals("Idle",scene.find(id)!!.animationStateMachine!!.currentState)
    }

    @Test fun jumpTransitionsThroughLandingBeforeReturningToLocomotion() {
        val (scene,id)=riggedCharacter()
        scene.setCharacterMoveInput(id,0.5f,0f)
        repeat(20) {
            scene.advanceCharacterControllers(0.05f)
            scene.advanceRigAnimations(0.05f)
        }
        assertEquals("Walk",scene.find(id)!!.animationStateMachine!!.currentState)
        assertTrue(scene.requestCharacterJump(id))
        scene.advanceCharacterControllers(0.05f)
        scene.advanceRigAnimations(0.05f)
        assertEquals("Jump",scene.find(id)!!.animationStateMachine!!.currentState)

        var sawLanding=false
        repeat(100) {
            scene.advanceCharacterControllers(0.05f)
            scene.advanceRigAnimations(0.05f)
            if(scene.find(id)!!.animationStateMachine!!.currentState=="Landing") sawLanding=true
        }
        assertTrue("Touchdown must enter the dedicated Landing state.",sawLanding)
        assertEquals("Walk",scene.find(id)!!.animationStateMachine!!.currentState)
        assertEquals(1f,scene.find(id)!!.animationStateMachine!!.parameters["grounded"]!!,0.001f)
    }

    @Test fun optionalLandingClipIsUsedForTheTouchdownState() {
        val (scene,id)=riggedCharacter()
        scene.createRigAnimationClip(id,"Landing",0.35f,30)
        val machine=scene.createAnimationStateMachine(id,mapOf(
            "Idle" to "Idle","Walk" to "Walk","Run" to "Run","Jump" to "Jump","Landing" to "Landing"
        ))
        assertEquals("Landing",machine.states.first { it.name=="Landing" }.clipName)
        assertFalse(machine.states.first { it.name=="Landing" }.loop)
        assertTrue(scene.requestCharacterJump(id))
        scene.advanceCharacterControllers(0.05f)
        scene.advanceRigAnimations(0.05f)
        var usedDedicatedLandingClip=false
        repeat(100) {
            scene.advanceCharacterControllers(0.05f)
            scene.advanceRigAnimations(0.05f)
            val character=scene.find(id)!!
            if(character.animationStateMachine!!.currentState=="Landing" &&
                character.rigAnimation!!.activeClip=="Landing") usedDedicatedLandingClip=true
        }
        assertTrue("The touchdown state must play the mapped Landing clip.",usedDedicatedLandingClip)
    }


    @Test fun characterBalanceTracksMassCenterSupportAndAccelerationLean() {
        val (scene,id)=riggedCharacter()
        scene.enableCharacterController(id,FootIkSettings(enabled=true,weight=1f))
        scene.setCharacterMoveInput(id,1f,0f)
        repeat(12) {
            scene.advanceCharacterControllers(0.05f)
            scene.advanceRigAnimations(0.05f)
        }
        val character=scene.find(id)!!
        val balance=character.characterBalanceState ?: error("Balance controller did not publish runtime state.")
        assertTrue(balance.initialized)
        assertTrue(balance.centerOfMassWorld.y>character.transform.position.y)
        assertTrue(balance.supportCenterWorld.y.isFinite())
        assertTrue(balance.stabilityMargin.isFinite())
        assertTrue("Acceleration must produce a counter-lean.",kotlin.math.abs(balance.leanRollDegrees)>0.1f)
        assertTrue(character.animationStateMachine!!.parameters.containsKey("stabilityMargin"))
        assertTrue(character.animationStateMachine!!.parameters.containsKey("centerOfMassY"))
    }

    @Test fun characterBalanceCanBeRetunedAndDisabledAtRuntime() {
        val (scene,id)=riggedCharacter()
        val tuning=CharacterBalanceSettings(maximumLeanDegrees=12f,response=14f,supportRadius=0.18f)
        scene.setCharacterBalanceSettings(id,tuning)
        assertEquals(tuning,scene.find(id)!!.characterBalanceSettings)
        scene.setCharacterMoveInput(id,1f,0f)
        repeat(10) {
            scene.advanceCharacterControllers(0.05f)
            scene.advanceRigAnimations(0.05f)
        }
        assertTrue(kotlin.math.abs(scene.find(id)!!.characterBalanceState!!.leanRollDegrees)<=12f)
        scene.setCharacterBalanceSettings(id,CharacterBalanceSettings(enabled=false))
        assertEquals(CharacterBalanceState(),scene.find(id)!!.characterBalanceState)
    }

    @Test fun characterBalanceSettingsRejectInvalidPhysicalRanges() {
        assertEquals(18f,CharacterBalanceSettings().maximumLeanDegrees,0f)
        assertThrows(IllegalArgumentException::class.java) { CharacterBalanceSettings(maximumLeanDegrees=60f) }
        assertThrows(IllegalArgumentException::class.java) { CharacterBalanceSettings(response=0f) }
        assertThrows(IllegalArgumentException::class.java) { CharacterBalanceSettings(supportRadius=0f) }
    }

}
