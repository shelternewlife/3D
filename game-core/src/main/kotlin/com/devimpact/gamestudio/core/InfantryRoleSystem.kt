package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.min
import kotlin.math.sqrt

@Serializable
data class InfantryRoleSnapshot(
    val baseMoveSpeeds:Map<String,Float> = emptyMap(),
    val baseWeaponDefinitions:Map<String,WeaponDefinition> = emptyMap(),
    val markedTargets:Map<String,List<String>> = emptyMap()
) {
    init {
        require(baseMoveSpeeds.values.all{it.isFinite()&&it>0f})
        require(markedTargets.values.flatten().all{it.isNotBlank()})
    }
}
data class InfantryRoleAdvanceResult(
    val snapshot:InfantryRoleSnapshot,
    val battleState:WeaponBattleState,
    val healthStates:Map<String,CharacterHealthState>,
    val detectedTargets:Map<String,List<TargetCandidate>>,
    val events:List<String>
)

/**
 * Executes class-specific battlefield jobs against the real scene, weapon and persistent health state.
 * Returned health and battle states must be retained by the caller.
 */
class InfantryRoleSystem(initial:InfantryRoleSnapshot=InfantryRoleSnapshot()) {
    private val baseMoveSpeeds=initial.baseMoveSpeeds.toMutableMap()
    private val baseWeaponDefinitions=initial.baseWeaponDefinitions.toMutableMap()
    private val markedTargets=initial.markedTargets.mapValues{it.value.toMutableList()}.toMutableMap()

    fun advance(
        scene:GameObjectScene,
        teams:TeamSystem,
        squad:InfantrySquad,
        battleState:WeaponBattleState,
        healthStates:Map<String,CharacterHealthState>,
        deltaSeconds:Float,
        medicalRadius:Float=5f,
        medicalHealingPerSecond:Float=1.5f,
        supportArmorPerSecond:Float=1.25f,
        maximumSupportArmor:Float=30f,
        leaderCommandMultiplier:Float=1.1f,
        scoutDetectionRange:Float=180f,
        riflemanDamageMultiplier:Float=1.08f
    ):InfantryRoleAdvanceResult {
        require(deltaSeconds.isFinite()&&deltaSeconds in 0f..0.25f)
        require(medicalRadius.isFinite()&&medicalRadius in 0.5f..50f)
        require(medicalHealingPerSecond.isFinite()&&medicalHealingPerSecond in 0f..100f)
        require(supportArmorPerSecond.isFinite()&&supportArmorPerSecond in 0f..100f)
        require(maximumSupportArmor.isFinite()&&maximumSupportArmor in 0f..1000f)
        require(leaderCommandMultiplier.isFinite()&&leaderCommandMultiplier in 1f..2f)
        require(scoutDetectionRange.isFinite()&&scoutDetectionRange in 1f..2000f)
        require(riflemanDamageMultiplier.isFinite()&&riflemanDamageMultiplier in 1f..2f)

        val events=mutableListOf<String>()
        val nextHealth=healthStates.toMutableMap()
        var battle=battleState
        val detected=linkedMapOf<String,List<TargetCandidate>>()

        // Restore the baseline first so modifiers never compound across frames.
        baseMoveSpeeds.forEach{(id,speed)->scene.find(id)?.character?.moveSpeed=speed}
        baseWeaponDefinitions.forEach{(id,definition)->
            val weapon=battle.weapons[id]
            if(weapon!=null)battle=battle.copy(weapons=battle.weapons+(id to weapon.copy(definition=definition)))
        }

        val members=squad.members.mapNotNull{m->scene.find(m.characterId)?.takeIf{it.active&&it.character!=null}?.let{m to it}}
        val leader=members.firstOrNull{it.first.role==InfantryRole.LEADER}
        if(leader!=null){
            members.forEach{(_,obj)->
                val character=obj.character?:return@forEach
                baseMoveSpeeds.putIfAbsent(obj.id,character.moveSpeed)
                character.moveSpeed=(baseMoveSpeeds[obj.id]?:character.moveSpeed)*leaderCommandMultiplier
            }
            events.add("LEADER_COMMAND_AURA:"+leader.first.characterId)
        }

        members.filter{it.first.role==InfantryRole.MEDIC}.forEach{(medic,medicObject)->
            val position=medicObject.transform.position
            val patient=members.asSequence().filter{it.first.characterId!=medic.characterId}.mapNotNull{(member,obj)->
                val state=nextHealth[member.characterId]?:return@mapNotNull null
                if(!state.alive)return@mapNotNull null
                val p=obj.transform.position
                val dx=p.x-position.x;val dy=p.y-position.y;val dz=p.z-position.z
                val distance=sqrt(dx*dx+dy*dy+dz*dz)
                if(distance>medicalRadius)return@mapNotNull null
                Triple(member,obj,state)
            }.sortedByDescending{(_,_,state)->
                (state.maximumHealth-state.health)+state.injuries.filter{!it.resolved}.sumOf{it.severity.toDouble()}.toFloat()
            }.firstOrNull()
            if(patient!=null&&deltaSeconds>0f&&medicalHealingPerSecond>0f){
                val (member,_,state)=patient
                var treated=state
                val bleeding=treated.injuries.firstOrNull{!it.resolved&&it.bleedingPerHour>0f}
                if(bleeding!=null)treated=HealthInjuryDiseaseSystem.treatInjury(treated,bleeding.id,medicalHealingPerSecond*deltaSeconds*4f).state
                val healed=HealthInjuryDiseaseSystem.restoreHealth(treated,medicalHealingPerSecond*deltaSeconds)
                nextHealth[member.characterId]=healed.state
                events.add("MEDIC_TREATED:"+medic.characterId+":"+member.characterId)
            }
        }

        members.filter{it.first.role==InfantryRole.SUPPORT}.forEach{(support,_) ->
            if(deltaSeconds<=0f)return@forEach
            members.filter{it.first.characterId!=support.characterId}.forEach memberLoop@{(member,_) ->
                val health=battle.health[member.characterId]?:return@memberLoop
                if(!health.eliminated&&health.armor<maximumSupportArmor){
                    val replenished=min(maximumSupportArmor,health.armor+supportArmorPerSecond*deltaSeconds)
                    battle=battle.copy(health=battle.health+(member.characterId to health.copy(armor=replenished)))
                    if(replenished>health.armor)events.add("SUPPORT_ARMOR_REPLENISHED:"+member.characterId)
                }
            }
        }

        members.filter{it.first.role==InfantryRole.SCOUT}.forEach{(scout,_) ->
            val targets=teams.selectTargets(scene,scout.characterId,battle.health,scoutDetectionRange,32)
            detected[scout.characterId]=targets
            markedTargets[scout.characterId]=targets.map{it.objectId}.toMutableList()
            if(targets.isNotEmpty())events.add("SCOUT_TARGETS_MARKED:"+scout.characterId+":"+targets.size)
        }

        members.filter{it.first.role==InfantryRole.RIFLEMAN}.forEach{(rifleman,_) ->
            val weaponId=rifleman.weaponId?:return@forEach
            val weapon=battle.weapons[weaponId]?:return@forEach
            if(weapon.ownerId!=rifleman.characterId)return@forEach
            baseWeaponDefinitions.putIfAbsent(weaponId,weapon.definition)
            if(riflemanDamageMultiplier>1f){
                val tuned=weapon.definition.copy(damage=weapon.definition.damage*riflemanDamageMultiplier)
                battle=battle.copy(weapons=battle.weapons+(weaponId to weapon.copy(definition=tuned)))
                events.add("RIFLEMAN_COMBAT_TRAINING:"+rifleman.characterId)
            }
        }
        return InfantryRoleAdvanceResult(snapshot(),battle,nextHealth,detected,events)
    }

    fun markedTargets(scoutId:String):List<String> = markedTargets[scoutId]?.toList()?:emptyList()
    fun snapshot()=InfantryRoleSnapshot(baseMoveSpeeds.toMap(),baseWeaponDefinitions.toMap(),markedTargets.mapValues{it.value.toList()})
}
