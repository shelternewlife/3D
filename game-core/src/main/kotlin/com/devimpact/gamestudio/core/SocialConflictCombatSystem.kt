package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable
data class SocialCombatant(
    val conflictId:String,
    val organizationId:String,
    val characterId:String,
    val weaponInstanceId:String,
    val health:CharacterHealthState,
    val damageDealt:Float=0f
) {
    init { require(conflictId.isNotBlank()&&organizationId.isNotBlank()&&characterId.isNotBlank()&&weaponInstanceId.isNotBlank()&&damageDealt.isFinite()&&damageDealt>=0f) }
}
@Serializable
data class SocialConflictCombatSnapshot(
    val weaponState:WeaponBattleState=WeaponBattleState(),
    val combatants:List<SocialCombatant> = emptyList(),
    val resolvedConflictIds:Set<String> = emptySet()
) {
    init { require(combatants.map{it.characterId}.distinct().size==combatants.size) }
}
data class SocialCombatUpdate(val snapshot:SocialConflictCombatSnapshot,val weaponEvents:List<WeaponEvent>,val healthEvents:List<HealthEvent>,val resolvedConflicts:List<SocialConflict>)

/**
 * Converts organizational conflicts into scene combat. Combatants navigate to opponents,
 * fire real WeaponSystem weapons, consume ammunition, reload, receive anatomical injuries,
 * and can be killed. Conflict score is derived from actual hit damage, never manual effort.
 */
class SocialConflictCombatSystem(initial:SocialConflictCombatSnapshot=SocialConflictCombatSnapshot(), private val equipment:InfantryEquipmentSystem=InfantryEquipmentSystem()) {
    private var weapons=initial.weaponState
    private val combatants=linkedMapOf<String,SocialCombatant>().apply{initial.combatants.forEach{put(it.characterId,it)}}
    private val resolved=initial.resolvedConflictIds.toMutableSet()
    fun snapshot()=SocialConflictCombatSnapshot(weapons,combatants.values.toList(),resolved.toSet())
    fun combatant(characterId:String)=combatants[characterId]

    fun enlist(scene:GameObjectScene,organizations:SocialOrganizationSystem,conflictId:String,organizationId:String,
               characterId:String,weaponDefinitionId:String="sidearm",armor:Float=0f):SocialCombatant {
        val conflict=organizations.snapshot().conflicts.firstOrNull{it.id==conflictId&&it.status==SocialConflictStatus.ACTIVE}
            ?:error("Active social conflict does not exist.")
        require(organizationId==conflict.aggressorOrganizationId||organizationId==conflict.defenderOrganizationId)
        require(organizations.membership(organizationId,characterId)!=null){"Combatant must belong to the organization."}
        val character=scene.find(characterId)?:error("Combatant scene object is missing.")
        require(character.active&&character.character!=null&&character.type==GameObjectType.CHARACTER)
        require(characterId !in combatants)
        val definition=WeaponCatalog.find(weaponDefinitionId)?:error("Weapon definition does not exist.")
        val weaponId="social-conflict:$conflictId:$characterId"
        weapons=WeaponSystem.registerHealth(weapons,characterId,100f,(armor+equipment.armorRating(characterId)).coerceAtMost(0.8f))
        weapons=WeaponSystem.equip(weapons,weaponId,characterId,definition)
        val participant=SocialCombatant(conflictId,organizationId,characterId,weaponId,HealthInjuryDiseaseSystem.create(characterId))
        combatants[characterId]=participant
        return participant
    }

    fun remove(characterId:String):Boolean {
        val removed=combatants.remove(characterId)?:return false
        weapons=weapons.copy(weapons=weapons.weapons-removed.weaponInstanceId,health=weapons.health- characterId)
        return true
    }

    fun advance(scene:GameObjectScene,movement:PopulationMovementSystem,organizations:SocialOrganizationSystem,deltaSeconds:Float):SocialCombatUpdate {
        equipment.hydrate(scene)
        require(deltaSeconds.isFinite()&&deltaSeconds in 0f..2f)
        val weaponEvents=mutableListOf<WeaponEvent>()
        val healthEvents=mutableListOf<HealthEvent>()
        val resolvedNow=mutableListOf<SocialConflict>()
        val activeConflicts=organizations.snapshot().conflicts.filter{it.status==SocialConflictStatus.ACTIVE}
        activeConflicts.forEach { conflict ->
            val roster=combatants.values.filter{it.conflictId==conflict.id}
            roster.forEach { fighter ->
                val actor=scene.find(fighter.characterId)?:return@forEach
                if(!actor.active||!fighter.health.alive||weapons.health[fighter.characterId]?.eliminated==true)return@forEach
                val enemies=roster.filter{it.organizationId!=fighter.organizationId&&it.health.alive&&weapons.health[it.characterId]?.eliminated!=true}
                    .mapNotNull{enemy->scene.find(enemy.characterId)?.takeIf{it.active}?.let{enemy to it}}
                    .filter{(_,target)->equipment==null||equipment.perceive(scene,fighter.characterId,target.id).let{it.visible||it.audible}}
                val target=enemies.minByOrNull{distance(actor.transform.position,it.second.transform.position)}?:return@forEach
                val targetPosition=target.second.transform.position
                val range=weapons.weapons[fighter.weaponInstanceId]?.definition?.maximumRange?:2.8f
                val distance=distance(actor.transform.position,targetPosition)
                val canSeeTarget=equipment.perceive(scene,fighter.characterId,target.second.id).visible
                if(distance>range*0.82f||!canSeeTarget) {
                    if(movement.agents().none{it.objectId==fighter.characterId})movement.registerResident(fighter.characterId)
                    movement.setDestination(fighter.characterId,targetPosition,speed=2.6f)
                } else {
                    movement.clearDestination(fighter.characterId)
                    val direction=Float3(targetPosition.x-actor.transform.position.x,targetPosition.y-actor.transform.position.y,targetPosition.z-actor.transform.position.z)
                    val weapon=weapons.weapons[fighter.weaponInstanceId]
                    if(weapon!=null&&weapon.magazineAmmo==0&&weapon.reserveAmmo>0&&weapon.reloadRemainingSeconds<=0f) {
                        val reload=WeaponSystem.reload(scene,weapons,fighter.weaponInstanceId);weapons=reload.state;weaponEvents+=reload.events
                    } else if(weapon!=null&&weapon.magazineAmmo>0&&weapon.reloadRemainingSeconds<=0f) {
                        val fired=WeaponSystem.fire(scene,weapons,fighter.weaponInstanceId,direction)
                        weapons=fired.state;weaponEvents+=fired.events
                    }
                }
            }
        }
        // Advance projectile travel and reload clocks in stable substeps.
        var remaining=deltaSeconds
        while(remaining>0f) {
            val step=remaining.coerceAtMost(0.25f)
            val update=WeaponSystem.advance(scene,weapons,step)
            weapons=update.state;weaponEvents+=update.events
            remaining-=step
        }
        weaponEvents.filter{it.type==WeaponEventType.HIT||it.type==WeaponEventType.DESTROYED}.forEach{hit->
            val targetId=hit.targetId?:return@forEach
            val target=combatants[targetId]?:return@forEach
            val health=HealthInjuryDiseaseSystem.applyCombatEvents(target.health,listOf(hit))
            healthEvents+=health.events
            combatants[targetId]=target.copy(health=health.state)
            if(!health.state.alive) { scene.find(targetId)?.active=false; movement.clearDestination(targetId) }
            val attacker=combatants.values.firstOrNull{it.weaponInstanceId==hit.weaponId||it.characterId==hit.sourceId}
            if(attacker!=null&&hit.amount>0f) {
                combatants[attacker.characterId]=attacker.copy(damageDealt=attacker.damageDealt+hit.amount)
                runCatching{organizations.contributeConflict(attacker.conflictId,attacker.organizationId,hit.amount)}
            }
        }
        activeConflicts.forEach{conflict->
            val sideA=combatants.values.filter{it.conflictId==conflict.id&&it.organizationId==conflict.aggressorOrganizationId}
            val sideB=combatants.values.filter{it.conflictId==conflict.id&&it.organizationId==conflict.defenderOrganizationId}
            if(sideA.isNotEmpty()&&sideB.isNotEmpty()) {
                val aliveA=sideA.any{it.health.alive&&weapons.health[it.characterId]?.eliminated!=true&&scene.find(it.characterId)?.active==true}
                val aliveB=sideB.any{it.health.alive&&weapons.health[it.characterId]?.eliminated!=true&&scene.find(it.characterId)?.active==true}
                if(aliveA.xor(aliveB)&&resolved.add(conflict.id)) resolvedNow+=organizations.resolveConflict(conflict.id)
            }
        }
        return SocialCombatUpdate(snapshot(),weaponEvents,healthEvents,resolvedNow)
    }
    private fun distance(a:Float3,b:Float3):Float {val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return sqrt(x*x+y*y+z*z)}
}
