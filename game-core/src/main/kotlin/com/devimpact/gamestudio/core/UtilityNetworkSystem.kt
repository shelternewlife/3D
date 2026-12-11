package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.atan2
import kotlin.math.sqrt

@Serializable enum class UtilityNetworkKind { WATER, ELECTRICITY, GAS, SEWER, TELECOMMUNICATIONS }
@Serializable enum class UtilityNodeRole { SOURCE, STORAGE, CONSUMER, JUNCTION }
@Serializable enum class UtilityPowerPlantType { SOLAR, WIND, HYDROELECTRIC, NATURAL_GAS, COAL, NUCLEAR, DIESEL }
@Serializable data class UtilityPowerStationState(
    val id:String,val nodeId:String,val type:UtilityPowerPlantType,val ratedOutputPerSecond:Float,
    val efficiency:Float=0.9f,val fuelStored:Float=10000f,val fuelUsePerUnit:Float=0.02f,
    val solarIrradiance:Float=1f,val windSpeed:Float=12f,val waterFlow:Float=1f,val active:Boolean=true,
    val generatedTotal:Float=0f
) {
    init { require(id.isNotBlank()&&nodeId.isNotBlank()); require(listOf(ratedOutputPerSecond,efficiency,fuelStored,fuelUsePerUnit,solarIrradiance,windSpeed,waterFlow,generatedTotal).all{it.isFinite()&&it>=0f}); require(ratedOutputPerSecond>0f&&efficiency in 0f..1f&&solarIrradiance<=1f) }
}
@Serializable data class WastewaterTreatmentState(
    val id:String,val intakeNodeId:String,val cleanWaterNodeId:String,val ratedCapacityPerSecond:Float,
    val removalEfficiency:Float=0.92f,val cumulativeTreated:Float=0f,val treatedWaterQuality:Float=0f,
    val active:Boolean=true
) {
    init { require(id.isNotBlank()&&intakeNodeId.isNotBlank()&&cleanWaterNodeId.isNotBlank()); require(listOf(ratedCapacityPerSecond,removalEfficiency,cumulativeTreated,treatedWaterQuality).all{it.isFinite()&&it>=0f}); require(ratedCapacityPerSecond>0f&&removalEfficiency<=1f&&treatedWaterQuality<=100f) }
}
@Serializable data class UtilityNetworkNode(
    val id:String,
    val sceneObjectId:String,
    val network:UtilityNetworkKind,
    val role:UtilityNodeRole,
    val position:Float3,
    val stored:Float=0f,
    val capacity:Float=0f,
    val productionPerSecond:Float=0f,
    val demandPerSecond:Float=0f,
    val active:Boolean=true,
    val deliveredLastStep:Float=0f,
    val suppliedLastStep:Float=0f,
    val powered:Boolean=false,
    val cumulativeDelivered:Float=0f,
    val cumulativeProduced:Float=0f,
    val pressureKpa:Float=300f,
    val voltageV:Float=230f,
    val powerFactor:Float=0.95f,
    val currentA:Float=0f,
    val powerLossW:Float=0f,
    val networkLatencyMs:Float=0f,
    val packetLossRate:Float=0f
) {
    init {
        require(id.isNotBlank()&&sceneObjectId.isNotBlank())
        require(listOf(stored,capacity,productionPerSecond,demandPerSecond,deliveredLastStep,suppliedLastStep,cumulativeDelivered,cumulativeProduced,pressureKpa,voltageV,powerFactor,currentA,powerLossW,networkLatencyMs,packetLossRate).all{it.isFinite()&&it>=0f})
        require(stored<=capacity&&productionPerSecond>=0f&&demandPerSecond>=0f&&packetLossRate<=1f&&powerFactor in 0.1f..1f)
        require(role==UtilityNodeRole.CONSUMER||demandPerSecond==0f)
        require(role==UtilityNodeRole.SOURCE||productionPerSecond==0f)
    }
}
@Serializable data class UtilityPipe(
    val id:String,
    val sceneObjectId:String,
    val fromNodeId:String,
    val toNodeId:String,
    val network:UtilityNetworkKind,
    val capacityPerSecond:Float,
    val open:Boolean=true,
    val integrity:Float=1f,
    val leakRate:Float=0f,
    val diameterMeters:Float=0.25f,
    val frictionFactor:Float=0.025f,
    val resistanceOhms:Float=0.02f,
    val latencyMs:Float=2f,
    val packetLossRate:Float=0f
) {
    init {
        require(id.isNotBlank()&&sceneObjectId.isNotBlank()&&fromNodeId.isNotBlank()&&toNodeId.isNotBlank()&&fromNodeId!=toNodeId)
        require(capacityPerSecond.isFinite()&&capacityPerSecond>0f&&integrity.isFinite()&&integrity in 0f..1f&&leakRate.isFinite()&&leakRate>=0f)
        require(diameterMeters.isFinite()&&diameterMeters in 0.01f..5f&&frictionFactor.isFinite()&&frictionFactor in 0.005f..0.1f&&resistanceOhms.isFinite()&&resistanceOhms>=0f&&latencyMs.isFinite()&&latencyMs>=0f&&packetLossRate.isFinite()&&packetLossRate in 0f..1f)
    }
}
@Serializable data class UtilityNetworkSnapshot(val nodes:List<UtilityNetworkNode> = emptyList(),val pipes:List<UtilityPipe> = emptyList(),val outageNetworks:Set<UtilityNetworkKind> = emptySet(),val powerStations:List<UtilityPowerStationState> = emptyList(),val wastewaterPlants:List<WastewaterTreatmentState> = emptyList(),val engineering:UtilityEngineeringSnapshot=UtilityEngineeringSnapshot()) {
    init { require(nodes.map{it.id}.distinct().size==nodes.size&&pipes.map{it.id}.distinct().size==pipes.size); require(powerStations.map{it.id}.distinct().size==powerStations.size&&wastewaterPlants.map{it.id}.distinct().size==wastewaterPlants.size) }
}
data class UtilityNetworkUpdate(
    val nodes:List<UtilityNetworkNode>,
    val pipes:List<UtilityPipe>,
    val events:List<String>,
    val leakedByNetwork:Map<UtilityNetworkKind,Float>
)

/**
 * Physical utility graph simulation. Water/gas quantities are liters, electricity is kWh.
 * Sources replenish node storage; consumers receive resources only through open, intact pipes.
 * Pipe capacity, leaks, valves, source depletion and power availability are simulated each tick.
 */
class UtilityNetworkSystem(initial:UtilityNetworkSnapshot=UtilityNetworkSnapshot()) {
    private val nodes=linkedMapOf<String,UtilityNetworkNode>().apply{initial.nodes.forEach{put(it.id,it)}}
    private val pipes=linkedMapOf<String,UtilityPipe>().apply{initial.pipes.forEach{put(it.id,it)}}
    private val outageNetworks=initial.outageNetworks.toMutableSet()
    private val powerStations=linkedMapOf<String,UtilityPowerStationState>().apply{initial.powerStations.forEach{put(it.id,it)}}
    private val wastewaterPlants=linkedMapOf<String,WastewaterTreatmentState>().apply{initial.wastewaterPlants.forEach{put(it.id,it)}}
    private val waterHammer=WaterHammerSimulation(initial.engineering.waterHammer)
    private val threePhaseGrid=ThreePhasePowerGrid(initial.engineering.threePhaseGrid)
    private val protocolSimulator=IpTcpProtocolSimulator(initial.engineering.protocols)
    private val wastewaterProcess=WastewaterProcessSimulator(initial.engineering.wastewater)
    private val primeMovers=PrimeMoverSimulator(initial.engineering.primeMovers)

    fun waterHammerSimulation()=waterHammer
    fun threePhasePowerGrid()=threePhaseGrid
    fun ipTcpProtocolSimulator()=protocolSimulator
    fun wastewaterProcessSimulator()=wastewaterProcess
    fun primeMoverSimulator()=primeMovers

    fun powerStations()=powerStations.values.toList()
    fun wastewaterPlants()=wastewaterPlants.values.toList()
    fun powerStation(id:String)=powerStations[id]
    fun wastewaterPlant(id:String)=wastewaterPlants[id]

    fun setPowerStationConditions(id:String,solarIrradiance:Float=1f,windSpeed:Float=12f,waterFlow:Float=1f,fuelStored:Float?=null,active:Boolean=true):UtilityPowerStationState {
        require(listOf(solarIrradiance,windSpeed,waterFlow).all{it.isFinite()&&it>=0f}&&solarIrradiance<=1f)
        val old=powerStations[id]?:error("Power station does not exist.")
        val next=old.copy(solarIrradiance=solarIrradiance,windSpeed=windSpeed,waterFlow=waterFlow,
            fuelStored=fuelStored?.also{require(it.isFinite()&&it>=0f)}?:old.fuelStored,active=active)
        powerStations[id]=next;return next
    }

    fun createWastewaterPlant(scene:GameObjectScene,id:String,position:Float3,capacityPerSecond:Float,removalEfficiency:Float=0.92f):Pair<UtilityNetworkNode,UtilityNetworkNode> {
        require(id.isNotBlank()&&id !in wastewaterPlants&&capacityPerSecond.isFinite()&&capacityPerSecond>0f&&removalEfficiency in 0f..1f)
        val intake=createNode(scene,"$id-intake",UtilityNetworkKind.SEWER,UtilityNodeRole.CONSUMER,position,demandPerSecond=capacityPerSecond)
        val clean=createNode(scene,"$id-clean-water",UtilityNetworkKind.WATER,UtilityNodeRole.SOURCE,Float3(position.x+1f,position.y,position.z),capacity=capacityPerSecond*120f)
        wastewaterPlants[id]=WastewaterTreatmentState(id,intake.id,clean.id,capacityPerSecond,removalEfficiency)
        wastewaterProcess.addPlant(WastewaterProcessState(id,capacityPerSecond))
        return intake to clean
    }

    fun activeOutages()=outageNetworks.toSet()
    fun setNetworkOutage(scene:GameObjectScene,network:UtilityNetworkKind,outage:Boolean) {
        if(outage) outageNetworks.add(network) else outageNetworks.remove(network)
        if(network==UtilityNetworkKind.ELECTRICITY) nodes.values.filter{it.network==network&&it.role==UtilityNodeRole.CONSUMER}.forEach{n->
            scene.find(n.sceneObjectId)?.let{o->o.light?.let{l->o.light=l.copy(enabled=false,intensity=0f)}}
        }
    }

    fun createPowerStation(scene:GameObjectScene,id:String,position:Float3,generationPerSecond:Float,storageCapacity:Float=100000f,type:UtilityPowerPlantType=UtilityPowerPlantType.SOLAR,efficiency:Float=0.9f,fuelStored:Float=10000f):UtilityNetworkNode {
        require(generationPerSecond.isFinite()&&generationPerSecond>0f&&storageCapacity.isFinite()&&storageCapacity>0f&&efficiency in 0f..1f&&fuelStored.isFinite()&&fuelStored>=0f)
        val node=createNode(scene,id,UtilityNetworkKind.ELECTRICITY,UtilityNodeRole.SOURCE,position,capacity=storageCapacity)
        powerStations[id]=UtilityPowerStationState(id,node.id,type,generationPerSecond,efficiency,fuelStored)
        if(type in setOf(UtilityPowerPlantType.NATURAL_GAS,UtilityPowerPlantType.COAL,UtilityPowerPlantType.NUCLEAR,UtilityPowerPlantType.DIESEL,UtilityPowerPlantType.HYDROELECTRIC))
            primeMovers.add(PrimeMoverState(id,type))
        return node
    }

    fun createStreetLight(scene:GameObjectScene,id:String,position:Float3,consumptionPerSecond:Float=0.00008f):UtilityNetworkNode {
        require(consumptionPerSecond.isFinite()&&consumptionPerSecond>0f)
        return createNode(scene,id,UtilityNetworkKind.ELECTRICITY,UtilityNodeRole.CONSUMER,position,
            demandPerSecond=consumptionPerSecond)
    }

    fun createWastewaterTreatment(scene:GameObjectScene,id:String,position:Float3,capacityPerSecond:Float):UtilityNetworkNode {
        require(capacityPerSecond.isFinite()&&capacityPerSecond>0f)
        return createNode(scene,id,UtilityNetworkKind.SEWER,UtilityNodeRole.CONSUMER,position,demandPerSecond=capacityPerSecond)
    }

    fun createTelecomExchange(scene:GameObjectScene,id:String,position:Float3,capacityPerSecond:Float):UtilityNetworkNode {
        require(capacityPerSecond.isFinite()&&capacityPerSecond>0f)
        return createNode(scene,id,UtilityNetworkKind.TELECOMMUNICATIONS,UtilityNodeRole.SOURCE,position,
            capacity=Float.MAX_VALUE,productionPerSecond=capacityPerSecond)
    }

    fun nodes()=nodes.values.toList()
    fun pipes()=pipes.values.toList()
    fun node(id:String)=nodes[id]
    fun pipe(id:String)=pipes[id]

    fun createNode(
        scene:GameObjectScene,id:String,network:UtilityNetworkKind,role:UtilityNodeRole,position:Float3,
        capacity:Float=0f,initialStored:Float=0f,productionPerSecond:Float=0f,demandPerSecond:Float=0f,
        pressureKpa:Float=300f,voltageV:Float=230f,powerFactor:Float=0.95f
    ):UtilityNetworkNode {
        require(id.isNotBlank()&&id !in nodes)
        require(capacity.isFinite()&&capacity>=0f&&initialStored.isFinite()&&initialStored in 0f..capacity)
        require(productionPerSecond.isFinite()&&productionPerSecond>=0f&&demandPerSecond.isFinite()&&demandPerSecond>=0f&&pressureKpa.isFinite()&&pressureKpa>=0f&&voltageV.isFinite()&&voltageV>=0f&&powerFactor.isFinite()&&powerFactor in 0.1f..1f)
        val obj=scene.create(GameObjectType.CUBE,"Utility $network $id")
        obj.transform=ObjectTransform(position,scale=Float3(0.55f,0.55f,0.55f))
        obj.material=MaterialComponent(color=when(network){
            UtilityNetworkKind.WATER->Float3(0.08f,0.38f,0.92f)
            UtilityNetworkKind.ELECTRICITY->Float3(0.95f,0.72f,0.08f)
            UtilityNetworkKind.GAS->Float3(0.15f,0.72f,0.25f)
            UtilityNetworkKind.SEWER->Float3(0.38f,0.25f,0.12f)
            UtilityNetworkKind.TELECOMMUNICATIONS->Float3(0.15f,0.72f,0.78f)
        },emissive=if(network==UtilityNetworkKind.ELECTRICITY)Float3(0.12f,0.08f,0f)else Float3())
        obj.collider=ColliderComponent()
        if(network==UtilityNetworkKind.ELECTRICITY&&role==UtilityNodeRole.CONSUMER)
            obj.light=LightComponent(kind="POINT",intensity=0f,enabled=false)
        return UtilityNetworkNode(id,obj.id,network,role,position,initialStored,capacity,
            if(role==UtilityNodeRole.SOURCE)productionPerSecond else 0f,
            if(role==UtilityNodeRole.CONSUMER)demandPerSecond else 0f,pressureKpa=pressureKpa,voltageV=voltageV,powerFactor=powerFactor).also{nodes[id]=it}
    }

    fun connect(scene:GameObjectScene,id:String,fromNodeId:String,toNodeId:String,capacityPerSecond:Float,
        diameterMeters:Float=0.25f,frictionFactor:Float=0.025f,resistanceOhms:Float=0.02f,latencyMs:Float=2f,packetLossRate:Float=0f):UtilityPipe {
        require(id.isNotBlank()&&id !in pipes&&capacityPerSecond.isFinite()&&capacityPerSecond>0f)
        val from=nodes[fromNodeId]?:error("Pipe source node does not exist.")
        val to=nodes[toNodeId]?:error("Pipe destination node does not exist.")
        require(from.network==to.network){"Different utility types cannot share a pipe."}
        val dx=to.position.x-from.position.x;val dy=to.position.y-from.position.y;val dz=to.position.z-from.position.z
        val length=sqrt(dx*dx+dy*dy+dz*dz).coerceAtLeast(0.1f)
        val obj=scene.create(GameObjectType.CYLINDER,"Pipe $id")
        val yaw=Math.toDegrees(atan2(dx,dz).toDouble()).toFloat()
        val pitch=-Math.toDegrees(atan2(dy.toDouble(),sqrt(dx*dx+dz*dz).coerceAtLeast(0.0001f).toDouble())).toFloat()
        obj.transform=ObjectTransform(
            position=Float3((from.position.x+to.position.x)*0.5f,(from.position.y+to.position.y)*0.5f,(from.position.z+to.position.z)*0.5f),
            rotationDegrees=Float3(pitch,yaw,0f),scale=Float3(0.07f,length*0.5f,0.07f))
        obj.material=MaterialComponent(color=when(from.network){
            UtilityNetworkKind.WATER->Float3(0.05f,0.32f,0.9f)
            UtilityNetworkKind.ELECTRICITY->Float3(0.95f,0.68f,0.05f)
            UtilityNetworkKind.GAS->Float3(0.1f,0.62f,0.18f)
            UtilityNetworkKind.SEWER->Float3(0.38f,0.25f,0.12f)
            UtilityNetworkKind.TELECOMMUNICATIONS->Float3(0.15f,0.72f,0.78f)
        })
        obj.collider=ColliderComponent(ColliderShape.CAPSULE,isTrigger=true,radius=0.09f,height=length)
        val created=UtilityPipe(id,obj.id,fromNodeId,toNodeId,from.network,capacityPerSecond,diameterMeters=diameterMeters,
            frictionFactor=frictionFactor,resistanceOhms=resistanceOhms,latencyMs=latencyMs,packetLossRate=packetLossRate)
        pipes[id]=created
        if(from.network==UtilityNetworkKind.WATER)waterHammer.register(WaterHammerPipeState(
            id=id,lengthMeters=length,diameterMeters=diameterMeters,frictionFactor=frictionFactor,
            pressureKpa=from.pressureKpa
        ))
        return created
    }

    fun setValve(scene:GameObjectScene,pipeId:String,open:Boolean):UtilityPipe {
        val old=pipes[pipeId]?:error("Pipe does not exist.")
        scene.find(old.sceneObjectId)?.let{it.material=it.material?.copy(color=if(open)pipeColor(old.network)else Float3(0.28f,0.28f,0.28f))}
        if(old.network==UtilityNetworkKind.WATER)waterHammer.setValveOpening(pipeId,if(open)1f else 0f)
        return old.copy(open=open).also{pipes[pipeId]=it}
    }

    fun damagePipe(scene:GameObjectScene,pipeId:String,damage:Float):UtilityPipe {
        require(damage.isFinite()&&damage>0f)
        val old=pipes[pipeId]?:error("Pipe does not exist.")
        val next=old.copy(integrity=(old.integrity-damage).coerceAtLeast(0f),
            leakRate=(old.leakRate+damage*old.capacityPerSecond*0.25f).coerceAtMost(old.capacityPerSecond*2f))
        pipes[pipeId]=next
        if(old.network==UtilityNetworkKind.WATER&&next.integrity<=0f)waterHammer.rupture(pipeId)
        scene.find(old.sceneObjectId)?.let{it.material=it.material?.copy(color=Float3(0.8f,0.12f,0.08f))}
        return next
    }

    fun repairPipe(scene:GameObjectScene,pipeId:String,repair:Float=1f):UtilityPipe {
        require(repair.isFinite()&&repair>0f)
        val old=pipes[pipeId]?:error("Pipe does not exist.")
        val next=old.copy(integrity=(old.integrity+repair).coerceAtMost(1f),
            leakRate=(old.leakRate-repair*old.capacityPerSecond*0.25f).coerceAtLeast(0f))
        pipes[pipeId]=next
        if(old.network==UtilityNetworkKind.WATER&&next.integrity>0f)waterHammer.repair(pipeId)
        scene.find(old.sceneObjectId)?.let{it.material=it.material?.copy(color=if(next.open)pipeColor(next.network)else Float3(0.28f,0.28f,0.28f))}
        return next
    }

    fun setNodeActive(nodeId:String,active:Boolean):UtilityNetworkNode {
        val old=nodes[nodeId]?:error("Utility node does not exist.")
        return old.copy(active=active).also{nodes[nodeId]=it}
    }

    fun advance(scene:GameObjectScene,deltaSeconds:Float):UtilityNetworkUpdate {
        require(deltaSeconds.isFinite()&&deltaSeconds in 0f..60f)
        val events=mutableListOf<String>()
        outageNetworks.forEach{events+="NETWORK_OUTAGE:$it"}
        events+=waterHammer.advance(deltaSeconds.coerceAtMost(1f)).events
        events+=threePhaseGrid.advance(deltaSeconds).events
        events+=protocolSimulator.advance(deltaSeconds)
        events+=primeMovers.advance(deltaSeconds.coerceAtMost(10f))
        val leaked=UtilityNetworkKind.entries.associateWith{0f}.toMutableMap()
        val working=nodes.mapValues{(_,n)->n.copy(deliveredLastStep=0f,suppliedLastStep=0f,powered=false)}.toMutableMap()
        val leakByPipe=mutableMapOf<String,Float>()
        pipes.values.forEach{p->
            if(!p.open||p.integrity<=0f||deltaSeconds<=0f)return@forEach
            val leak=(p.leakRate*deltaSeconds).coerceAtMost(p.capacityPerSecond*deltaSeconds)
            if(leak>0f){leakByPipe[p.id]=leak;leaked[p.network]=(leaked[p.network]?:0f)+leak;events+="PIPE_LEAK:${p.id}:$leak"}
        }
        powerStations.values.toList().forEach{station->
            val factor=when(station.type){
                UtilityPowerPlantType.SOLAR->station.solarIrradiance
                UtilityPowerPlantType.WIND->(station.windSpeed/12f).coerceIn(0f,1.5f)
                UtilityPowerPlantType.HYDROELECTRIC->station.waterFlow.coerceIn(0f,1.5f)
                else->if(station.fuelStored>0f)1f else 0f
            }
            val fuelBased=station.type in setOf(UtilityPowerPlantType.NATURAL_GAS,UtilityPowerPlantType.COAL,UtilityPowerPlantType.NUCLEAR,UtilityPowerPlantType.DIESEL)
            val available=station.active&&UtilityNetworkKind.ELECTRICITY !in outageNetworks&&(!fuelBased||station.fuelStored>0f)
            val rated=station.ratedOutputPerSecond*station.efficiency*factor
            val fuelLimited=if(fuelBased&&deltaSeconds>0f&&station.fuelUsePerUnit>0f)station.fuelStored/(station.fuelUsePerUnit*deltaSeconds)else rated
            val output=if(available)minOf(rated,fuelLimited)else 0f
            val fuelUse=if(fuelBased)output*deltaSeconds*station.fuelUsePerUnit else 0f
            val next=station.copy(fuelStored=(station.fuelStored-fuelUse).coerceAtLeast(0f),generatedTotal=station.generatedTotal+output*deltaSeconds)
            powerStations[station.id]=next
            nodes[station.nodeId]?.let{nodes[station.nodeId]=it.copy(productionPerSecond=output)}
        }
        working.clear();working.putAll(nodes.mapValues{(_,n)->n.copy(deliveredLastStep=0f,suppliedLastStep=0f,powered=false)})
        UtilityNetworkKind.entries.forEach{kind->
            val sources=if(kind in outageNetworks) emptyList() else working.values.filter{it.network==kind&&it.active&&(it.role==UtilityNodeRole.SOURCE||(it.role==UtilityNodeRole.STORAGE&&it.stored>0f))}.map{it.id}
            sources.forEach{id->
                val n=working[id]!!
                val produced=n.productionPerSecond*deltaSeconds
                val available=(n.stored+produced).coerceAtMost(n.capacity)
                working[id]=n.copy(stored=available,suppliedLastStep=produced,cumulativeProduced=n.cumulativeProduced+produced)
            }
            // Pipe leaks consume actual stock at the nearest upstream source.
            leakByPipe.forEach{(pipeId,amount)->
                val pipe=pipes[pipeId]?:return@forEach
                if(pipe.network!=kind)return@forEach
                val upstream=findSourcePaths(pipe.fromNodeId,sources,working).firstOrNull()?.first()?:return@forEach
                val source=working[upstream]?:return@forEach
                working[upstream]=source.copy(stored=(source.stored-amount).coerceAtLeast(0f))
            }
            val consumers=working.values.filter{it.network==kind&&it.active&&it.role==UtilityNodeRole.CONSUMER}
            consumers.forEach{consumer->
                var remaining=consumer.demandPerSecond*deltaSeconds
                var delivered=0f
                val paths=findSourcePaths(consumer.id,sources,working)
                paths.forEach{path->
                    if(remaining<=0.000001f)return@forEach
                    val sourceId=path.first()
                    val source=working[sourceId]?:return@forEach
                    if(!source.active||source.stored<=0f)return@forEach
                    val pathCapacity=path.drop(1).mapNotNull{pipes[it]}.minOfOrNull{p->
                        if(p.open&&p.integrity>0f){
                            val area=3.14159265f*p.diameterMeters*p.diameterMeters*0.25f
                            val maxVelocity=when(p.network){UtilityNetworkKind.WATER,UtilityNetworkKind.SEWER->3f;UtilityNetworkKind.GAS->12f;else->Float.MAX_VALUE}
                            minOf(p.capacityPerSecond,maxVelocity*area*1000f)*deltaSeconds*p.integrity-(leakByPipe[p.id]?:0f)
                        }else 0f
                    }?:0f
                    val amount=minOf(remaining,source.stored,pathCapacity.coerceAtLeast(0f))
                    if(amount>0f){
                        working[sourceId]=source.copy(stored=(source.stored-amount).coerceAtLeast(0f))
                        remaining-=amount;delivered+=amount
                    }
                }
                val selectedPath=paths.firstOrNull{path->path.drop(1).any{it in pipes.keys}}
                val pathPipes=selectedPath?.drop(1)?.mapNotNull{pipes[it]}?:emptyList()
                val sourceNode=selectedPath?.firstOrNull()?.let{working[it]}
                val flowLps=if(deltaSeconds>0f)delivered/deltaSeconds else 0f
                if(kind==UtilityNetworkKind.WATER)pathPipes.forEach{pipe->
                    val area=3.14159265f*pipe.diameterMeters*pipe.diameterMeters*0.25f
                    waterHammer.setVelocity(pipe.id,(flowLps/1000f)/area)
                }
                val pressureLoss=pathPipes.fold(0f){total,pipe->
                    val from=working[pipe.fromNodeId]
                    val to=working[pipe.toNodeId]
                    total + if(from==null||to==null) 0f else {
                        val dx=to.position.x-from.position.x
                        val dy=to.position.y-from.position.y
                        val dz=to.position.z-from.position.z
                        val length=sqrt(dx*dx+dy*dy+dz*dz).coerceAtLeast(0.1f)
                        val area=3.14159265f*pipe.diameterMeters*pipe.diameterMeters*0.25f
                        val velocity=(flowLps/1000f)/area
                        val headLoss=pipe.frictionFactor*(length/pipe.diameterMeters)*(velocity*velocity/(2f*9.81f))
                        9.81f*headLoss
                    }
                }
                val elevationRise=if(sourceNode==null)0f else (consumer.position.y-sourceNode.position.y).coerceAtLeast(0f)*9.81f
                val pressure=(sourceNode?.pressureKpa?:0f)-elevationRise-pressureLoss
                val current=if(kind==UtilityNetworkKind.ELECTRICITY&&consumer.voltageV>0f)
                    consumer.demandPerSecond*1000f/(consumer.voltageV*consumer.powerFactor) else 0f
                val resistance=pathPipes.fold(0f){total,pipe->total+pipe.resistanceOhms}
                val voltage=((sourceNode?.voltageV?:consumer.voltageV)-current*resistance).coerceAtLeast(0f)
                val powerLoss=current*current*resistance
                val latency=pathPipes.fold(0f){total,pipe->total+pipe.latencyMs}+(pathPipes.size*0.5f)
                val packetLoss=1f-pathPipes.fold(1f){reliability,pipe->reliability*(1f-pipe.packetLossRate)}
                val pressureOk=kind !in setOf(UtilityNetworkKind.WATER,UtilityNetworkKind.GAS,UtilityNetworkKind.SEWER)||pressure>=50f
                val voltageOk=kind!=UtilityNetworkKind.ELECTRICITY||voltage>=consumer.voltageV*0.9f
                val telecomOk=kind!=UtilityNetworkKind.TELECOMMUNICATIONS||packetLoss<=0.2f
                val powered=remaining<=0.0001f&&consumer.demandPerSecond>0f&&pressureOk&&voltageOk&&telecomOk
                working[consumer.id]=consumer.copy(deliveredLastStep=delivered,powered=powered,
                    cumulativeDelivered=consumer.cumulativeDelivered+delivered,pressureKpa=pressure,voltageV=voltage,
                    currentA=current,powerLossW=powerLoss,networkLatencyMs=latency,packetLossRate=packetLoss)
                if(consumer.demandPerSecond>0f&&!powered)events+="UTILITY_SHORTAGE:$kind:${consumer.id}"
                scene.find(consumer.sceneObjectId)?.let{obj->
                    when(kind){
                        UtilityNetworkKind.ELECTRICITY->obj.light?.let{light->obj.light=light.copy(enabled=powered,intensity=if(powered)4f else 0f)}
                        UtilityNetworkKind.WATER->obj.material=obj.material?.copy(color=if(powered)Float3(0.08f,0.38f,0.92f)else Float3(0.25f,0.25f,0.3f))
                        UtilityNetworkKind.GAS->obj.material=obj.material?.copy(emissive=if(powered)Float3(0.12f,0.08f,0f)else Float3())
                        UtilityNetworkKind.SEWER->obj.material=obj.material?.copy(color=if(powered)Float3(0.38f,0.25f,0.12f)else Float3(0.25f,0.25f,0.3f))
                        UtilityNetworkKind.TELECOMMUNICATIONS->obj.material=obj.material?.copy(emissive=if(powered)Float3(0.05f,0.2f,0.24f)else Float3())
                    }
                }
            }
        }
        wastewaterPlants.values.toList().forEach{plant->
            val intake=working[plant.intakeNodeId]?:return@forEach
            if(intake.deliveredLastStep>0f)wastewaterProcess.addInfluent(plant.id,intake.deliveredLastStep)
            val clean=working[plant.cleanWaterNodeId]?:return@forEach
            val treated=if(plant.active)intake.deliveredLastStep*plant.removalEfficiency else 0f
            val pollutantRemoval=if(intake.deliveredLastStep>0f)plant.removalEfficiency*100f else 0f
            wastewaterPlants[plant.id]=plant.copy(cumulativeTreated=plant.cumulativeTreated+treated,
                treatedWaterQuality=if(treated>0f)pollutantRemoval else plant.treatedWaterQuality)
            if(treated>0f)working[clean.id]=clean.copy(stored=(clean.stored+treated).coerceAtMost(clean.capacity),cumulativeProduced=clean.cumulativeProduced+treated)
        }
        val processQuality=wastewaterProcess.advance(deltaSeconds)
        wastewaterPlants.values.toList().forEach{plant->
            val quality=processQuality[plant.id]?:return@forEach
            wastewaterPlants[plant.id]=plant.copy(treatedWaterQuality=quality.complianceIndex)
        }
        pipes.values.forEach{p->
            val obj=scene.find(p.sceneObjectId)?:return@forEach
            if(p.integrity<=0f)obj.active=false
        }
        nodes.clear();nodes.putAll(working)
        return UtilityNetworkUpdate(nodes.values.toList(),pipes.values.toList(),events,leaked)
    }

    private fun findSourcePaths(targetId:String,sourceIds:List<String>,state:Map<String,UtilityNetworkNode>):List<List<String>> {
        val results=mutableListOf<List<String>>()
        sourceIds.forEach{sourceId->
            val queue=ArrayDeque<Pair<String,List<String>>>()
            val visited=mutableSetOf(sourceId)
            queue.add(sourceId to listOf(sourceId))
            while(queue.isNotEmpty()){
                val (current,path)=queue.removeFirst()
                if(current==targetId){results+=path;break}
                pipes.values.filter{it.open&&it.integrity>0f&&it.fromNodeId==current}.forEach{pipe->
                    if(pipe.toNodeId in state&&visited.add(pipe.toNodeId))queue.add(pipe.toNodeId to (path+pipe.toNodeId+pipe.id))
                }
            }
        }
        return results.sortedBy{path->path.size}
    }

    fun hydraulicPressureKpa(nodeId:String)=node(nodeId)?.pressureKpa?:error("Utility node does not exist.")
    fun electricalVoltage(nodeId:String)=node(nodeId)?.voltageV?:error("Utility node does not exist.")
    fun telecomQuality(nodeId:String):Pair<Float,Float> {
        val n=node(nodeId)?:error("Utility node does not exist.")
        return n.networkLatencyMs to n.packetLossRate
    }
    fun snapshot()=UtilityNetworkSnapshot(nodes.values.toList(),pipes.values.toList(),outageNetworks.toSet(),powerStations.values.toList(),wastewaterPlants.values.toList(),UtilityEngineeringSnapshot(waterHammer.snapshot(),threePhaseGrid.snapshot(),protocolSimulator.snapshot(),wastewaterProcess.snapshot(),primeMovers.snapshot()))
    private fun pipeColor(kind:UtilityNetworkKind)=when(kind){
        UtilityNetworkKind.WATER->Float3(0.05f,0.32f,0.9f)
        UtilityNetworkKind.ELECTRICITY->Float3(0.95f,0.68f,0.05f)
        UtilityNetworkKind.GAS->Float3(0.1f,0.62f,0.18f)
        UtilityNetworkKind.SEWER->Float3(0.38f,0.25f,0.12f)
        UtilityNetworkKind.TELECOMMUNICATIONS->Float3(0.15f,0.72f,0.78f)
    }
}
