package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable
enum class WildlifeKind { DEER, RABBIT, BOAR, FOX, DUCK }
@Serializable
enum class ForageKind { BERRY_BUSH, MUSHROOM, EDIBLE_ROOT, WILD_HERB }
@Serializable
data class WildlifeDefinition(
    val kind: WildlifeKind, val health: Float, val meatItemId: String, val meatYield: Int,
    val fleeRadius: Float = 9f, val fleeSpeed: Float = 3f
) {
    init {
        require(health.isFinite() && health > 0f && meatItemId.isNotBlank() && meatYield > 0)
        require(fleeRadius.isFinite() && fleeRadius > 0f && fleeSpeed.isFinite() && fleeSpeed >= 0f)
    }
}
@Serializable
data class WildlifeRecord(
    val id: String, val kind: WildlifeKind, val sceneObjectId: String,
    val alive: Boolean = true, val fleeing: Boolean = false, val respawnSeconds: Float = 0f, val carcassHarvested: Boolean = false,
    val trackProgressSeconds: Float = 0f
) {
    init { require(id.isNotBlank() && sceneObjectId.isNotBlank() && respawnSeconds.isFinite() && respawnSeconds >= 0f && trackProgressSeconds.isFinite() && trackProgressSeconds>=0f) }
}
@Serializable
data class ForageDefinition(
    val kind: ForageKind, val itemId: String, val yieldMin: Int, val yieldMax: Int,
    val respawnSeconds: Float
) {
    init { require(itemId.isNotBlank() && yieldMin > 0 && yieldMax >= yieldMin && respawnSeconds.isFinite() && respawnSeconds >= 0f) }
}
@Serializable
data class ForageNode(
    val id: String, val kind: ForageKind, val sceneObjectId: String,
    val position: Float3, val remaining: Int, val depletedSeconds: Float = 0f, val active: Boolean = true
) {
    init { require(id.isNotBlank() && sceneObjectId.isNotBlank() && remaining >= 0 && depletedSeconds.isFinite() && depletedSeconds >= 0f) }
}
@Serializable
enum class FishingLocationKind { RIVER, LAKE, POND, COAST, REEF, DEEP_SEA }

@Serializable
enum class FishingWeather { CLEAR, CLOUDY, RAIN, STORM }

@Serializable
data class FishingConditions(
    val waterTemperatureC:Float=18f,
    val currentSpeed:Float=0.2f,
    val waterClarity:Float=0.8f,
    val weather:FishingWeather=FishingWeather.CLEAR,
    val timeOfDayHour:Float=8f,
    val depthMetres:Float=3f
) {
    init { require(listOf(waterTemperatureC,currentSpeed,waterClarity,timeOfDayHour,depthMetres).all { it.isFinite() });require(currentSpeed>=0f && waterClarity in 0f..1f && timeOfDayHour in 0f..24f && depthMetres>=0f) }
    fun catchMultiplier(location:FishingLocationKind):Float {
        val clarity=0.55f+waterClarity*0.55f
        val current=(1f-currentSpeed/3f).coerceIn(0.35f,1.15f)
        val weatherFactor=when(weather){FishingWeather.CLEAR->1f;FishingWeather.CLOUDY->1.12f;FishingWeather.RAIN->1.08f;FishingWeather.STORM->0.35f}
        val timeFactor=if(timeOfDayHour in 5f..9f || timeOfDayHour in 17f..21f) 1.2f else 0.85f
        val temperatureFactor=(1f-kotlin.math.abs(waterTemperatureC-18f)/35f).coerceIn(0.4f,1f)
        val depthLimit=when(location){FishingLocationKind.RIVER->30f;FishingLocationKind.LAKE->100f;FishingLocationKind.POND->12f;FishingLocationKind.COAST->200f;FishingLocationKind.REEF->80f;FishingLocationKind.DEEP_SEA->1500f}
        val depthFactor=if(depthMetres<=depthLimit) 1f else 0.4f
        return (clarity*current*weatherFactor*timeFactor*temperatureFactor*depthFactor).coerceIn(0.15f,1.6f)
    }
}

@Serializable
data class FishingBaitDefinition(val itemId:String,val attractionMultiplier:Float,val preferredSpeciesIds:Set<String> = emptySet()) {
    init { require(itemId.isNotBlank() && attractionMultiplier.isFinite() && attractionMultiplier in 0.1f..3f && preferredSpeciesIds.none { it.isBlank() }) }
}

@Serializable
data class FishingSpot(
    val id: String, val sceneObjectId: String, val position: Float3,
    val fishItemId: String, val fishStock: Int, val maximumStock: Int,
    val biteSeconds: Float, val respawnSeconds: Float, val depletedSeconds: Float = 0f,
    val fishSpeciesId: String? = null, val habitatId: String? = null, val biomassPerCatchKg: Float = 0.5f,
    val locationKind:FishingLocationKind=FishingLocationKind.LAKE, val conditions:FishingConditions=FishingConditions()
) {
    init {
        require(id.isNotBlank() && sceneObjectId.isNotBlank() && fishItemId.isNotBlank())
        require(fishStock >= 0 && maximumStock > 0 && fishStock <= maximumStock)
        require(biteSeconds.isFinite() && biteSeconds > 0f && respawnSeconds.isFinite() && respawnSeconds >= 0f)
        require(depletedSeconds.isFinite() && depletedSeconds >= 0f)
        require((fishSpeciesId == null) == (habitatId == null) && biomassPerCatchKg.isFinite() && biomassPerCatchKg>0f)
    }
}
@Serializable
data class FishingSession(val characterId: String, val spotId: String, val elapsedSeconds: Float = 0f, val baitItemId: String? = null) {
    init { require(characterId.isNotBlank() && spotId.isNotBlank() && elapsedSeconds.isFinite() && elapsedSeconds >= 0f) }
}
@Serializable
data class HuntFoodInventory(val characterId: String, val items: Map<String, Int> = emptyMap()) {
    init { require(characterId.isNotBlank() && items.all { it.key.isNotBlank() && it.value > 0 }) }
}
@Serializable
data class WildlifeTrack(val id:String,val wildlifeId:String,val sceneObjectId:String,val position:Float3,val ageSeconds:Float=0f,val heading:Float3=Float3()) {
    init { require(id.isNotBlank() && wildlifeId.isNotBlank() && sceneObjectId.isNotBlank() && ageSeconds.isFinite() && ageSeconds>=0f) }
}
@Serializable
data class HuntGatherSnapshot(
    val wildlifeDefinitions: List<WildlifeDefinition> = emptyList(), val wildlife: List<WildlifeRecord> = emptyList(),
    val forageDefinitions: List<ForageDefinition> = emptyList(), val forageNodes: List<ForageNode> = emptyList(),
    val fishingSpots: List<FishingSpot> = emptyList(), val fishingSessions: List<FishingSession> = emptyList(),
    val inventories: List<HuntFoodInventory> = emptyList(), val tracks: List<WildlifeTrack> = emptyList(), val marineFish: MarineFishSnapshot = MarineFishSnapshot(), val marineFishElapsedSeconds: Float = 0f,
    val baitDefinitions:List<FishingBaitDefinition> = emptyList()
) {
    init {
        require(wildlifeDefinitions.map { it.kind }.distinct().size == wildlifeDefinitions.size)
        require(wildlife.map { it.id }.distinct().size == wildlife.size)
        require(forageDefinitions.map { it.kind }.distinct().size == forageDefinitions.size)
        require(forageNodes.map { it.id }.distinct().size == forageNodes.size)
        require(fishingSpots.map { it.id }.distinct().size == fishingSpots.size)
        require(fishingSessions.map { it.characterId }.distinct().size == fishingSessions.size)
        require(inventories.map { it.characterId }.distinct().size == inventories.size)
        require(tracks.map { it.id }.distinct().size == tracks.size)
        require(baitDefinitions.map { it.itemId }.distinct().size==baitDefinitions.size)
        require(marineFishElapsedSeconds.isFinite() && marineFishElapsedSeconds in 0f..86400f)
        require(wildlife.all { a -> wildlifeDefinitions.any { it.kind == a.kind } })
        require(forageNodes.all { n -> forageDefinitions.any { it.kind == n.kind } })
    }
}
data class HuntGatherResult(
    val inventory: HuntFoodInventory? = null, val wildlife: WildlifeRecord? = null,
    val forage: ForageNode? = null, val fishingSpot: FishingSpot? = null,
    val weaponOperation: WeaponOperation? = null, val survival: SurvivalNeedsUpdate? = null,
    val collected: Int = 0, val message: String
)

/** Scene-backed hunting, foraging, fishing and food consumption. Call advance from the world tick. */
class HuntingGatheringSystem(initial: HuntGatherSnapshot = HuntGatherSnapshot()) {
    private val wildlifeDefinitions = linkedMapOf<WildlifeKind, WildlifeDefinition>().apply { initial.wildlifeDefinitions.forEach { put(it.kind,it) } }
    private val wildlife = linkedMapOf<String, WildlifeRecord>().apply { initial.wildlife.forEach { put(it.id,it) } }
    private val forageDefinitions = linkedMapOf<ForageKind, ForageDefinition>().apply { initial.forageDefinitions.forEach { put(it.kind,it) } }
    private val forageNodes = linkedMapOf<String, ForageNode>().apply { initial.forageNodes.forEach { put(it.id,it) } }
    private val fishingSpots = linkedMapOf<String, FishingSpot>().apply { initial.fishingSpots.forEach { put(it.id,it) } }
    private val fishingSessions = linkedMapOf<String, FishingSession>().apply { initial.fishingSessions.forEach { put(it.characterId,it) } }
    private val inventories = linkedMapOf<String, HuntFoodInventory>().apply { initial.inventories.forEach { put(it.characterId,it) } }
    private val tracks = linkedMapOf<String,WildlifeTrack>().apply { initial.tracks.forEach { put(it.id,it) } }
    private val baitDefinitions = linkedMapOf<String,FishingBaitDefinition>().apply { initial.baitDefinitions.forEach { put(it.itemId,it) } }
    private var marineFishRuntime: MarineFishSystem? = initial.marineFish.takeIf { it.species.isNotEmpty() || it.habitats.isNotEmpty() }?.let(::MarineFishSystem)
    private var marineFishElapsedSeconds:Float = initial.marineFishElapsedSeconds

    fun bindMarineFishSimulation(system:MarineFishSystem) { marineFishRuntime=system }
    fun marineFishSimulation():MarineFishSystem? = marineFishRuntime
    fun tracksNear(position:Float3,radius:Float,maxAgeSeconds:Float=180f):List<WildlifeTrack> {
        require(radius.isFinite() && radius>0f && maxAgeSeconds.isFinite() && maxAgeSeconds>=0f)
        return tracks.values.filter { it.ageSeconds<=maxAgeSeconds && distanceSquared(it.position,position)<=radius*radius }.sortedBy { it.ageSeconds }
    }
    fun availableHuntingWeapons():List<WeaponDefinition> = WeaponCatalog.all().filter { it.weaponClass in setOf(WeaponClass.SIDEARM,WeaponClass.RIFLE,WeaponClass.SHOTGUN,WeaponClass.MARKSMAN,WeaponClass.SNIPER,WeaponClass.MELEE) }
    fun equipHuntingWeapon(state:WeaponBattleState,weaponId:String,ownerCharacterId:String,definition:WeaponDefinition=WeaponCatalog.find("rifle") ?: error("Hunting weapon catalog is unavailable.")):WeaponBattleState {
        require(definition.weaponClass in setOf(WeaponClass.SIDEARM,WeaponClass.RIFLE,WeaponClass.SHOTGUN,WeaponClass.MARKSMAN,WeaponClass.SNIPER,WeaponClass.MELEE)) { "This weapon is not configured as a hunting tool." }
        return WeaponSystem.equip(state,weaponId,ownerCharacterId,definition)
    }
    fun defineWildlife(definition: WildlifeDefinition) { require(definition.kind !in wildlifeDefinitions); wildlifeDefinitions[definition.kind]=definition }
    fun registerStandardWildlife() {
        val defaults=listOf(
            WildlifeDefinition(WildlifeKind.DEER,55f,"venison",5,14f,4f),
            WildlifeDefinition(WildlifeKind.RABBIT,18f,"rabbit_meat",2,7f,3.5f),
            WildlifeDefinition(WildlifeKind.BOAR,75f,"pork",6,10f,3f),
            WildlifeDefinition(WildlifeKind.FOX,30f,"wild_game",2,12f,4.5f),
            WildlifeDefinition(WildlifeKind.DUCK,24f,"duck_meat",2,9f,3f)
        )
        defaults.forEach { if(it.kind !in wildlifeDefinitions) wildlifeDefinitions[it.kind]=it }
    }
    fun defineForage(definition: ForageDefinition) { require(definition.kind !in forageDefinitions); forageDefinitions[definition.kind]=definition }
    fun wildlife(): List<WildlifeRecord> = wildlife.values.toList()
    fun forageNodes(): List<ForageNode> = forageNodes.values.toList()
    fun fishingSpots(): List<FishingSpot> = fishingSpots.values.toList()
    fun registerStandardBaits() {
        listOf(FishingBaitDefinition("worm_bait",1.35f),FishingBaitDefinition("minnow_bait",1.55f),FishingBaitDefinition("dough_bait",1.12f),FishingBaitDefinition("artificial_lure",1.28f)).forEach { baitDefinitions.putIfAbsent(it.itemId,it) }
    }
    fun defineBait(definition:FishingBaitDefinition) { require(definition.itemId !in baitDefinitions);baitDefinitions[definition.itemId]=definition }
    fun updateFishingConditions(spotId:String,conditions:FishingConditions) { val spot=fishingSpots[spotId] ?: error("Fishing spot does not exist.");fishingSpots[spotId]=spot.copy(conditions=conditions) }
    fun inventory(characterId: String): HuntFoodInventory = inventories[characterId] ?: HuntFoodInventory(characterId)

    fun removeItems(characterId:String,itemId:String,quantity:Int):HuntFoodInventory {
        require(quantity>0 && itemId.isNotBlank())
        val current=inventory(characterId)
        require((current.items[itemId]?:0)>=quantity) { "Not enough items: "+itemId }
        return current.copy(items=consume(current.items,itemId,quantity)).also { inventories[characterId]=it }
    }

    fun addItems(characterId: String, itemId: String, quantity: Int): HuntFoodInventory {
        require(characterId.isNotBlank() && itemId.isNotBlank() && quantity > 0)
        val next=inventory(characterId).let { it.copy(items=it.items+(itemId to ((it.items[itemId]?:0)+quantity))) }
        inventories[characterId]=next
        return next
    }

    fun spawnWildlife(scene: GameObjectScene, id: String, kind: WildlifeKind, position: Float3, scale: Float = 1f): WildlifeRecord {
        require(id.isNotBlank() && id !in wildlife && scale.isFinite() && scale in 0.2f..5f)
        requireFinite(position)
        val definition=wildlifeDefinitions[kind] ?: error("Wildlife definition is missing.")
        val obj=scene.create(GameObjectType.CAPSULE,"Wildlife: $kind")
        obj.transform=ObjectTransform(position=position,scale=Float3(scale,scale,scale))
        obj.material=MaterialComponent(animalColor(kind))
        obj.collider=ColliderComponent(shape=ColliderShape.CAPSULE,radius=0.45f*scale,height=1.2f*scale)
        val record=WildlifeRecord(id,kind,obj.id)
        wildlife[id]=record
        weaponHealth[obj.id]=definition.health
        return record
    }

    private val weaponHealth=mutableMapOf<String,Float>()
    fun registerWildlifeHealth(state: WeaponBattleState, scene: GameObjectScene): WeaponBattleState {
        var next=state
        wildlife.values.filter { it.alive }.forEach { record ->
            val obj=scene.find(record.sceneObjectId) ?: return@forEach
            if(record.sceneObjectId !in next.health) next=WeaponSystem.registerHealth(next,obj.id,weaponHealth[obj.id] ?: 100f)
        }
        return next
    }

    /** Uses the real weapon raycast, ammo, cooldown, hit and health pipeline. */
    fun hunt(scene: GameObjectScene, weaponState: WeaponBattleState, weaponId: String, wildlifeId: String): HuntGatherResult {
        val animal=wildlife[wildlifeId] ?: error("Wildlife does not exist.")
        require(animal.alive) { "Wildlife has already been harvested or removed." }
        val target=scene.find(animal.sceneObjectId) ?: error("Wildlife scene object is missing.")
        require(target.active)
        var state=registerWildlifeHealth(weaponState,scene)
        val direction=WeaponSystem.directionToTarget(scene,state,weaponId,target.id) ?: error("Target is outside weapon range.")
        val operation=WeaponSystem.fire(scene,state,weaponId,direction)
        state=operation.state
        val health=state.health[target.id]
        val eliminated=health?.eliminated==true
        val nextAnimal=if(eliminated) animal.copy(alive=false,fleeing=false) else animal
        wildlife[wildlifeId]=nextAnimal
        if(eliminated) { target.active=false; target.collider=target.collider?.copy(enabled=false) }
        return HuntGatherResult(wildlife=nextAnimal,weaponOperation=operation,message=if(eliminated) "Wildlife down; harvest the carcass." else "Shot resolved through weapon simulation.")
    }

    fun harvestCarcass(scene: GameObjectScene, characterId: String, wildlifeId: String, radius: Float = 3f): HuntGatherResult {
        val animal=wildlife[wildlifeId] ?: error("Wildlife does not exist.")
        require(!animal.alive && !animal.carcassHarvested) { "The animal must be hunted and its carcass must not already be harvested." }
        val obj=scene.find(animal.sceneObjectId) ?: error("Carcass object is missing.")
        require(distanceSquared(characterPosition(scene,characterId),obj.transform.position)<=radius*radius && radius.isFinite() && radius>0f)
        val definition=wildlifeDefinitions.getValue(animal.kind)
        val inv=addItems(characterId,definition.meatItemId,definition.meatYield)
        val harvested=animal.copy(carcassHarvested=true)
        wildlife[wildlifeId]=harvested
        obj.active=false;obj.collider=obj.collider?.copy(enabled=false)
        return HuntGatherResult(inventory=inv,wildlife=harvested,collected=definition.meatYield,message="Meat collected.")
    }

    fun spawnForage(scene: GameObjectScene,id:String,kind:ForageKind,position:Float3,scale:Float=1f):ForageNode {
        require(id.isNotBlank() && id !in forageNodes && scale.isFinite() && scale in 0.2f..5f)
        requireFinite(position)
        val definition=forageDefinitions[kind] ?: error("Forage definition is missing.")
        val obj=scene.create(GameObjectType.SPHERE,"Forage: $kind")
        obj.transform=ObjectTransform(position=position,scale=Float3(scale,scale,scale))
        obj.material=MaterialComponent(forageColor(kind))
        obj.collider=ColliderComponent(shape=ColliderShape.SPHERE,radius=0.5f*scale,height=scale)
        return ForageNode(id,kind,obj.id,position,definition.yieldMax).also { forageNodes[id]=it }
    }

    fun forage(scene:GameObjectScene,characterId:String,nodeId:String,quantity:Int=1,radius:Float=2.5f):HuntGatherResult {
        require(quantity>0 && radius.isFinite() && radius>0f)
        val node=forageNodes[nodeId] ?: error("Forage node does not exist.")
        require(node.active && node.remaining>0)
        require(distanceSquared(characterPosition(scene,characterId),node.position)<=radius*radius) { "Move closer to gather." }
        val definition=forageDefinitions.getValue(node.kind)
        val collected=minOf(quantity,node.remaining)
        val remaining=node.remaining-collected
        val next=node.copy(remaining=remaining,active=remaining>0)
        forageNodes[nodeId]=next
        scene.find(node.sceneObjectId)?.let { obj ->
            obj.active=remaining>0
            obj.collider=obj.collider?.copy(enabled=remaining>0)
        }
        val inv=addItems(characterId,definition.itemId,collected)
        return HuntGatherResult(inventory=inv,forage=next,collected=collected,message="Wild food gathered.")
    }

    fun createSpeciesFishingSpot(scene:GameObjectScene,id:String,position:Float3,habitatId:String,speciesId:String,fishItemId:String="fish_"+speciesId,biomassPerCatchKg:Float=0.5f,biteSeconds:Float=8f,locationKind:FishingLocationKind=FishingLocationKind.COAST,conditions:FishingConditions=FishingConditions()):FishingSpot {
        require(habitatId.isNotBlank() && speciesId.isNotBlank() && biomassPerCatchKg.isFinite() && biomassPerCatchKg>0f)
        val system=marineFishRuntime ?: error("Bind a marine fish population system before creating a species fishing spot.")
        require(system.snapshot().species.any { it.speciesId==speciesId } && system.snapshot().habitats.any { it.habitatId==habitatId })
        val base=createFishingSpot(scene,id,position,fishItemId,Int.MAX_VALUE,biteSeconds,0f)
        return base.copy(fishSpeciesId=speciesId,habitatId=habitatId,biomassPerCatchKg=biomassPerCatchKg,locationKind=locationKind,conditions=conditions).also { fishingSpots[id]=it }
    }

    fun createFishingSpot(scene:GameObjectScene,id:String,position:Float3,fishItemId:String="fish",
        stock:Int=12,biteSeconds:Float=8f,respawnSeconds:Float=30f,locationKind:FishingLocationKind=FishingLocationKind.LAKE,conditions:FishingConditions=FishingConditions()):FishingSpot {
        require(id.isNotBlank() && id !in fishingSpots && fishItemId.isNotBlank() && stock>0)
        requireFinite(position)
        val obj=scene.create(GameObjectType.SPHERE,"Fishing water: $id")
        obj.transform=ObjectTransform(position=position,scale=Float3(2f,0.12f,2f))
        obj.material=MaterialComponent(Float3(0.08f,0.34f,0.68f),metallic=0.1f,roughness=0.2f)
        obj.collider=ColliderComponent(shape=ColliderShape.BOX,radius=2f,height=0.2f,isTrigger=true)
        return FishingSpot(id,obj.id,position,fishItemId,stock,stock,biteSeconds,respawnSeconds,locationKind=locationKind,conditions=conditions).also { fishingSpots[id]=it }
    }

    fun startFishing(scene:GameObjectScene,characterId:String,spotId:String,baitItemId:String?=null,radius:Float=4f):FishingSession {
        require(radius.isFinite() && radius>0f)
        val spot=fishingSpots[spotId] ?: error("Fishing spot does not exist.")
        require(spot.fishStock>0) { "No fish are available at this spot." }
        require(distanceSquared(characterPosition(scene,characterId),spot.position)<=radius*radius) { "Move closer to the water." }
        require(characterId !in fishingSessions) { "Character is already fishing." }
        if(baitItemId!=null) {
            require(baitDefinitions.containsKey(baitItemId)) { "Unknown bait item; register a bait definition first." }
            val inv=inventory(characterId);require((inv.items[baitItemId]?:0)>0) { "No bait available." }
            inventories[characterId]=inv.copy(items=consume(inv.items,baitItemId,1))
        }
        return FishingSession(characterId,spotId,0f,baitItemId).also { fishingSessions[characterId]=it }
    }

    fun stopFishing(characterId:String):Boolean = fishingSessions.remove(characterId)!=null

    fun catchFish(scene:GameObjectScene,characterId:String,radius:Float=4f):HuntGatherResult {
        val session=fishingSessions[characterId] ?: error("Fishing has not started.")
        val spot=fishingSpots[session.spotId] ?: error("Fishing spot does not exist.")
        require(session.elapsedSeconds>=spot.biteSeconds) { "No bite yet; keep fishing." }
        require(spot.fishStock>0)
        require(distanceSquared(characterPosition(scene,characterId),spot.position)<=radius*radius) { "You moved too far from the fishing spot." }
        if(spot.fishSpeciesId!=null) {
            val population=marineFishRuntime ?: error("Marine fish population system is not bound.")
            val report=population.harvest(spot.habitatId!!,spot.fishSpeciesId,spot.biomassPerCatchKg)
            require(report.caughtKg>0f) { "This species is depleted in the selected habitat." }
        }
        val nextSpot=spot.copy(fishStock=if(spot.fishSpeciesId==null) spot.fishStock-1 else spot.fishStock)
        fishingSpots[spot.id]=nextSpot
        fishingSessions[characterId]=session.copy(elapsedSeconds=session.elapsedSeconds-spot.biteSeconds)
        val inv=addItems(characterId,spot.fishItemId,1)
        return HuntGatherResult(inventory=inv,fishingSpot=nextSpot,collected=1,message="Fish caught.")
    }

    fun consume(characterId:String,itemId:String,quantity:Int,survival:SurvivalNeedsState,nutritionPerItem:Float):Pair<HuntFoodInventory,SurvivalNeedsUpdate> {
        require(quantity>0 && nutritionPerItem.isFinite() && nutritionPerItem>0f)
        require(survival.characterId==characterId)
        val inv=inventory(characterId)
        require((inv.items[itemId]?:0)>=quantity) { "Not enough food." }
        val next=inv.copy(items=consume(inv.items,itemId,quantity))
        val update=SurvivalNeedsSystem.eat(survival,nutritionPerItem*quantity)
        inventories[characterId]=next
        return next to update
    }

    fun advance(scene:GameObjectScene,deltaSeconds:Float):List<WildlifeRecord> {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..60f)
        val changed=mutableListOf<WildlifeRecord>()
        wildlife.values.toList().forEach { animal ->
            if(!animal.alive) return@forEach
            val obj=scene.find(animal.sceneObjectId) ?: return@forEach
            val definition=wildlifeDefinitions.getValue(animal.kind)
            val nearest=scene.all().filter { it.active && it.type==GameObjectType.CHARACTER && it.character!=null }
                .map { it to distanceSquared(it.transform.position,obj.transform.position) }.minByOrNull { it.second }
            if(nearest!=null && nearest.second<definition.fleeRadius*definition.fleeRadius) {
                val dx=obj.transform.position.x-nearest.first.transform.position.x
                val dz=obj.transform.position.z-nearest.first.transform.position.z
                val length=sqrt(dx*dx+dz*dz).coerceAtLeast(0.001f)
                val distance=definition.fleeSpeed*deltaSeconds
                obj.transform=obj.transform.copy(position=obj.transform.position.copy(
                    x=obj.transform.position.x+dx/length*distance,z=obj.transform.position.z+dz/length*distance))
                val next=animal.copy(fleeing=true,trackProgressSeconds=animal.trackProgressSeconds+deltaSeconds);wildlife[animal.id]=next;changed+=next
                if(next.trackProgressSeconds>=0.8f) {
                    val trackPosition=Float3(obj.transform.position.x,obj.transform.position.y-0.35f,obj.transform.position.z)
                    val mark=scene.create(GameObjectType.CUBE,"Wildlife track: "+animal.id)
                    mark.transform=ObjectTransform(position=trackPosition,scale=Float3(0.12f,0.012f,0.18f))
                    mark.material=MaterialComponent(Float3(0.22f,0.16f,0.1f),roughness=1f);mark.collider=null
                    val track=WildlifeTrack(animal.id+"-track-"+mark.id,animal.id,mark.id,trackPosition,heading=Float3(dx/length,0f,dz/length))
                    tracks[track.id]=track;wildlife[animal.id]=next.copy(trackProgressSeconds=next.trackProgressSeconds%0.8f)
                }
            } else if(animal.fleeing) {
                val next=animal.copy(fleeing=false);wildlife[animal.id]=next;changed+=next
            }
        }
        tracks.values.toList().forEach { track ->
            val age=track.ageSeconds+deltaSeconds
            if(age>180f) { tracks.remove(track.id);scene.remove(track.sceneObjectId) } else tracks[track.id]=track.copy(ageSeconds=age)
        }
        marineFishElapsedSeconds+=deltaSeconds
        if(marineFishElapsedSeconds>=1f) {
            marineFishRuntime?.advance(marineFishElapsedSeconds/86400f)
            marineFishElapsedSeconds=0f
        }
        fishingSessions.values.toList().forEach { session ->
            if(scene.find(session.characterId)!=null) {
                val spot=fishingSpots[session.spotId] ?: return@forEach
                val baitMultiplier=session.baitItemId?.let { baitDefinitions[it]?.attractionMultiplier } ?: 1f
                val preferredBaitMultiplier=if(spot.fishSpeciesId!=null && session.baitItemId?.let { baitDefinitions[it]?.preferredSpeciesIds?.contains(spot.fishSpeciesId) }==true) 1.4f else 1f
                val speciesProfile=spot.fishSpeciesId?.let { id -> marineFishRuntime?.speciesProfiles()?.firstOrNull { it.speciesId==id } }
                val temperatureSuitability=if(speciesProfile==null || spot.conditions.waterTemperatureC in speciesProfile.temperatureMinC..speciesProfile.temperatureMaxC) 1f else 0.45f
                val progress=deltaSeconds*baitMultiplier*preferredBaitMultiplier*temperatureSuitability*spot.conditions.catchMultiplier(spot.locationKind)
                fishingSessions[session.characterId]=session.copy(elapsedSeconds=session.elapsedSeconds+progress)
            }
        }
        fishingSpots.values.toList().forEach { spot ->
            if(spot.fishStock>=spot.maximumStock || spot.respawnSeconds<=0f) return@forEach
            val elapsed=spot.depletedSeconds+deltaSeconds
            if(elapsed>=spot.respawnSeconds) fishingSpots[spot.id]=spot.copy(fishStock=spot.maximumStock,depletedSeconds=0f)
            else fishingSpots[spot.id]=spot.copy(depletedSeconds=elapsed)
        }
        forageNodes.values.toList().forEach { node ->
            if(node.active) return@forEach
            val definition=forageDefinitions.getValue(node.kind)
            if(definition.respawnSeconds<=0f) return@forEach
            val elapsed=node.depletedSeconds+deltaSeconds
            if(elapsed>=definition.respawnSeconds) {
                val next=node.copy(remaining=definition.yieldMax,depletedSeconds=0f,active=true)
                forageNodes[node.id]=next
                scene.find(node.sceneObjectId)?.let { it.active=true;it.collider=it.collider?.copy(enabled=true) }
            } else forageNodes[node.id]=node.copy(depletedSeconds=elapsed)
        }
        return changed
    }

    fun snapshot():HuntGatherSnapshot=HuntGatherSnapshot(wildlifeDefinitions.values.toList(),wildlife.values.toList(),
        forageDefinitions.values.toList(),forageNodes.values.toList(),fishingSpots.values.toList(),fishingSessions.values.toList(),inventories.values.toList(),tracks.values.toList(),marineFishRuntime?.snapshot() ?: MarineFishSnapshot(),marineFishElapsedSeconds,baitDefinitions.values.toList())

    private fun characterPosition(scene:GameObjectScene,id:String):Float3 {
        val character=scene.find(id) ?: error("Character does not exist.")
        require(character.active && character.type==GameObjectType.CHARACTER && character.character!=null)
        return character.transform.position
    }
    private fun consume(items:Map<String,Int>,id:String,quantity:Int):Map<String,Int> {
        val count=(items[id]?:0)-quantity;require(count>=0)
        return if(count==0) items-id else items+(id to count)
    }
    private fun distanceSquared(a:Float3,b:Float3):Float { val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return x*x+y*y+z*z }
    private fun requireFinite(p:Float3) { require(listOf(p.x,p.y,p.z).all { it.isFinite() }) }
    private fun animalColor(kind:WildlifeKind)=when(kind) {
        WildlifeKind.DEER->Float3(0.48f,0.29f,0.16f);WildlifeKind.RABBIT->Float3(0.72f,0.68f,0.62f)
        WildlifeKind.BOAR->Float3(0.32f,0.2f,0.13f);WildlifeKind.FOX->Float3(0.75f,0.3f,0.12f);WildlifeKind.DUCK->Float3(0.28f,0.42f,0.2f)
    }
    private fun forageColor(kind:ForageKind)=when(kind) {
        ForageKind.BERRY_BUSH->Float3(0.2f,0.42f,0.16f);ForageKind.MUSHROOM->Float3(0.68f,0.28f,0.2f)
        ForageKind.EDIBLE_ROOT->Float3(0.58f,0.42f,0.22f);ForageKind.WILD_HERB->Float3(0.24f,0.6f,0.2f)
    }
}
