package com.devimpact.gamestudio.core

import kotlin.math.*

/** Surface reconstruction and finite-volume contact coupling for the multiphase grid. */
object MultiphaseSceneCoupling {
    enum class SurfacePhase { LIQUID, GAS }

    /**
     * Extracts an isosurface from cell volume fraction using marching tetrahedra.
     * The returned vertices are world-space coordinates and can be assigned directly
     * to an identity-transformed scene object.
     */
    fun buildSurfaceMesh(
        simulation: MultiphaseMaterialSimulation,
        materialId: String,
        phase: SurfacePhase,
        isoFraction: Float = 0.5f,
        maxTriangles: Int = 30_000
    ): EditableMesh? {
        require(isoFraction.isFinite() && isoFraction in 0.01f..0.99f)
        require(maxTriangles in 12..33_000)
        val s = simulation.settings
        val values = FloatArray(s.nx * s.ny * s.nz)
        fun id(x:Int,y:Int,z:Int) = (z*s.ny+y)*s.nx+x
        for (z in 0 until s.nz) for (y in 0 until s.ny) for (x in 0 until s.nx) {
            val cell = simulation.sample(materialId,x,y,z)
            val materialPhase = if (phase == SurfacePhase.LIQUID) MaterialPhase.LIQUID else MaterialPhase.GAS
            values[id(x,y,z)] = simulation.phaseVolumeFraction(materialId,x,y,z,materialPhase)
        }
        val vertices = mutableListOf<Float3>()
        val indices = mutableListOf<Int>()
        val cubeCorners = arrayOf(
            intArrayOf(0,0,0), intArrayOf(1,0,0), intArrayOf(1,1,0), intArrayOf(0,1,0),
            intArrayOf(0,0,1), intArrayOf(1,0,1), intArrayOf(1,1,1), intArrayOf(0,1,1)
        )
        val tetrahedra = arrayOf(
            intArrayOf(0,5,1,6), intArrayOf(0,1,2,6), intArrayOf(0,2,3,6),
            intArrayOf(0,3,7,6), intArrayOf(0,7,4,6), intArrayOf(0,4,5,6)
        )
        fun point(x:Int,y:Int,z:Int) = Float3(
            s.origin.x+(x+0.5f)*s.cellSizeMeters,
            s.origin.y+(y+0.5f)*s.cellSizeMeters,
            s.origin.z+(z+0.5f)*s.cellSizeMeters
        )
        fun interpolate(a:Float3,b:Float3,va:Float,vb:Float):Float3 {
            val t=((isoFraction-va)/(vb-va)).coerceIn(0f,1f)
            return Float3(a.x+(b.x-a.x)*t,a.y+(b.y-a.y)*t,a.z+(b.z-a.z)*t)
        }
        fun triangle(a:Float3,b:Float3,c:Float3) {
            if (indices.size/3 >= maxTriangles) return
            val base=vertices.size
            vertices.addAll(listOf(a,b,c))
            indices.addAll(listOf(base,base+1,base+2))
        }
        for (z in 0 until s.nz-1) for (y in 0 until s.ny-1) for (x in 0 until s.nx-1) {
            val p=Array(8){i->point(x+cubeCorners[i][0],y+cubeCorners[i][1],z+cubeCorners[i][2])}
            val v=FloatArray(8){i->values[id(x+cubeCorners[i][0],y+cubeCorners[i][1],z+cubeCorners[i][2])]}
            for (tet in tetrahedra) {
                val inside=tet.filter{v[it]>=isoFraction}
                val outside=tet.filter{v[it]<isoFraction}
                if (inside.isEmpty()||outside.isEmpty()) continue
                if (inside.size==1) {
                    val a=inside[0]
                    triangle(interpolate(p[a],p[outside[0]],v[a],v[outside[0]]),
                        interpolate(p[a],p[outside[1]],v[a],v[outside[1]]),
                        interpolate(p[a],p[outside[2]],v[a],v[outside[2]]))
                } else if (inside.size==3) {
                    val a=outside[0]
                    triangle(interpolate(p[a],p[inside[0]],v[a],v[inside[0]]),
                        interpolate(p[a],p[inside[2]],v[a],v[inside[2]]),
                        interpolate(p[a],p[inside[1]],v[a],v[inside[1]]))
                } else {
                    val a=inside[0]; val b=inside[1]; val c=outside[0]; val d=outside[1]
                    val ac=interpolate(p[a],p[c],v[a],v[c]); val ad=interpolate(p[a],p[d],v[a],v[d])
                    val bc=interpolate(p[b],p[c],v[b],v[c]); val bd=interpolate(p[b],p[d],v[b],v[d])
                    triangle(ac,ad,bc); triangle(ad,bd,bc)
                }
            }
            if (indices.size/3 >= maxTriangles) break
        }
        if (vertices.size < 4 || indices.size < 6) return null
        return EditableMesh(vertices,indices)
    }

    /**
     * Creates or updates a real renderable scene object from the reconstructed phase surface.
     * The mesh is regenerated from the live simulation state; null removes an empty surface.
     */
    fun syncSurfaceObject(
        scene: GameObjectScene,
        simulation: MultiphaseMaterialSimulation,
        materialId: String,
        phase: SurfacePhase,
        objectId: String,
        isoFraction: Float = 0.5f
    ): EditableMesh? {
        require(objectId.isNotBlank())
        val mesh=buildSurfaceMesh(simulation,materialId,phase,isoFraction)
        val existing=scene.all().firstOrNull{it.id==objectId}
        if (mesh==null) {
            if (existing!=null) scene.remove(objectId)
            return null
        }
        if (existing!=null) {
            existing.editableMesh=mesh
            existing.active=true
        } else {
            val color=if(phase==SurfacePhase.LIQUID) Float3(0.12f,0.42f,0.88f) else Float3(0.78f,0.84f,0.92f)
            scene.add(GameObject(
                id=objectId,
                name="$materialId ${phase.name.lowercase()} surface",
                type=GameObjectType.CUBE,
                mesh=MeshComponent(GameObjectType.CUBE,color),
                meshFilter=MeshFilterComponent(GameObjectType.CUBE),
                meshRenderer=MeshRendererComponent(),
                editableMesh=mesh,
                material=MaterialComponent(color=color,roughness=0.24f),
                collider=null,
                rigidBody=null
            ))
        }
        return mesh
    }

    /**
     * Samples a collider's occupied volume and applies buoyancy and viscous/inertial drag
     * from the actual wet sample fraction. This avoids treating a barely touched body as
     * fully submerged and accounts for velocity relative to the local fluid field.
     */
    fun applyHydrodynamicContact(scene:GameObjectScene,simulation:MultiphaseMaterialSimulation,dt:Float) {
        require(dt.isFinite() && dt>=0f)
        if(dt<=0f)return
        val materials=simulation.materialIds()
        if(materials.isEmpty())return
        scene.all().filter{it.active&&it.rigidBody?.let{b->!b.isKinematic}==true}.forEach{obj->
            val body=obj.rigidBody?:return@forEach
            val collider=obj.collider?:return@forEach
            val scale=obj.transform.scale
            val hx=when(collider.shape){ColliderShape.BOX->0.5f*scale.x;else->collider.radius*scale.x}
            val hy=when(collider.shape){ColliderShape.BOX->0.5f*scale.y;ColliderShape.SPHERE->collider.radius*scale.y;ColliderShape.CAPSULE->0.5f*collider.height*scale.y}
            val hz=when(collider.shape){ColliderShape.BOX->0.5f*scale.z;else->collider.radius*scale.z}
            val volume=when(collider.shape){
                ColliderShape.BOX->8f*hx*hy*hz
                ColliderShape.SPHERE->4f/3f*PI.toFloat()*hx*hy*hz
                ColliderShape.CAPSULE->PI.toFloat()*hx*hz*max(0f,2f*hy-2f*min(hx,hz))+4f/3f*PI.toFloat()*hx*hz*min(hx,hz)
            }.coerceAtLeast(1e-6f)
            var wetVolume=0f
            var buoyancy=0f
            var dragX=0f;var dragY=0f;var dragZ=0f
            var samples=0
            val n=4
            val validSampleCount=(0 until n).sumOf { iz ->
                (0 until n).sumOf { iy ->
                    (0 until n).count { ix ->
                        val nx=(ix+0.5f)/n*2f-1f;val ny=(iy+0.5f)/n*2f-1f;val nz=(iz+0.5f)/n*2f-1f
                        when(collider.shape){
                            ColliderShape.BOX->true
                            ColliderShape.SPHERE->nx*nx+ny*ny+nz*nz<=1f
                            ColliderShape.CAPSULE->nx*nx+nz*nz<=1f && abs(ny)<=1f
                        }
                    }
                }
            }.coerceAtLeast(1)
            for(iz in 0 until n)for(iy in 0 until n)for(ix in 0 until n){
                val nx=(ix+0.5f)/n*2f-1f;val ny=(iy+0.5f)/n*2f-1f;val nz=(iz+0.5f)/n*2f-1f
                val inside=when(collider.shape){
                    ColliderShape.BOX->true
                    ColliderShape.SPHERE->nx*nx+ny*ny+nz*nz<=1f
                    ColliderShape.CAPSULE->nx*nx+nz*nz<=1f && abs(ny)<=1f
                }
                if(!inside)continue
                samples++
                val world=Float3(obj.transform.position.x+nx*hx,obj.transform.position.y+ny*hy,obj.transform.position.z+nz*hz)
                val state=materials.mapNotNull{simulation.sampleWorld(it,world)}.filter{it.liquidMassKg>1e-7f}.maxByOrNull{it.liquidMassKg}?:continue
                val share=volume/validSampleCount
                wetVolume+=share
                val fluidDensity=max(state.densityKgM3,1f)
                buoyancy+=fluidDensity*share*abs(simulation.settings.gravity.y)
                val rx=state.velocityMetersPerSecond.x-body.linearVelocity.x
                val ry=state.velocityMetersPerSecond.y-body.linearVelocity.y
                val rz=state.velocityMetersPerSecond.z-body.linearVelocity.z
                val speed=sqrt(rx*rx+ry*ry+rz*rz)
                val area=share.pow(2f/3f)
                val viscous=state.dynamicViscosityPaS*area*speed/max(simulation.settings.cellSizeMeters,0.001f)
                val inertial=0.5f*fluidDensity*area*speed*speed
                val force=(viscous+inertial).coerceAtMost(body.mass*80f)
                if(speed>1e-5f){dragX+=force*rx/speed;dragY+=force*ry/speed;dragZ+=force*rz/speed}
            }
            if(samples==0)return@forEach
            val submergedFraction=(wetVolume/volume).coerceIn(0f,1f)
            val ax=dragX/body.mass
            val ay=buoyancy/body.mass+dragY/body.mass
            val az=dragZ/body.mass
            obj.rigidBody=body.copy(linearVelocity=Float3(
                body.linearVelocity.x+ax*dt,
                body.linearVelocity.y+ay*dt,
                body.linearVelocity.z+az*dt
            ))
        }
    }
}
