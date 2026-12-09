package com.devimpact.gamestudio.core

/**
 * Transient per-garment simulation owner. The bind mesh is retained separately from the
 * deformed render mesh so skinning weights/topology remain valid across frames and saves.
 */
class ClothSimulationRuntime(
    val bindMesh: EditableMesh,
    val pattern: GarmentPattern,
    val shape: GarmentShape,
    settings: ClothSimulationSettings
) {
    var settings: ClothSimulationSettings = settings
        private set
    var state: ClothSimulationState = ClothSimulation.createState(bindMesh, settings, pattern)
        private set
    var lastFrame: ClothSimulationFrame? = null
        private set

    fun updateSettings(next: ClothSimulationSettings) {
        settings = next
    }

    fun advance(
        deltaSeconds: Float,
        posedGarment: EditableMesh? = null,
        bodyCollider: ClothBodyCollider? = null,
        groundLocalY: Float = Float.NEGATIVE_INFINITY
    ): ClothSimulationFrame {
        posedGarment?.let { ClothSimulation.applySkinningPose(state, it) }
        return ClothSimulation.step(
            bindMesh, state, deltaSeconds, pattern, settings,
            groundLocalY, shape, bodyCollider
        ).also { lastFrame = it }
    }

    companion object {
        /** Converts an actual posed character mesh into garment-local coordinates for contact solving. */
        fun bodyColliderInGarmentSpace(
            bodyMesh: EditableMesh,
            bodyTransform: ObjectTransform,
            garmentTransform: ObjectTransform
        ): ClothBodyCollider {
            val transformed = bodyMesh.copy(vertices = bodyMesh.vertices.map { point ->
                worldToLocal(localToWorld(point, bodyTransform), garmentTransform)
            })
            return ClothSimulation.createBodyCollider(transformed)
        }

        private fun localToWorld(point: Float3, transform: ObjectTransform): Float3 {
            val scaled = Float3(point.x * transform.scale.x, point.y * transform.scale.y, point.z * transform.scale.z)
            return add(rotate(scaled, transform.rotationDegrees), transform.position)
        }

        private fun worldToLocal(point: Float3, transform: ObjectTransform): Float3 {
            val relative = Float3(point.x-transform.position.x, point.y-transform.position.y, point.z-transform.position.z)
            val unrotated = inverseRotate(relative, transform.rotationDegrees)
            return Float3(
                unrotated.x / transform.scale.x.coerceAtLeast(0.000001f),
                unrotated.y / transform.scale.y.coerceAtLeast(0.000001f),
                unrotated.z / transform.scale.z.coerceAtLeast(0.000001f)
            )
        }

        private fun rotate(point: Float3, rotation: Float3): Float3 {
            val rx=Math.toRadians(rotation.x.toDouble()); val ry=Math.toRadians(rotation.y.toDouble()); val rz=Math.toRadians(rotation.z.toDouble())
            val cx=kotlin.math.cos(rx).toFloat(); val sx=kotlin.math.sin(rx).toFloat()
            val cy=kotlin.math.cos(ry).toFloat(); val sy=kotlin.math.sin(ry).toFloat()
            val cz=kotlin.math.cos(rz).toFloat(); val sz=kotlin.math.sin(rz).toFloat()
            val y1=point.y*cx-point.z*sx; val z1=point.y*sx+point.z*cx
            val x2=point.x*cy+z1*sy; val z2=-point.x*sy+z1*cy
            return Float3(x2*cz-y1*sz,x2*sz+y1*cz,z2)
        }

        private fun inverseRotate(point: Float3, rotation: Float3): Float3 {
            val rz=Math.toRadians(-rotation.z.toDouble()); val ry=Math.toRadians(-rotation.y.toDouble()); val rx=Math.toRadians(-rotation.x.toDouble())
            val cz=kotlin.math.cos(rz).toFloat(); val sz=kotlin.math.sin(rz).toFloat()
            val cy=kotlin.math.cos(ry).toFloat(); val sy=kotlin.math.sin(ry).toFloat()
            val cx=kotlin.math.cos(rx).toFloat(); val sx=kotlin.math.sin(rx).toFloat()
            val x1=point.x*cz-point.y*sz; val y1=point.x*sz+point.y*cz
            val x2=x1*cy+point.z*sy; val z2=-x1*sy+point.z*cy
            return Float3(x2,y1*cx-z2*sx,y1*sx+z2*cx)
        }

        private fun add(a: Float3,b: Float3)=Float3(a.x+b.x,a.y+b.y,a.z+b.z)
    }
}
