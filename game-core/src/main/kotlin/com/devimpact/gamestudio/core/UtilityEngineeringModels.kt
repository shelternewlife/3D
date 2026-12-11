package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

@Serializable
data class UtilityEngineeringSnapshot(
    val waterHammer:WaterHammerSnapshot=WaterHammerSnapshot(),
    val threePhaseGrid:ThreePhaseGridSnapshot=ThreePhaseGridSnapshot(),
    val protocols:ProtocolNetworkSnapshot=ProtocolNetworkSnapshot(),
    val wastewater:WastewaterProcessSnapshot=WastewaterProcessSnapshot(),
    val primeMovers:PrimeMoverSnapshot=PrimeMoverSnapshot()
)

/**
 * Persisted engineering-grade extensions. These are deterministic in-game models, not
 * substitutes for certified utility-design software or external network hardware.
 */
@Serializable
data class WaterHammerPipeState(
    val id:String,
    val lengthMeters:Float,
    val diameterMeters:Float,
    val waveSpeedMetersPerSecond:Float=1000f,
    val frictionFactor:Float=0.025f,
    val pressureKpa:Float=300f,
    val velocityMetersPerSecond:Float=0f,
    val previousVelocityMetersPerSecond:Float=0f,
    val valveOpening:Float=1f,
    val rupture:Boolean=false
) {
    init {
        require(id.isNotBlank())
        require(listOf(lengthMeters,diameterMeters,waveSpeedMetersPerSecond,frictionFactor,pressureKpa,velocityMetersPerSecond,previousVelocityMetersPerSecond,valveOpening).all{it.isFinite()})
        require(lengthMeters>0f&&diameterMeters>0f&&waveSpeedMetersPerSecond>0f&&frictionFactor>=0f&&pressureKpa>=0f&&valveOpening in 0f..1f)
    }
}
@Serializable data class WaterHammerSnapshot(val pipes:List<WaterHammerPipeState> = emptyList(),val elapsedSeconds:Double=0.0)
data class WaterHammerResult(val maximumPressureKpa:Float,val minimumPressureKpa:Float,val cavitation:Boolean,val events:List<String>)
class WaterHammerSimulation(initial:WaterHammerSnapshot=WaterHammerSnapshot()) {
    private val pipes=linkedMapOf<String,WaterHammerPipeState>().apply{initial.pipes.forEach{put(it.id,it)}}
    var elapsedSeconds:Double=initial.elapsedSeconds
        private set
    fun register(pipe:WaterHammerPipeState){require(pipe.id !in pipes);pipes[pipe.id]=pipe}
    fun state(id:String)=pipes[id]?:error("Transient hydraulic pipe not found.")
    fun setVelocity(id:String,velocity:Float){require(velocity.isFinite());val p=state(id);pipes[id]=p.copy(previousVelocityMetersPerSecond=p.velocityMetersPerSecond,velocityMetersPerSecond=velocity)}
    fun setValveOpening(id:String,opening:Float){require(opening.isFinite()&&opening in 0f..1f);pipes[id]=state(id).copy(valveOpening=opening)}
    fun rupture(id:String){pipes[id]=state(id).copy(rupture=true,valveOpening=0f)}
    fun repair(id:String){pipes[id]=state(id).copy(rupture=false)}
    fun advance(dt:Float):WaterHammerResult {
        require(dt.isFinite()&&dt in 0f..1f)
        val events=mutableListOf<String>()
        var maxP=0f;var minP=Float.MAX_VALUE;var cavitation=false
        pipes.values.toList().forEach{p->
            val courant=p.waveSpeedMetersPerSecond*dt/p.lengthMeters
            val steps=max(1,(courant/0.8f).toInt()+1)
            val h=if(steps>0)dt/steps else dt
            var pressure=p.pressureKpa
            var velocity=p.velocityMetersPerSecond*p.valveOpening
            repeat(steps){
                val dv=velocity-p.previousVelocityMetersPerSecond
                // Joukowsky pressure wave with friction damping and a closed-valve reflection.
                val wave=1000f*p.waveSpeedMetersPerSecond*dv/1000f
                val reflection=if(p.valveOpening<0.999f)1f+(1f-p.valveOpening) else 1f
                val friction=p.frictionFactor*(h*p.waveSpeedMetersPerSecond/p.lengthMeters)*velocity*abs(velocity)*2f
                pressure=(pressure+wave*reflection-friction).coerceAtLeast(0f)
                velocity*= (1f-0.02f*h).coerceAtLeast(0f)
            }
            if(p.rupture){pressure*=0.15f;events+="PIPE_RUPTURE:${p.id}"}
            if(pressure>p.pressureKpa*1.5f)events+="WATER_HAMMER_SURGE:${p.id}"
            if(pressure<2.3f){cavitation=true;events+="CAVITATION_RISK:${p.id}"}
            pipes[p.id]=p.copy(pressureKpa=pressure,previousVelocityMetersPerSecond=p.velocityMetersPerSecond,velocityMetersPerSecond=velocity)
            maxP=max(maxP,pressure);minP=min(minP,pressure)
        }
        elapsedSeconds+=dt.toDouble()
        return WaterHammerResult(maxP,if(minP==Float.MAX_VALUE)0f else minP,cavitation,events)
    }
    fun snapshot()=WaterHammerSnapshot(pipes.values.toList(),elapsedSeconds)
}

@Serializable data class PhaseLoad(val phase:String,val activePowerW:Float,val reactivePowerVar:Float=0f) {
    init { require(phase in setOf("A","B","C"));require(activePowerW.isFinite()&&reactivePowerVar.isFinite()&&activePowerW>=0f) }
}
@Serializable data class ThreePhaseBus(val id:String,val nominalVoltageV:Float=400f,val phaseLoads:List<PhaseLoad> = emptyList(),val voltageA:Float=230f,val voltageB:Float=230f,val voltageC:Float=230f) {
    init { require(id.isNotBlank()&&nominalVoltageV>0f&&listOf(voltageA,voltageB,voltageC).all{it.isFinite()&&it>=0f}) }
}
@Serializable data class GridTransformer(val id:String,val fromBus:String,val toBus:String,val ratedKva:Float,val primaryVoltageV:Float,val secondaryVoltageV:Float,val impedancePercent:Float=5f,val tapRatio:Float=1f,val active:Boolean=true) {
    init { require(id.isNotBlank()&&fromBus!=toBus&&listOf(ratedKva,primaryVoltageV,secondaryVoltageV,impedancePercent,tapRatio).all{it.isFinite()&&it>0f}) }
}
@Serializable data class GridFeeder(val id:String,val fromBus:String,val toBus:String,val resistanceOhms:Float,val reactanceOhms:Float,val lengthKm:Float,val active:Boolean=true) {
    init { require(id.isNotBlank()&&fromBus!=toBus&&listOf(resistanceOhms,reactanceOhms,lengthKm).all{it.isFinite()&&it>=0f}) }
}
@Serializable data class GridBreaker(val id:String,val busId:String,val pickupCurrentA:Float,val tripSeconds:Float=0.2f,val accumulatedI2t:Float=0f,val closed:Boolean=true) {
    init { require(id.isNotBlank()&&busId.isNotBlank()&&pickupCurrentA>0f&&tripSeconds>0f&&accumulatedI2t>=0f) }
}
@Serializable data class ThreePhaseGridSnapshot(val buses:List<ThreePhaseBus> = emptyList(),val transformers:List<GridTransformer> = emptyList(),val feeders:List<GridFeeder> = emptyList(),val breakers:List<GridBreaker> = emptyList())
data class ThreePhaseGridResult(val buses:List<ThreePhaseBus>,val breakers:List<GridBreaker>,val events:List<String>,val maximumUnbalancePercent:Float)
class ThreePhasePowerGrid(initial:ThreePhaseGridSnapshot=ThreePhaseGridSnapshot()) {
    private val buses=linkedMapOf<String,ThreePhaseBus>().apply{initial.buses.forEach{put(it.id,it)}}
    private val transformers=linkedMapOf<String,GridTransformer>().apply{initial.transformers.forEach{put(it.id,it)}}
    private val feeders=linkedMapOf<String,GridFeeder>().apply{initial.feeders.forEach{put(it.id,it)}}
    private val breakers=linkedMapOf<String,GridBreaker>().apply{initial.breakers.forEach{put(it.id,it)}}
    fun addBus(bus:ThreePhaseBus){require(bus.id !in buses);buses[bus.id]=bus}
    fun addTransformer(item:GridTransformer){require(item.id !in transformers&&item.fromBus in buses&&item.toBus in buses);transformers[item.id]=item}
    fun addFeeder(item:GridFeeder){require(item.id !in feeders&&item.fromBus in buses&&item.toBus in buses);feeders[item.id]=item}
    fun addBreaker(item:GridBreaker){require(item.id !in breakers&&item.busId in buses);breakers[item.id]=item}
    fun setLoads(busId:String,loads:List<PhaseLoad>){require(loads.groupBy{it.phase}.values.all{it.size==1});buses[busId]= (buses[busId]?:error("Bus missing.")).copy(phaseLoads=loads)}
    fun advance(dt:Float):ThreePhaseGridResult {
        require(dt.isFinite()&&dt in 0f..10f)
        val events=mutableListOf<String>()
        val next=buses.toMutableMap()
        // Radial feeder voltage drop: per-phase complex-power current approximation.
        feeders.values.filter{it.active}.forEach{line->
            val from=next[line.fromBus]?:return@forEach
            val to=next[line.toBus]?:return@forEach
            val transformer=transformers.values.firstOrNull{it.active&&it.fromBus==line.fromBus&&it.toBus==line.toBus}
            val ratio=transformer?.let{(it.secondaryVoltageV/it.primaryVoltageV)*it.tapRatio}?:1f
            val sourceV=from.nominalVoltageV/sqrt(3f)
            val phaseVoltages=listOf(to.voltageA,to.voltageB,to.voltageC)
            val phaseNames=listOf("A","B","C")
            val updated=phaseNames.mapIndexed{index,phase->
                val load=to.phaseLoads.firstOrNull{it.phase==phase}
                val p=load?.activePowerW?:0f;val q=load?.reactivePowerVar?:0f
                val v=phaseVoltages[index].coerceAtLeast(1f)
                val current=sqrt(p*p+q*q)/v
                val drop=current*(line.resistanceOhms+line.reactanceOhms*abs(q)/(sqrt(p*p+q*q).coerceAtLeast(1f)))
                (sourceV*ratio-drop).coerceAtLeast(0f)
            }
            next[to.id]=to.copy(voltageA=updated[0],voltageB=updated[1],voltageC=updated[2])
            if(transformer!=null){
                val apparent=to.phaseLoads.sumOf{sqrt(it.activePowerW*it.activePowerW+it.reactivePowerVar*it.reactivePowerVar).toDouble()}.toFloat()/1000f
                if(apparent>transformer.ratedKva)events+="TRANSFORMER_OVERLOAD:${transformer.id}"
            }
        }
        breakers.values.toList().forEach{breaker->
            if(!breaker.closed)return@forEach
            val bus=next[breaker.busId]?:return@forEach
            val phaseCurrent=listOf("A" to bus.voltageA,"B" to bus.voltageB,"C" to bus.voltageC).map{(phase,v)->
                val load=bus.phaseLoads.firstOrNull{it.phase==phase};sqrt((load?.activePowerW?:0f).let{it*it}+(load?.reactivePowerVar?:0f).let{it*it})/v.coerceAtLeast(1f)
            }.maxOrNull()?:0f
            val excess=(phaseCurrent/breaker.pickupCurrentA).let{it*it}
            val accumulated=(breaker.accumulatedI2t+max(0f,excess-1f)*dt)
            val tripped=accumulated>=breaker.tripSeconds
            breakers[breaker.id]=breaker.copy(accumulatedI2t=if(tripped)0f else accumulated,closed=!tripped)
            if(tripped)events+="BREAKER_TRIP:${breaker.id}"
        }
        buses.clear();buses.putAll(next)
        val unbalance=next.values.maxOfOrNull{bus->
            val values=listOf(bus.voltageA,bus.voltageB,bus.voltageC);val avg=values.average().toFloat().coerceAtLeast(0.001f)
            values.maxOf{abs(it-avg)}/avg*100f
        }?:0f
        return ThreePhaseGridResult(buses.values.toList(),breakers.values.toList(),events,unbalance)
    }
    fun bus(id:String)=buses[id]?:error("Bus missing.")
    fun snapshot()=ThreePhaseGridSnapshot(buses.values.toList(),transformers.values.toList(),feeders.values.toList(),breakers.values.toList())
}

@Serializable enum class SimulatedTransport { TCP, UDP }
@Serializable enum class TcpConnectionState { CLOSED, SYN_SENT, SYN_RECEIVED, ESTABLISHED, FIN_WAIT, TIME_WAIT }
@Serializable data class TcpConnection(val id:String,val sourceIp:String,val destinationIp:String,val sourcePort:Int,val destinationPort:Int,val state:TcpConnectionState=TcpConnectionState.CLOSED,val sendSequence:Int=1,val receiveSequence:Int=1,val retransmissions:Int=0,val pendingPayloadBytes:Int=0,val retransmitTimerSeconds:Float=0f) {
    init { require(id.isNotBlank()&&sourcePort in 1..65535&&destinationPort in 1..65535&&pendingPayloadBytes>=0&&retransmissions>=0&&retransmitTimerSeconds>=0f) }
}
@Serializable data class SimulatedIpPacket(val sourceIp:String,val destinationIp:String,val protocol:SimulatedTransport,val sourcePort:Int,val destinationPort:Int,val sequence:Int,val acknowledgement:Int,val payloadBytes:Int,val ttl:Int=64,val delivered:Boolean=false) {
    init { require(sourcePort in 1..65535&&destinationPort in 1..65535&&payloadBytes>=0&&ttl in 1..255) }
}
@Serializable data class ProtocolNetworkSnapshot(val connections:List<TcpConnection> = emptyList(),val packets:List<SimulatedIpPacket> = emptyList(),val deliveredBytes:Long=0L)
class IpTcpProtocolSimulator(initial:ProtocolNetworkSnapshot=ProtocolNetworkSnapshot()) {
    private val connections=linkedMapOf<String,TcpConnection>().apply{initial.connections.forEach{put(it.id,it)}}
    private val packets=mutableListOf<SimulatedIpPacket>().apply{addAll(initial.packets)}
    var deliveredBytes=initial.deliveredBytes
        private set
    fun openTcp(id:String,sourceIp:String,destinationIp:String,sourcePort:Int,destinationPort:Int):TcpConnection {
        require(id !in connections&&sourceIp!=destinationIp)
        val c=TcpConnection(id,sourceIp,destinationIp,sourcePort,destinationPort,TcpConnectionState.SYN_SENT)
        connections[id]=c;packets+=SimulatedIpPacket(sourceIp,destinationIp,SimulatedTransport.TCP,sourcePort,destinationPort,c.sendSequence,0,0)
        return c
    }
    fun receiveSynAck(id:String,acknowledgement:Int):TcpConnection {
        val c=connections[id]?:error("TCP connection missing.")
        require(c.state==TcpConnectionState.SYN_SENT&&acknowledgement==c.sendSequence+1)
        val n=c.copy(state=TcpConnectionState.ESTABLISHED,receiveSequence=acknowledgement+1)
        connections[id]=n;return n
    }
    fun send(id:String,payloadBytes:Int):SimulatedIpPacket {
        require(payloadBytes in 1..65535)
        val c=connections[id]?:error("TCP connection missing.")
        require(c.state==TcpConnectionState.ESTABLISHED)
        val p=SimulatedIpPacket(c.sourceIp,c.destinationIp,SimulatedTransport.TCP,c.sourcePort,c.destinationPort,c.sendSequence,c.receiveSequence,payloadBytes)
        packets+=p;connections[id]=c.copy(sendSequence=c.sendSequence+payloadBytes,pendingPayloadBytes=c.pendingPayloadBytes+payloadBytes,retransmitTimerSeconds=0f)
        return p
    }
    fun acknowledge(id:String,ack:Int):TcpConnection {
        val c=connections[id]?:error("TCP connection missing.")
        require(ack in c.sendSequence-c.pendingPayloadBytes..c.sendSequence)
        val acknowledged=(ack-(c.sendSequence-c.pendingPayloadBytes)).coerceAtLeast(0)
        val n=c.copy(pendingPayloadBytes=(c.pendingPayloadBytes-acknowledged).coerceAtLeast(0),retransmissions=0,retransmitTimerSeconds=0f)
        connections[id]=n;deliveredBytes+=acknowledged.toLong();return n
    }
    fun close(id:String):TcpConnection {
        val c=connections[id]?:error("TCP connection missing.")
        return c.copy(state=TcpConnectionState.FIN_WAIT).also{connections[id]=it}
    }
    fun advance(dt:Float):List<String> {
        require(dt.isFinite()&&dt in 0f..60f)
        val events=mutableListOf<String>()
        connections.values.toList().forEach{c->
            if(c.pendingPayloadBytes<=0||c.state!=TcpConnectionState.ESTABLISHED)return@forEach
            val timer=c.retransmitTimerSeconds+dt
            if(timer>=1f){
                val retries=c.retransmissions+1
                connections[c.id]=c.copy(retransmissions=retries,retransmitTimerSeconds=0f)
                packets.lastOrNull{it.sourceIp==c.sourceIp&&it.destinationIp==c.destinationIp&&it.protocol==SimulatedTransport.TCP}?.let{packets+=it.copy(delivered=false)}
                events+="TCP_RETRANSMIT:${c.id}:$retries"
                if(retries>=5){connections[c.id]=connections[c.id]!!.copy(state=TcpConnectionState.CLOSED);events+="TCP_TIMEOUT:${c.id}"}
            }else connections[c.id]=c.copy(retransmitTimerSeconds=timer)
        }
        return events
    }
    fun connection(id:String)=connections[id]?:error("TCP connection missing.")
    fun snapshot()=ProtocolNetworkSnapshot(connections.values.toList(),packets.toList(),deliveredBytes)
}

@Serializable data class WastewaterProcessState(
    val id:String,val ratedFlowLitresPerSecond:Float,val influentLitres:Float=0f,
    val bodMgL:Float=250f,val tssMgL:Float=220f,val ammoniaMgL:Float=30f,val dissolvedOxygenMgL:Float=1f,
    val chlorineMgL:Float=0f,val treatedLitres:Float=0f,val sludgeKg:Float=0f,val active:Boolean=true
) {
    init { require(id.isNotBlank()&&ratedFlowLitresPerSecond>0f&&listOf(influentLitres,bodMgL,tssMgL,ammoniaMgL,dissolvedOxygenMgL,chlorineMgL,treatedLitres,sludgeKg).all{it.isFinite()&&it>=0f}) }
}
@Serializable data class WastewaterProcessSnapshot(val plants:List<WastewaterProcessState> = emptyList())
data class WastewaterQuality(val bodMgL:Float,val tssMgL:Float,val ammoniaMgL:Float,val dissolvedOxygenMgL:Float,val disinfectionResidualMgL:Float,val complianceIndex:Float)
class WastewaterProcessSimulator(initial:WastewaterProcessSnapshot=WastewaterProcessSnapshot()) {
    private val plants=linkedMapOf<String,WastewaterProcessState>().apply{initial.plants.forEach{put(it.id,it)}}
    fun addPlant(state:WastewaterProcessState){require(state.id !in plants);plants[state.id]=state}
    fun addInfluent(id:String,litres:Float){require(litres.isFinite()&&litres>=0f);val p=plants[id]?:error("Treatment plant missing.");plants[id]=p.copy(influentLitres=p.influentLitres+litres)}
    fun setAeration(id:String,oxygenMgL:Float){require(oxygenMgL.isFinite()&&oxygenMgL>=0f);val p=plants[id]?:error("Treatment plant missing.");plants[id]=p.copy(dissolvedOxygenMgL=oxygenMgL)}
    fun advance(dt:Float):Map<String,WastewaterQuality> {
        require(dt.isFinite()&&dt in 0f..60f)
        val result=linkedMapOf<String,WastewaterQuality>()
        plants.values.toList().forEach{p->
            if(!p.active||p.influentLitres<=0f){result[p.id]=quality(p);return@forEach}
            val processed=min(p.influentLitres,p.ratedFlowLitresPerSecond*dt)
            val loadFactor=(processed/(p.ratedFlowLitresPerSecond*dt).coerceAtLeast(0.0001f)).coerceIn(0f,1f)
            val oxygenFactor=(p.dissolvedOxygenMgL/2f).coerceIn(0f,1f)
            // Primary settling, activated-sludge oxidation, secondary clarification and disinfection.
            val bod=p.bodMgL*(1f-0.30f*loadFactor)*(1f-0.72f*oxygenFactor*loadFactor)
            val tss=p.tssMgL*(1f-0.62f*loadFactor)
            val ammonia=p.ammoniaMgL*(1f-0.65f*oxygenFactor*loadFactor)
            val oxygen=(p.dissolvedOxygenMgL+1.5f*loadFactor-0.8f*loadFactor).coerceAtLeast(0f)
            val chlorine=(p.chlorineMgL+0.8f*loadFactor).coerceAtMost(2f)
            val sludge=processed*(p.tssMgL-tss).coerceAtLeast(0f)/1_000_000f
            val next=p.copy(influentLitres=(p.influentLitres-processed).coerceAtLeast(0f),bodMgL=bod,tssMgL=tss,ammoniaMgL=ammonia,dissolvedOxygenMgL=oxygen,chlorineMgL=chlorine,treatedLitres=p.treatedLitres+processed,sludgeKg=p.sludgeKg+sludge)
            plants[p.id]=next;result[p.id]=quality(next)
        }
        return result
    }
    fun quality(id:String)=quality(plants[id]?:error("Treatment plant missing."))
    private fun quality(p:WastewaterProcessState):WastewaterQuality {
        val bodScore=(1f-p.bodMgL/30f).coerceIn(0f,1f)
        val tssScore=(1f-p.tssMgL/30f).coerceIn(0f,1f)
        val ammoniaScore=(1f-p.ammoniaMgL/5f).coerceIn(0f,1f)
        val oxygenScore=(p.dissolvedOxygenMgL/5f).coerceIn(0f,1f)
        val disinfection=(p.chlorineMgL/0.5f).coerceIn(0f,1f)
        return WastewaterQuality(p.bodMgL,p.tssMgL,p.ammoniaMgL,p.dissolvedOxygenMgL,p.chlorineMgL,(bodScore+tssScore+ammoniaScore+oxygenScore+disinfection)/5f*100f)
    }
    fun snapshot()=WastewaterProcessSnapshot(plants.values.toList())
}

@Serializable data class PrimeMoverState(val stationId:String,val type:UtilityPowerPlantType,val shaftRpm:Float=3000f,val targetRpm:Float=3000f,val thermalEnergyMj:Float=0f,val steamPressureBar:Float=0f,val combustionTemperatureK:Float=300f,val turbineEfficiency:Float=0.88f,val governorOpening:Float=1f,val mechanicalPowerKw:Float=0f,val fuelFlowKgPerSecond:Float=0f,val trip:Boolean=false) {
    init { require(stationId.isNotBlank()&&listOf(shaftRpm,targetRpm,thermalEnergyMj,steamPressureBar,combustionTemperatureK,turbineEfficiency,governorOpening,mechanicalPowerKw,fuelFlowKgPerSecond).all{it.isFinite()&&it>=0f}&&turbineEfficiency<=1f&&governorOpening<=1f) }
}
@Serializable data class PrimeMoverSnapshot(val units:List<PrimeMoverState> = emptyList())
class PrimeMoverSimulator(initial:PrimeMoverSnapshot=PrimeMoverSnapshot()) {
    private val units=linkedMapOf<String,PrimeMoverState>().apply{initial.units.forEach{put(it.stationId,it)}}
    fun add(unit:PrimeMoverState){require(unit.stationId !in units);units[unit.stationId]=unit}
    fun setLoad(id:String,loadFraction:Float){require(loadFraction.isFinite()&&loadFraction in 0f..1f);val u=units[id]?:error("Prime mover missing.");units[id]=u.copy(targetRpm=3000f*(0.9f+0.1f*(1f-loadFraction)),governorOpening=loadFraction)}
    fun advance(dt:Float):List<String> {
        require(dt.isFinite()&&dt in 0f..10f)
        val events=mutableListOf<String>()
        units.values.toList().forEach{u->
            val fuelled=u.type in setOf(UtilityPowerPlantType.NATURAL_GAS,UtilityPowerPlantType.COAL,UtilityPowerPlantType.NUCLEAR,UtilityPowerPlantType.DIESEL)
            val combustion=when(u.type){UtilityPowerPlantType.NATURAL_GAS->1250f;UtilityPowerPlantType.COAL->1500f;UtilityPowerPlantType.NUCLEAR->900f;UtilityPowerPlantType.DIESEL->1100f;UtilityPowerPlantType.HYDROELECTRIC->500f;else->300f}
            val heatInput=if(fuelled)combustion*u.governorOpening*dt else 0f
            val thermal=(u.thermalEnergyMj+heatInput-u.thermalEnergyMj*0.04f*dt).coerceAtLeast(0f)
            val steam=(thermal/100f).coerceAtMost(180f)
            val ramp=(u.targetRpm-u.shaftRpm).coerceIn(-500f*dt,500f*dt)
            val rpm=(u.shaftRpm+ramp).coerceAtLeast(0f)
            val mechanical=if(u.trip)0f else (thermal*u.turbineEfficiency*0.02f*u.governorOpening).coerceAtLeast(0f)
            val trip=steam>160f||u.combustionTemperatureK>1900f
            if(trip&&!u.trip)events+="PRIME_MOVER_TRIP:${u.stationId}"
            units[u.stationId]=u.copy(shaftRpm=if(trip)0f else rpm,thermalEnergyMj=thermal,steamPressureBar=steam,combustionTemperatureK=if(fuelled)combustionTemperatureK(combustion)else 300f,mechanicalPowerKw=if(trip)0f else mechanical,fuelFlowKgPerSecond=if(fuelled)u.governorOpening*0.02f else 0f,trip=trip)
        }
        return events
    }
    private fun combustionTemperatureK(base:Float)=base
    fun unit(id:String)=units[id]?:error("Prime mover missing.")
    fun snapshot()=PrimeMoverSnapshot(units.values.toList())
}
