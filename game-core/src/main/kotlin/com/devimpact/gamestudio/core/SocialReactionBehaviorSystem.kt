package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable
data class SocialBehaviorState(val lastProcessedReactionId:String?=null,val appliedReactionIds:Set<String> = emptySet())
/**
 * Turns persisted community reactions into physical NPC responses. Hostility/boYCOTT reactions
 * make registered community residents avoid the subject in world space; positive reactions do
 * not teleport or force friendship. Call after the population movement step.
 */
class SocialReactionBehaviorSystem(initial:SocialBehaviorState=SocialBehaviorState()) {
    private val applied=initial.appliedReactionIds.toMutableSet()
    fun snapshot()=SocialBehaviorState(applied.maxOrNull(),applied.toSet())
    fun advance(scene:GameObjectScene,movement:PopulationMovementSystem,society:SocietySystem,
                social:SocialOrganizationSystem,deltaSeconds:Float):List<String> {
        require(deltaSeconds.isFinite()&&deltaSeconds in 0f..2f)
        val events=mutableListOf<String>()
        social.snapshot().reactions.filter{it.id !in applied}.forEach{reaction->
            val subject=scene.find(reaction.subjectId)
            if(subject!=null&&subject.active&&reaction.kind in setOf(SocialReactionKind.HOSTILITY,SocialReactionKind.BOYCOTT,SocialReactionKind.CAUTION)) {
                society.community(reaction.communityId)?.members?.forEach{member->
                    if(member.characterId!=reaction.subjectId) {
                        val resident=scene.find(member.characterId)
                        if(resident!=null&&resident.active&&resident.character!=null) {
                            if(movement.agents().none{it.objectId==resident.id})movement.registerResident(resident.id)
                            val from=subject.transform.position;val at=resident.transform.position
                            val dx=at.x-from.x;val dz=at.z-from.z
                            val length=sqrt(dx*dx+dz*dz).coerceAtLeast(0.001f)
                            val distance=if(reaction.kind==SocialReactionKind.HOSTILITY)18f else 9f
                            movement.setDestination(resident.id,Float3(at.x+dx/length*distance,at.y,at.z+dz/length*distance),speed=if(reaction.kind==SocialReactionKind.HOSTILITY)2.4f else 1.4f)
                            events+="SOCIAL_AVOIDANCE:"+resident.id+":"+reaction.subjectId
                        }
                    }
                }
            }
            applied+=reaction.id
        }
        return events
    }
}
