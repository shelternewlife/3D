package com.devimpact.gamestudio.core

import kotlin.math.*

/** Conservative shallow-water, lava, atmospheric and granular solvers used by disaster simulation. */
data class LavaFlowCell(val id:String,val position:Float3,val volumeCubicMeters:Float,val temperatureCelsius:Float,val solidifiedFraction:Float)
data class GranularDebrisParticle(val id:Long,var position:Float3,var velocity:Float3,val radius:Float,val massKg:Float)
data class HurricaneAirCell(val x:Int,val y:Int,val z:Int,val pressurePa:Float,val velocity:Float3,val cloudWater:Float)
data class DisasterPhysicsSnapshot(
    val lava:List<LavaFlowCell>,
    val debris:List<GranularDebrisParticle>,
    val atmosphere:List<HurricaneAirCell>,
    val simulatedSeconds:Float
)
data class DisasterPhysicsEvent(val type:String,val sourceId:String,val targetId:String?=null,val amount:Float=0f)

/**
 * CPU physics extension for hazards. It uses finite-volume shallow-water fluxes,
 * temperature/viscosity-driven lava transport, a projected 3-D air velocity field,
 * and discrete-element granular contacts. It is deterministic and bounded for gameplay.
 */
class DisasterPhysicsRuntime {
    private data class AirKey(val x:Int,val y:Int,val z:Int)
    private data class AirState(var pressure:Float=0f,var vx:Float=0f,var vy:Float=0f,var vz:Float=0f,var cloud:Float=0f)
    private val lava=linkedMapOf<String,LavaFlowCell>()
    private val lavaVisuals=linkedMapOf<String,String>()
    private val debris=linkedMapOf<Long,GranularDebrisParticle>()
    private val air=linkedMapOf<AirKey,AirState>()
    private val waterDepths=linkedMapOf<String,Float>()
    private val eruptedVolcanoIds=linkedSetOf<String>()
    private val initializedHurricaneIds=linkedSetOf<String>()
    private val releasedLandslideIds=linkedSetOf<String>()
    private var nextDebrisId=1L
    var simulatedSeconds:Float=0f
        private set

    fun surfaceWaterDepths():Map<String,Float> = waterDepths.toMap()

    fun snapshot()=DisasterPhysicsSnapshot(lava.values.toList(),debris.values.map{it.copy()},air.map{(k,v)->HurricaneAirCell(k.x,k.y,k.z,v.pressure,Float3(v.vx,v.vy,v.vz),v.cloud)},simulatedSeconds)

    /** Adds an actual lava volume at an eruption vent; the solver transports and cools it. */
    fun eruptLava(id:String,vent:Float3,volumeCubicMeters:Float,temperatureCelsius:Float=1100f) {
        require(id.isNotBlank()&&volumeCubicMeters.isFinite()&&volumeCubicMeters>0f&&temperatureCelsius.isFinite()&&temperatureCelsius in 700f..1400f)
        require(lava[id]==null)
        lava[id]=LavaFlowCell(id,vent,volumeCubicMeters,temperatureCelsius,0f)
    }

    /** Creates a finite 3-D atmospheric domain around a hurricane eye. */
    fun initializeHurricane(id:String,center:Float3,radius:Float,intensity:Float) {
        require(id.isNotBlank()&&radius>0f&&radius.isFinite()&&intensity in 0f..1f)
        val n=8
        for(y in 0..3)for(z in 0 until n)for(x in 0 until n) {
            val dx=(x-(n-1)*0.5f)/(n*0.5f)
            val dz=(z-(n-1)*0.5f)/(n*0.5f)
            val r=sqrt(dx*dx+dz*dz)
            val key=AirKey(x,y,z)
            val tangent=if(r>0.0001f)Float3(-dz/r,0f,dx/r) else Float3(0f,0f,0f)
            val wind=intensity*45f*(1f-r.coerceAtMost(1f))
            air[key]=AirState(pressure=-intensity*6500f*(1f-r).coerceAtLeast(0f),
                vx=tangent.x*wind,vy=if(y==3)1.5f*intensity else 0f,vz=tangent.z*wind,
                cloud=(intensity*(1f-r).coerceAtLeast(0f)).coerceIn(0f,1f))
        }
    }

    /** Converts unstable terrain into bounded, individually colliding soil/rock parcels. */
    fun releaseLandslide(cell:HazardTerrainCell,sourceId:String,particleLimit:Int=48) {
        require(particleLimit in 1..128)
        val count=min(particleLimit,max(4,(cell.radius*8f).toInt()))
        val area=PI.toFloat()*cell.radius*cell.radius
        repeat(count) { i->
            val angle=i*2.3999632f
            val radial=cell.radius*sqrt((i+0.5f)/count)
            val p=Float3(cell.center.x+cos(angle)*radial,cell.center.y+0.25f,cell.center.z+sin(angle)*radial)
            val id=nextDebrisId++
            debris[id]=GranularDebrisParticle(id,p,Float3(cell.downhillDirection.x*0.8f,0f,cell.downhillDirection.z*0.8f),
                (cell.radius/count.coerceAtLeast(1)).coerceIn(0.12f,0.6f),
                (area*0.18f/count).coerceAtLeast(0.5f))
        }
    }

    fun advance(scene:GameObjectScene,disasters:List<DisasterState>,terrain:List<HazardTerrainCell>,deltaSeconds:Float,
        destruction:EnvironmentDestructionSystem?=null):List<DisasterPhysicsEvent> {
        require(deltaSeconds.isFinite()&&deltaSeconds in 0f..10f)
        if(deltaSeconds<=0f)return emptyList()
        simulatedSeconds+=deltaSeconds
        waterDepths.clear()
        val events=mutableListOf<DisasterPhysicsEvent>()
        val activeTsunamis=disasters.filter{it.kind==NaturalDisasterKind.TSUNAMI}
        if(activeTsunamis.isNotEmpty())solveShallowWater(activeTsunamis,terrain,deltaSeconds,events)
        val activeVolcanoes=disasters.filter{it.kind==NaturalDisasterKind.VOLCANO}
        activeVolcanoes.filter{eruptedVolcanoIds.add(it.id)}.forEach{eruptLava("lava-${it.id}",it.center,
            (it.radius*it.radius*0.35f).coerceAtLeast(1f),1100f)}
        if(lava.isNotEmpty())solveLava(scene,terrain,deltaSeconds,destruction,events)
        disasters.filter{it.kind==NaturalDisasterKind.HURRICANE}.forEach{h->
            if(initializedHurricaneIds.add(h.id))initializeHurricane(h.id,h.center,h.radius,h.intensity)
            solveAtmosphere(scene,h,deltaSeconds,events)
        }
        disasters.filter{it.kind==NaturalDisasterKind.LANDSLIDE}.forEach{h->
            if(releasedLandslideIds.add(h.id))terrain.filter{distance(it.center,h.center)<=h.radius}.forEach{releaseLandslide(it,h.id)}
        }
        if(debris.isNotEmpty())solveGranular(scene,terrain,deltaSeconds,events)
        return events
    }

    /** Two-dimensional Saint-Venant shallow-water fluxes; pairwise transfers conserve water volume. */
    private fun solveShallowWater(waves:List<DisasterState>,cells:List<HazardTerrainCell>,dt:Float,events:MutableList<DisasterPhysicsEvent>) {
        if(cells.size<2)return
        val depth=cells.associate{it.id to it.surfaceWaterDepthMeters}.toMutableMap()
        val steps=ceil(dt/0.04f).toInt().coerceIn(1,250)
        val step=dt/steps
        repeat(steps) {
            val delta=cells.associate{it.id to 0f}.toMutableMap()
            for(i in cells.indices)for(j in i+1 until cells.size) {
                val a=cells[i];val b=cells[j]
                val dx=b.center.x-a.center.x;val dz=b.center.z-a.center.z
                val d=sqrt(dx*dx+dz*dz)
                val spacing=(a.radius+b.radius)*1.35f
                if(d<=0.001f||d>spacing)continue
                val headA=a.elevationMeters+(depth[a.id]?:0f)
                val headB=b.elevationMeters+(depth[b.id]?:0f)
                val difference=headA-headB
                if(abs(difference)<0.0001f)continue
                val donor=if(difference>0f)a else b
                val receiver=if(difference>0f)b else a
                val available=((depth[donor.id]?:0f)+(delta[donor.id]?:0f)).coerceAtLeast(0f)
                if(available<=0f)continue
                val waveBoost=waves.filter{distance(it.center,donor.center)<=it.radius}.maxOfOrNull{it.intensity}?:0f
                val donorArea=PI.toFloat()*donor.radius*donor.radius
                val receiverArea=PI.toFloat()*receiver.radius*receiver.radius
                val sharedArea=PI.toFloat()*min(a.radius,b.radius).pow(2)
                val flux=(sqrt(9.81f*max(available,0.001f))*abs(difference)/d*step*0.18f*(1f+waveBoost)).coerceAtMost(available*0.22f)
                val transferredVolume=(flux*sharedArea).coerceAtMost(available*donorArea*0.25f)
                delta[donor.id]=(delta[donor.id]?:0f)-transferredVolume/donorArea
                delta[receiver.id]=(delta[receiver.id]?:0f)+transferredVolume/receiverArea
            }
            cells.forEach{c->depth[c.id]=((depth[c.id]?:0f)+(delta[c.id]?:0f)).coerceAtLeast(0f)}
        }
        waterDepths.clear()
        cells.forEach{c->
            val next=depth[c.id]?:c.surfaceWaterDepthMeters
            waterDepths[c.id]=next
            if(abs(next-c.surfaceWaterDepthMeters)>0.0001f)events+=DisasterPhysicsEvent("TSUNAMI_SHALLOW_WATER_DEPTH",waves.first().id,c.id,next-c.surfaceWaterDepthMeters)
        }
    }

    /** Lava moves to lower neighboring cells; cooling raises viscosity until the flow solidifies. */
    private fun solveLava(scene:GameObjectScene,cells:List<HazardTerrainCell>,dt:Float,
        destruction:EnvironmentDestructionSystem?,events:MutableList<DisasterPhysicsEvent>) {
        val updates=linkedMapOf<String,LavaFlowCell>()
        lava.values.toList().forEach{flow->
            val nearest=cells.minByOrNull{distance(it.center,flow.position)}
            val cooling=(0.045f*dt).coerceAtMost(1f)
            val temperature=(flow.temperatureCelsius-18f*dt).coerceAtLeast(20f)
            val solid=(flow.solidifiedFraction+cooling*(1f+(900f-temperature).coerceAtLeast(0f)/500f)).coerceIn(0f,1f)
            val movable=flow.volumeCubicMeters*(1f-solid)
            var position=flow.position
            if(nearest!=null&&flow.volumeCubicMeters>0.001f&&solid<0.98f) {
                val target=cells.filter{it.id!=nearest.id&&horizontalDistance(it.center,nearest.center)<=
                    (it.radius+nearest.radius)*1.5f&&it.elevationMeters<nearest.elevationMeters}
                    .minByOrNull{it.elevationMeters}
                if(target!=null) {
                    val slope=((nearest.elevationMeters-target.elevationMeters)/(distance(nearest.center,target.center).coerceAtLeast(0.1f))).coerceIn(0f,2f)
                    val viscosity=(1f-solid).pow(2)*(temperature/1100f).coerceIn(0f,1f)
                    val travel=(0.12f+0.55f*slope.coerceAtMost(1f))*viscosity*dt
                    val fraction=travel.coerceIn(0f,0.35f)
                    position=Float3(flow.position.x+(target.center.x-flow.position.x)*fraction,
                        flow.position.y+(target.elevationMeters+0.03f-flow.position.y)*fraction,flow.position.z+(target.center.z-flow.position.z)*fraction)
                    if(fraction>0.001f)events+=DisasterPhysicsEvent("LAVA_FLOW",flow.id,target.id,flow.volumeCubicMeters*fraction)
                }
            }
            updates[flow.id]=flow.copy(position=position,temperatureCelsius=temperature,solidifiedFraction=solid)
            val thermalRadius=(flow.volumeCubicMeters.pow(1f/3f)*1.6f).coerceAtLeast(0.5f)
            scene.all().filter{it.active&&it.type!=GameObjectType.PARTICLE_SYSTEM&&distance(it.transform.position,position)<thermalRadius}.forEach{obj->
                obj.rigidBody?.let{rb->obj.rigidBody=rb.copy(linearVelocity=Float3(rb.linearVelocity.x,rb.linearVelocity.y+dt*0.8f,rb.linearVelocity.z))}
                if(destruction!=null)destruction.structures().filter{it.rootObjectId==obj.id&&!it.destroyed}.forEach{s->
                    val damage=dt*(temperature/1100f)*3f
                    if(damage>0f){destruction.applyDamage(scene,s.id,damage);events+=DisasterPhysicsEvent("LAVA_THERMAL_DAMAGE",flow.id,s.id,damage)}
                }
            }
        }
        lava.putAll(updates)
        syncLavaGeometry(scene)
    }

    /** Creates renderable solid/liquid lava volumes from the physical cell state. */
    private fun syncLavaGeometry(scene:GameObjectScene) {
        val vertices=listOf(Float3(-0.5f,0f,-0.5f),Float3(0.5f,0f,-0.5f),Float3(0.5f,0f,0.5f),Float3(-0.5f,0f,0.5f),
            Float3(-0.5f,1f,-0.5f),Float3(0.5f,1f,-0.5f),Float3(0.5f,1f,0.5f),Float3(-0.5f,1f,0.5f))
        val indices=listOf(0,2,1,0,3,2,4,5,6,4,6,7,0,1,5,0,5,4,1,2,6,1,6,5,2,3,7,2,7,6,3,0,4,3,4,7)
        val mesh=EditableMesh(vertices,indices)
        lava.values.forEach{flow->
            val objectId=lavaVisuals[flow.id]
            val obj=objectId?.let{scene.find(it)}?:scene.create(GameObjectType.CUBE,"Lava Flow ${flow.id}").also{lavaVisuals[flow.id]=it.id}
            val size=flow.volumeCubicMeters.pow(1f/3f).coerceAtLeast(0.2f)
            val heat=((flow.temperatureCelsius-20f)/1080f).coerceIn(0f,1f)
            val liquid=1f-flow.solidifiedFraction
            val color=Float3(0.12f+0.88f*heat*liquid,0.07f+0.24f*heat*liquid,0.055f+0.025f*heat*liquid)
            obj.transform=ObjectTransform(position=flow.position,scale=Float3(size*1.4f,size*0.28f,size*1.4f))
            obj.mesh=MeshComponent(GameObjectType.CUBE,color)
            obj.meshFilter=MeshFilterComponent(GameObjectType.CUBE)
            obj.meshRenderer=MeshRendererComponent()
            obj.editableMesh=mesh
            obj.material=MaterialComponent(color,metallic=0.08f,roughness=0.28f+flow.solidifiedFraction*0.68f,
                emissive=Float3(heat*liquid*0.85f,heat*liquid*0.22f,heat*liquid*0.025f))
            obj.collider=ColliderComponent(ColliderShape.BOX,true,radius=size*0.7f,height=size*0.28f)
        }
    }

    /** 3-D hurricane wind field: vortex forcing, pressure projection and cloud-water transport. */
    private fun solveAtmosphere(scene:GameObjectScene,h:DisasterState,dt:Float,events:MutableList<DisasterPhysicsEvent>) {
        val n=8;val m=4;val cellSize=(h.radius*2f/n).coerceAtLeast(1f)
        air.forEach{(k,v)->
            val x=h.center.x+(k.x-(n-1)*0.5f)*cellSize
            val z=h.center.z+(k.z-(n-1)*0.5f)*cellSize
            val dx=x-h.center.x;val dz=z-h.center.z;val r=sqrt(dx*dx+dz*dz).coerceAtLeast(1f)
            val radial=exp(-r/(h.radius*0.75f).coerceAtLeast(1f))
            val tangential=h.intensity*48f*radial
            v.vx+=(-dz/r*tangential-v.vx*0.16f)*dt
            v.vz+=(dx/r*tangential-v.vz*0.16f)*dt
            v.vy+=(h.intensity*2.8f*radial-v.vy*0.12f)*dt
            v.pressure=-h.intensity*7000f*radial
            v.cloud=(v.cloud+(h.intensity*0.12f-v.cloud*0.025f)*dt).coerceIn(0f,1f)
        }
        // Jacobi pressure correction approximately projects the velocity field to low divergence.
        val divergence=mutableMapOf<AirKey,Float>()
        air.forEach{(k,v)->
            val xp=air[AirKey(k.x+1,k.y,k.z)]?:v;val xm=air[AirKey(k.x-1,k.y,k.z)]?:v
            val yp=air[AirKey(k.x,k.y+1,k.z)]?:v;val ym=air[AirKey(k.x,k.y-1,k.z)]?:v
            val zp=air[AirKey(k.x,k.y,k.z+1)]?:v;val zm=air[AirKey(k.x,k.y,k.z-1)]?:v
            divergence[k]=((xp.vx-xm.vx)+(yp.vy-ym.vy)+(zp.vz-zm.vz))/(2f*cellSize)
        }
        repeat(8) {
            val next=mutableMapOf<AirKey,Float>()
            air.forEach{(k,v)->
                val neighbors=listOf(AirKey(k.x+1,k.y,k.z),AirKey(k.x-1,k.y,k.z),AirKey(k.x,k.y+1,k.z),AirKey(k.x,k.y-1,k.z),AirKey(k.x,k.y,k.z+1),AirKey(k.x,k.y,k.z-1))
                    .mapNotNull{air[it]?.pressure}
                next[k]=if(neighbors.isEmpty())v.pressure else (neighbors.sum()-(divergence[k]?:0f)*cellSize*cellSize)/neighbors.size
            }
            next.forEach{(k,p)->air[k]?.pressure=p}
        }
        air.forEach{(k,v)->
            val xp=air[AirKey(k.x+1,k.y,k.z)]?.pressure?:v.pressure
            val xm=air[AirKey(k.x-1,k.y,k.z)]?.pressure?:v.pressure
            val zp=air[AirKey(k.x,k.y,k.z+1)]?.pressure?:v.pressure
            val zm=air[AirKey(k.x,k.y,k.z-1)]?.pressure?:v.pressure
            v.vx-=dt*(xp-xm)/(2f*cellSize*1.2f)
            v.vz-=dt*(zp-zm)/(2f*cellSize*1.2f)
        }
        scene.all().filter{it.active&&it.rigidBody!=null&&distance(it.transform.position,h.center)<=h.radius}.forEach{obj->
            val kx=(((obj.transform.position.x-h.center.x)/cellSize)+(n-1)*0.5f).roundToInt().coerceIn(0,n-1)
            val kz=(((obj.transform.position.z-h.center.z)/cellSize)+(n-1)*0.5f).roundToInt().coerceIn(0,n-1)
            val ky=((obj.transform.position.y-h.center.y)/cellSize+1.5f).roundToInt().coerceIn(0,m-1)
            val v=air[AirKey(kx,ky,kz)]?:return@forEach
            val rb=obj.rigidBody!!
            val forceScale=dt*0.9f/rb.mass
            obj.rigidBody=rb.copy(linearVelocity=Float3(rb.linearVelocity.x+v.vx*forceScale,rb.linearVelocity.y+v.vy*forceScale,rb.linearVelocity.z+v.vz*forceScale))
            events+=DisasterPhysicsEvent("HURRICANE_3D_AIR_FORCE",h.id,obj.id,sqrt(v.vx*v.vx+v.vy*v.vy+v.vz*v.vz))
        }
    }

    /** Discrete-element granular solver with gravity, pair contacts, friction and terrain support. */
    private fun solveGranular(scene:GameObjectScene,terrain:List<HazardTerrainCell>,dt:Float,events:MutableList<DisasterPhysicsEvent>) {
        val steps=ceil(dt/0.02f).toInt().coerceIn(1,500);val step=dt/steps
        repeat(steps) {
            val particles=debris.values.toList()
            particles.forEach{p->
                var vx=p.velocity.x*0.995f;var vy=p.velocity.y-9.81f*step;var vz=p.velocity.z*0.995f
                var x=p.position.x+vx*step;var y=p.position.y+vy*step;var z=p.position.z+vz*step
                val ground=terrain.minByOrNull{distance(it.center,Float3(x,it.center.y,z))}
                if(ground!=null) {
                    val floor=ground.elevationMeters+p.radius
                    if(y<floor){y=floor;vy=abs(vy)*0.12f;vx*=0.72f;vz*=0.72f}
                }
                debris[p.id]=p.copy(position=Float3(x,y,z),velocity=Float3(vx,vy,vz))
            }
            val current=debris.values.toList()
            for(i in current.indices)for(j in i+1 until current.size) {
                val a=current[i];val b=current[j]
                val dx=b.position.x-a.position.x;val dy=b.position.y-a.position.y;val dz=b.position.z-a.position.z
                val d=sqrt(dx*dx+dy*dy+dz*dz);val minD=a.radius+b.radius
                if(d<minD&&d>0.0001f) {
                    val nx=dx/d;val ny=dy/d;val nz=dz/d
                    val relative=(b.velocity.x-a.velocity.x)*nx+(b.velocity.y-a.velocity.y)*ny+(b.velocity.z-a.velocity.z)*nz
                    val impulse=(-(1.0f+0.12f)*relative/(1f/a.massKg+1f/b.massKg)).coerceAtLeast(0f)
                    val correction=(minD-d)*0.5f
                    debris[a.id]=a.copy(position=Float3(a.position.x-nx*correction,a.position.y-ny*correction,a.position.z-nz*correction),
                        velocity=Float3(a.velocity.x-impulse*nx/a.massKg,a.velocity.y-impulse*ny/a.massKg,a.velocity.z-impulse*nz/a.massKg))
                    debris[b.id]=b.copy(position=Float3(b.position.x+nx*correction,b.position.y+ny*correction,b.position.z+nz*correction),
                        velocity=Float3(b.velocity.x+impulse*nx/b.massKg,b.velocity.y+impulse*ny/b.massKg,b.velocity.z+impulse*nz/b.massKg))
                }
            }
        }
        val particles=debris.values.toList()
        scene.all().filter{it.active&&it.rigidBody!=null&&it.type!=GameObjectType.PARTICLE_SYSTEM}.forEach{obj->
            val hit=particles.firstOrNull{distance(it.position,obj.transform.position)<it.radius+obj.collider?.radius.orZero()}
            if(hit!=null) {
                val rb=obj.rigidBody!!;val speed=sqrt(hit.velocity.x.pow(2)+hit.velocity.y.pow(2)+hit.velocity.z.pow(2))
                obj.rigidBody=rb.copy(linearVelocity=Float3(rb.linearVelocity.x+hit.velocity.x*hit.massKg/rb.mass,
                    rb.linearVelocity.y+hit.velocity.y*hit.massKg/rb.mass,rb.linearVelocity.z+hit.velocity.z*hit.massKg/rb.mass))
                events+=DisasterPhysicsEvent("LANDSLIDE_GRANULAR_IMPACT",hit.id.toString(),obj.id,speed*hit.massKg)
            }
        }
        debris.entries.removeAll{(_,p)->p.position.y< -1000f||simulatedSeconds>3600f}
    }

    private fun Float?.orZero()=this?:0f
    private fun horizontalDistance(a:Float3,b:Float3):Float {val x=a.x-b.x;val z=a.z-b.z;return sqrt(x*x+z*z)}
    private fun distance(a:Float3,b:Float3):Float {val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return sqrt(x*x+y*y+z*z)}
}
