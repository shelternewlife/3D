package com.devimpact.gamestudio.core

import kotlin.math.*

/** Cell-centred 3-D incompressible flow solver. Velocities are advected in all axes and
 * pressure is projected with a 3-D Poisson solve; this is a game-scale solver, not LES/DNS. */
data class Fluid3DSettings(
    val nx:Int=24,val ny:Int=16,val nz:Int=24,val cellSize:Float=0.5f,
    val pressureIterations:Int=32,val viscosity:Float=0.0009f,val turbulenceCoefficient:Float=0.12f,
    val gravity:Float3=Float3(0f,-9.81f,0f)
) {
    init { require(nx in 4..96&&ny in 4..96&&nz in 4..96&&cellSize.isFinite()&&cellSize>0f&&pressureIterations in 4..128&&viscosity.isFinite()&&viscosity>=0f&&turbulenceCoefficient.isFinite()&&turbulenceCoefficient in 0f..1f) }
}
data class Fluid3DState(val velocity:Float3,val pressurePascals:Float,val divergencePerSecond:Float)
data class Fluid3DReport(val elapsedSeconds:Double,val maximumSpeed:Float,val rmsDivergence:Float,val pressureIterations:Int)

class IncompressibleFluid3D(val settings:Fluid3DSettings=Fluid3DSettings()) {
    private val sx=settings.nx; private val sy=settings.ny; private val sz=settings.nz
    private val count=sx*sy*sz
    private var vx=FloatArray(count); private var vy=FloatArray(count); private var vz=FloatArray(count)
    private var pressure=FloatArray(count); private var solid=BooleanArray(count)
    private var elapsed=0.0
    val elapsedSeconds:Double get()=elapsed
    private fun id(x:Int,y:Int,z:Int)=(z*sy+y)*sx+x
    private fun inside(x:Int,y:Int,z:Int)=x in 0 until sx&&y in 0 until sy&&z in 0 until sz
    private fun clampX(x:Int)=x.coerceIn(0,sx-1)
    private fun clampY(y:Int)=y.coerceIn(0,sy-1)
    private fun clampZ(z:Int)=z.coerceIn(0,sz-1)
    fun setSolid(x:Int,y:Int,z:Int,value:Boolean=true){require(inside(x,y,z));solid[id(x,y,z)]=value;if(value){val i=id(x,y,z);vx[i]=0f;vy[i]=0f;vz[i]=0f}}
    fun addImpulse(x:Int,y:Int,z:Int,impulse:Float3,radiusCells:Float=2f){
        require(inside(x,y,z)&&radiusCells.isFinite()&&radiusCells>0f)
        for(k in max(0,z-radiusCells.toInt()-1)..min(sz-1,z+radiusCells.toInt()+1))
            for(j in max(0,y-radiusCells.toInt()-1)..min(sy-1,y+radiusCells.toInt()+1))
                for(i in max(0,x-radiusCells.toInt()-1)..min(sx-1,x+radiusCells.toInt()+1)){
                    val d=sqrt(((i-x)*(i-x)+(j-y)*(j-y)+(k-z)*(k-z)).toFloat())
                    if(d<=radiusCells&&!solid[id(i,j,k)]){val f=(1f-d/radiusCells).pow(2);val q=id(i,j,k);vx[q]+=impulse.x*f;vy[q]+=impulse.y*f;vz[q]+=impulse.z*f}
                }
    }
    fun sample(x:Int,y:Int,z:Int):Fluid3DState {
        require(inside(x,y,z));val q=id(x,y,z)
        return Fluid3DState(Float3(vx[q],vy[q],vz[q]),pressure[q]*1000f,divergenceAt(x,y,z,vx,vy,vz))
    }
    fun advance(deltaSeconds:Float):Fluid3DReport {
        require(deltaSeconds.isFinite()&&deltaSeconds in 0f..0.1f)
        if(deltaSeconds==0f)return report()
        val dt=deltaSeconds
        val oldX=vx;val oldY=vy;val oldZ=vz
        val nextX=FloatArray(count);val nextY=FloatArray(count);val nextZ=FloatArray(count)
        for(k in 1 until sz-1)for(j in 1 until sy-1)for(i in 1 until sx-1){
            val q=id(i,j,k);if(solid[q])continue
            val bx=i-oldX[q]*dt/settings.cellSize;val by=j-oldY[q]*dt/settings.cellSize;val bz=k-oldZ[q]*dt/settings.cellSize
            val adv=sampleVelocity(bx,by,bz,oldX,oldY,oldZ)
            nextX[q]=adv.x+settings.gravity.x*dt
            nextY[q]=adv.y+settings.gravity.y*dt
            nextZ[q]=adv.z+settings.gravity.z*dt
        }
        vx=nextX;vy=nextY;vz=nextZ
        if(settings.viscosity>0f) diffuse(dt)
        project(dt)
        enforceBoundaries()
        elapsed+=dt
        return report()
    }
    private fun sampleVelocity(x:Float,y:Float,z:Float,a:FloatArray,b:FloatArray,c:FloatArray):Float3 {
        val px=x.coerceIn(0f,(sx-1).toFloat());val py=y.coerceIn(0f,(sy-1).toFloat());val pz=z.coerceIn(0f,(sz-1).toFloat())
        val x0=px.toInt();val y0=py.toInt();val z0=pz.toInt();val x1=min(x0+1,sx-1);val y1=min(y0+1,sy-1);val z1=min(z0+1,sz-1)
        val tx=px-x0;val ty=py-y0;val tz=pz-z0
        fun interp(v:FloatArray):Float {
            fun lerp(a:Float,b:Float,t:Float)=a+(b-a)*t
            val c00=lerp(v[id(x0,y0,z0)],v[id(x1,y0,z0)],tx);val c10=lerp(v[id(x0,y1,z0)],v[id(x1,y1,z0)],tx)
            val c01=lerp(v[id(x0,y0,z1)],v[id(x1,y0,z1)],tx);val c11=lerp(v[id(x0,y1,z1)],v[id(x1,y1,z1)],tx)
            return lerp(lerp(c00,c10,ty),lerp(c01,c11,ty),tz)
        }
        return Float3(interp(a),interp(b),interp(c))
    }
    /** Smagorinsky sub-grid eddy viscosity adds a practical LES turbulence closure. */
    private fun diffuse(dt:Float){
        repeat(8){
            val ax=vx.copyOf();val ay=vy.copyOf();val az=vz.copyOf()
            for(k in 1 until sz-1)for(j in 1 until sy-1)for(i in 1 until sx-1){
                val q=id(i,j,k);if(solid[q])continue
                val n=listOf(id(i-1,j,k),id(i+1,j,k),id(i,j-1,k),id(i,j+1,k),id(i,j,k-1),id(i,j,k+1)).filter{!solid[it]}
                if(n.isEmpty())continue
                val h=2f*settings.cellSize
                val duDx=(ax[id(i+1,j,k)]-ax[id(i-1,j,k)])/h
                val duDy=(ax[id(i,j+1,k)]-ax[id(i,j-1,k)])/h
                val duDz=(ax[id(i,j,k+1)]-ax[id(i,j,k-1)])/h
                val dvDx=(ay[id(i+1,j,k)]-ay[id(i-1,j,k)])/h
                val dvDy=(ay[id(i,j+1,k)]-ay[id(i,j-1,k)])/h
                val dvDz=(ay[id(i,j,k+1)]-ay[id(i,j,k-1)])/h
                val dwDx=(az[id(i+1,j,k)]-az[id(i-1,j,k)])/h
                val dwDy=(az[id(i,j+1,k)]-az[id(i,j-1,k)])/h
                val dwDz=(az[id(i,j,k+1)]-az[id(i,j,k-1)])/h
                val sxy=0.5f*(duDy+dvDx);val sxz=0.5f*(duDz+dwDx);val syz=0.5f*(dvDz+dwDy)
                val strain=sqrt(2f*(duDx*duDx+dvDy*dvDy+dwDz*dwDz+2f*(sxy*sxy+sxz*sxz+syz*syz)))
                val filterLength=settings.turbulenceCoefficient*settings.cellSize
                val eddyViscosity=filterLength*filterLength*strain
                val alpha=(settings.viscosity+eddyViscosity)*dt/(settings.cellSize*settings.cellSize)
                vx[q]=(ax[q]+alpha*n.sumOf{ax[it].toDouble()}.toFloat())/(1f+alpha*n.size)
                vy[q]=(ay[q]+alpha*n.sumOf{ay[it].toDouble()}.toFloat())/(1f+alpha*n.size)
                vz[q]=(az[q]+alpha*n.sumOf{az[it].toDouble()}.toFloat())/(1f+alpha*n.size)
            }
        }
    }
    private fun project(dt:Float){
        val div=FloatArray(count);val h=2f*settings.cellSize
        for(k in 1 until sz-1)for(j in 1 until sy-1)for(i in 1 until sx-1){
            val q=id(i,j,k);if(solid[q])continue
            div[q]=((vx[id(i+1,j,k)]-vx[id(i-1,j,k)])+(vy[id(i,j+1,k)]-vy[id(i,j-1,k)])+(vz[id(i,j,k+1)]-vz[id(i,j,k-1)]))/h
        }
        pressure.fill(0f)
        repeat(settings.pressureIterations){
            val next=pressure.copyOf()
            for(k in 1 until sz-1)for(j in 1 until sy-1)for(i in 1 until sx-1){
                val q=id(i,j,k);if(solid[q])continue
                val ns=listOf(id(i-1,j,k),id(i+1,j,k),id(i,j-1,k),id(i,j+1,k),id(i,j,k-1),id(i,j,k+1)).filter{!solid[it]}
                if(ns.isNotEmpty())next[q]=(ns.sumOf{pressure[it].toDouble()}.toFloat()-div[q]*settings.cellSize*settings.cellSize/dt)/ns.size
            }
            pressure=next
        }
        val scale=dt/(2f*settings.cellSize)
        for(k in 1 until sz-1)for(j in 1 until sy-1)for(i in 1 until sx-1){
            val q=id(i,j,k);if(solid[q])continue
            vx[q]-=(pressure[id(i+1,j,k)]-pressure[id(i-1,j,k)])*scale
            vy[q]-=(pressure[id(i,j+1,k)]-pressure[id(i,j-1,k)])*scale
            vz[q]-=(pressure[id(i,j,k+1)]-pressure[id(i,j,k-1)])*scale
        }
    }
    private fun enforceBoundaries(){
        for(k in 0 until sz)for(j in 0 until sy)for(i in 0 until sx){
            val q=id(i,j,k)
            if(solid[q]||i==0||j==0||k==0||i==sx-1||j==sy-1||k==sz-1){vx[q]=0f;vy[q]=0f;vz[q]=0f}
        }
    }
    private fun divergenceAt(x:Int,y:Int,z:Int,a:FloatArray,b:FloatArray,c:FloatArray):Float {
        if(x !in 1 until sx-1||y !in 1 until sy-1||z !in 1 until sz-1)return 0f
        val h=2f*settings.cellSize
        return ((a[id(x+1,y,z)]-a[id(x-1,y,z)])+(b[id(x,y+1,z)]-b[id(x,y-1,z)])+(c[id(x,y,z+1)]-c[id(x,y,z-1)]))/h
    }
    private fun report():Fluid3DReport {
        var maxSpeed=0f;var sum=0.0;var n=0
        for(k in 1 until sz-1)for(j in 1 until sy-1)for(i in 1 until sx-1){val q=id(i,j,k);if(solid[q])continue
            maxSpeed=max(maxSpeed,sqrt(vx[q]*vx[q]+vy[q]*vy[q]+vz[q]*vz[q]))
            val d=divergenceAt(i,j,k,vx,vy,vz);sum+=d*d;n++
        }
        return Fluid3DReport(elapsed,maxSpeed,sqrt(sum/max(n,1)).toFloat(),settings.pressureIterations)
    }
}

/** Destructible mesh fracture. Each shard is a separate editable mesh with its own
 * rigid body and collider, so the scene's ordinary collision solver handles impacts. */
data class RockFractureReport(val sourceId:String,val fragmentIds:List<String>,val removedTriangles:Int)
object RockFractureSystem {
    fun fracture(scene:GameObjectScene,objectId:String,impact:Float3,energyJoules:Float,fragmentCount:Int=8):RockFractureReport {
        require(energyJoules.isFinite()&&energyJoules>0f&&fragmentCount in 2..64)
        val source=scene.all().firstOrNull{it.id==objectId}?:error("Rock object not found.")
        val mesh=source.editableMesh?:error("Rock requires an editable triangle mesh.")
        require(mesh.triangleCount>=fragmentCount*2){"Mesh has too few triangles for the requested fragment count."}
        val groups=Array(fragmentCount){mutableListOf<Int>()}
        for(t in 0 until mesh.triangleCount)groups[t%fragmentCount]+=t
        val ids=mutableListOf<String>()
        groups.forEachIndexed{g,triangles->
            val sourceIndices=triangles.flatMap{t->mesh.indices.subList(t*3,t*3+3)}
            val points=sourceIndices.map{mesh.vertices[it]}
            val center=Float3(points.map{it.x}.average().toFloat(),points.map{it.y}.average().toFloat(),points.map{it.z}.average().toFloat())
            val shardVertices=mutableListOf<Float3>();val shardIndices=mutableListOf<Int>()
            triangles.forEach{triangle->
                val a=mesh.vertices[mesh.indices[triangle*3]]
                val b=mesh.vertices[mesh.indices[triangle*3+1]]
                val c=mesh.vertices[mesh.indices[triangle*3+2]]
                val base=shardVertices.size
                shardVertices+=listOf(
                    Float3(a.x-center.x,a.y-center.y,a.z-center.z),
                    Float3(b.x-center.x,b.y-center.y,b.z-center.z),
                    Float3(c.x-center.x,c.y-center.y,c.z-center.z),
                    Float3(0f,0f,0f))
                shardIndices.addAll(listOf(base,base+1,base+2,base,base+3,base+1,
                    base+1,base+3,base+2,base+2,base+3,base))
            }
            val shardMesh=EditableMesh(shardVertices,shardIndices)
            val mass=(source.rigidBody?.mass?:max(1f,energyJoules/1000f))/fragmentCount
            val dx=center.x*source.transform.scale.x;val dy=center.y*source.transform.scale.y;val dz=center.z*source.transform.scale.z
            val p=source.transform.position
            val radial=Float3(p.x+dx-impact.x,p.y+dy-impact.y,p.z+dz-impact.z)
            val len=sqrt(radial.x*radial.x+radial.y*radial.y+radial.z*radial.z).coerceAtLeast(0.001f)
            val kick=energyJoules.coerceAtMost(5000f)/(mass*len*fragmentCount)
            val shardRadius=shardVertices.maxOf{sqrt(it.x*it.x+it.y*it.y+it.z*it.z)}.coerceAtLeast(0.025f)
            val shard=GameObject(name=source.name+" Fragment "+(g+1),type=GameObjectType.CUBE,
                transform=source.transform.copy(position=Float3(p.x+dx,p.y+dy,p.z+dz)),
                mesh=MeshComponent(GameObjectType.CUBE,source.mesh?.color?:Float3(0.35f,0.32f,0.29f)),
                meshFilter=MeshFilterComponent(GameObjectType.CUBE),meshRenderer=MeshRendererComponent(),
                editableMesh=shardMesh,material=source.material?:MaterialComponent(color=Float3(0.35f,0.32f,0.29f),roughness=0.94f),
                collider=ColliderComponent(ColliderShape.SPHERE,radius=shardRadius),
                rigidBody=RigidBodyComponent(mass=mass,restitution=0.18f,linearDamping=0.08f,
                    linearVelocity=Float3(radial.x/len*kick,radial.y/len*kick,radial.z/len*kick)))
            scene.add(shard);ids+=shard.id
        }
        scene.remove(objectId)
        return RockFractureReport(objectId,ids,mesh.triangleCount)
    }
}

/** Creates a hollow tunnel liner mesh along a 3-D polyline and cuts the surface terrain
 * at the portals. Geological strata are excavated separately by the caller's column ID. */
data class TunnelBuildReport(val tunnelObjectId:String,val terrainVerticesCut:Int,val lengthMeters:Float,val excavatedVolumeCubicMeters:Float)
object TunnelExcavationSystem {
    fun excavate(scene:GameObjectScene,terrainId:String,path:List<Float3>,radius:Float,columnId:String,
        geology:MarineHydrologyGeologySystem?=null):TunnelBuildReport {
        require(path.size>=2&&radius.isFinite()&&radius in 0.5f..20f)
        val terrain=scene.all().firstOrNull{it.id==terrainId}?:error("Terrain object not found.")
        val mesh=terrain.editableMesh?:error("Terrain needs an editable mesh.")
        val localPath=path.map{p->Float3((p.x-terrain.transform.position.x)/terrain.transform.scale.x,
            (p.y-terrain.transform.position.y)/terrain.transform.scale.y,(p.z-terrain.transform.position.z)/terrain.transform.scale.z)}
        val localRadius=radius/min(terrain.transform.scale.x,terrain.transform.scale.z)
        val vertices=mesh.vertices.map{v->
            val near=localPath.minOf{p->sqrt((v.x-p.x).pow(2)+(v.z-p.z).pow(2))}
            if(near<localRadius&&v.y>localPath.minOf{it.y}-localRadius*0.2f)v.copy(y=localPath.minOf{it.y}-localRadius) else v
        }
        val changed=vertices.indices.count{vertices[it]!=mesh.vertices[it]}
        terrain.editableMesh=mesh.copy(vertices=vertices)
        val ring=16;val out=mutableListOf<Float3>();val ix=mutableListOf<Int>()
        for(i in path.indices){
            val a=path[max(0,i-1)];val b=path[min(path.lastIndex,i+1)]
            val dx=b.x-a.x;val dy=b.y-a.y;val dz=b.z-a.z
            val horizontal=sqrt(dx*dx+dz*dz).coerceAtLeast(0.0001f)
            val right=Float3(-dz/horizontal,0f,dx/horizontal)
            for(j in 0 until ring){
                val angle=2f*PI.toFloat()*j/ring
                out+=Float3(path[i].x+right.x*cos(angle)*radius,path[i].y+sin(angle)*radius,path[i].z+right.z*cos(angle)*radius)
            }
        }
        for(i in 0 until path.lastIndex)for(j in 0 until ring){
            val a=i*ring+j;val b=i*ring+(j+1)%ring;val c=(i+1)*ring+j;val d=(i+1)*ring+(j+1)%ring
            ix.addAll(listOf(a,c,b,b,c,d))
        }
        val tunnelMesh=EditableMesh(out,ix)
        val tunnel=GameObject(name="Excavated Tunnel",type=GameObjectType.CUBE,
            mesh=MeshComponent(GameObjectType.CUBE,Float3(0.22f,0.2f,0.18f)),
            meshFilter=MeshFilterComponent(GameObjectType.CUBE),meshRenderer=MeshRendererComponent(),
            editableMesh=tunnelMesh,material=MaterialComponent(Float3(0.22f,0.2f,0.18f),roughness=1f))
        scene.add(tunnel)
        var length=0f
        for(i in 0 until path.lastIndex){val a=path[i];val b=path[i+1];length+=sqrt((b.x-a.x).pow(2)+(b.y-a.y).pow(2)+(b.z-a.z).pow(2))}
        geology?.excavateLayerInterval(columnId,path.maxOf{it.y}+radius,path.minOf{it.y}-radius)
        return TunnelBuildReport(tunnel.id,changed,length,PI.toFloat()*radius*radius*length)
    }
}
