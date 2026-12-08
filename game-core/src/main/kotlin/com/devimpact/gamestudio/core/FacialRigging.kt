package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

@Serializable
data class FacialVertexWeights(
    val jaw: Float,
    val leftEye: Float,
    val rightEye: Float,
    val leftMouth: Float,
    val rightMouth: Float,
    val leftBrow: Float,
    val rightBrow: Float,
    val eyeVertical: Float
) {
    init {
        require(listOf(jaw,leftEye,rightEye,leftMouth,rightMouth,leftBrow,rightBrow).all { it.isFinite() && it in 0f..1f } && eyeVertical.isFinite() && eyeVertical in -1f..1f)
    }
}

@Serializable
data class FacialRigComponent(
    val bindVertexCount: Int,
    val headHeight: Float,
    val weights: List<FacialVertexWeights>,
    val jawOpen: Float = 0f,
    val smileLeft: Float = 0f,
    val smileRight: Float = 0f,
    val blinkLeft: Float = 0f,
    val blinkRight: Float = 0f,
    val browRaiseLeft: Float = 0f,
    val browRaiseRight: Float = 0f
) {
    init {
        require(bindVertexCount >= 4 && weights.size == bindVertexCount)
        require(headHeight.isFinite() && headHeight > 0f)
        require(listOf(jawOpen,smileLeft,smileRight,blinkLeft,blinkRight,browRaiseLeft,browRaiseRight).all { it.isFinite() && it in 0f..1f })
    }
}

/** CPU facial skin deformation. Bind weights are generated once from the actual head mesh and persisted with the scene. */
object FacialRigging {
    fun generate(mesh: EditableMesh): FacialRigComponent {
        val minX=mesh.vertices.minOf { it.x }; val maxX=mesh.vertices.maxOf { it.x }
        val minY=mesh.vertices.minOf { it.y }; val maxY=mesh.vertices.maxOf { it.y }
        val minZ=mesh.vertices.minOf { it.z }; val maxZ=mesh.vertices.maxOf { it.z }
        val width=(maxX-minX).coerceAtLeast(0.0001f)
        val height=(maxY-minY).coerceAtLeast(0.0001f)
        val depth=(maxZ-minZ).coerceAtLeast(0.0001f)
        val centerX=(minX+maxX)*0.5f
        val frontZ=minZ
        fun gaussian(value:Float, center:Float, radius:Float):Float {
            val d=(value-center)/radius
            return exp(-0.5f*d*d).coerceIn(0f,1f)
        }
        val weights=mesh.vertices.map { p ->
            val upperHead=((p.y-minY)/height).coerceIn(0f,1f)
            val front=gaussian(p.z,frontZ,depth*0.22f)
            val headMask=(gaussian(upperHead,0.91f,0.105f)*front).coerceIn(0f,1f)
            val nx=(p.x-centerX)/width
            val ny=(p.y-minY)/height
            val leftEye=gaussian(nx,-0.145f,0.085f)*gaussian(ny,0.925f,0.025f)*front
            val rightEye=gaussian(nx,0.145f,0.085f)*gaussian(ny,0.925f,0.025f)*front
            val leftMouth=gaussian(nx,-0.105f,0.055f)*gaussian(ny,0.875f,0.025f)*front
            val rightMouth=gaussian(nx,0.105f,0.055f)*gaussian(ny,0.875f,0.025f)*front
            val leftBrow=gaussian(nx,-0.145f,0.10f)*gaussian(ny,0.958f,0.018f)*front
            val rightBrow=gaussian(nx,0.145f,0.10f)*gaussian(ny,0.958f,0.018f)*front
            val jaw=(gaussian(nx,0f,0.19f)*gaussian(ny,0.835f,0.055f)*front*headMask).coerceIn(0f,1f)
            FacialVertexWeights(jaw,leftEye,rightEye,leftMouth,rightMouth,leftBrow,rightBrow,((ny-0.925f)/0.025f).coerceIn(-1f,1f))
        }
        require(weights.any { it.jaw > 0.15f } && weights.any { it.leftEye > 0.15f } && weights.any { it.rightEye > 0.15f }) {
            "Selected mesh does not contain enough front-facing head geometry for facial rigging."
        }
        return FacialRigComponent(mesh.vertices.size,height,weights)
    }

    fun setControl(rig: FacialRigComponent, control: String, value: Float): FacialRigComponent {
        require(value.isFinite() && value in 0f..1f) { "Facial controls must be between 0 and 1." }
        return when(control.lowercase()) {
            "jaw_open" -> rig.copy(jawOpen=value)
            "smile_left" -> rig.copy(smileLeft=value)
            "smile_right" -> rig.copy(smileRight=value)
            "blink_left" -> rig.copy(blinkLeft=value)
            "blink_right" -> rig.copy(blinkRight=value)
            "brow_raise_left" -> rig.copy(browRaiseLeft=value)
            "brow_raise_right" -> rig.copy(browRaiseRight=value)
            else -> error("Unknown facial control: " + control)
        }
    }

    fun reset(rig: FacialRigComponent): FacialRigComponent = rig.copy(
        jawOpen=0f,smileLeft=0f,smileRight=0f,blinkLeft=0f,blinkRight=0f,
        browRaiseLeft=0f,browRaiseRight=0f
    )

    fun deform(mesh: EditableMesh, rig: FacialRigComponent): EditableMesh {
        require(mesh.vertices.size==rig.bindVertexCount) { "Mesh topology changed after facial rigging. Regenerate facial weights." }
        if (listOf(rig.jawOpen,rig.smileLeft,rig.smileRight,rig.blinkLeft,rig.blinkRight,rig.browRaiseLeft,rig.browRaiseRight).all { it==0f }) return mesh
        val moved=mesh.vertices.mapIndexed { index,p ->
            val w=rig.weights[index]
            var x=p.x; var y=p.y; var z=p.z
            y -= rig.jawOpen * w.jaw * rig.headHeight * 0.105f
            z += rig.jawOpen * w.jaw * rig.headHeight * 0.018f
            y += rig.smileLeft * w.leftMouth * rig.headHeight * 0.035f
            y += rig.smileRight * w.rightMouth * rig.headHeight * 0.035f
            z -= (rig.smileLeft*w.leftMouth + rig.smileRight*w.rightMouth) * rig.headHeight * 0.012f
            val leftBlink=rig.blinkLeft*w.leftEye
            val rightBlink=rig.blinkRight*w.rightEye
            y -= (leftBlink+rightBlink) * w.eyeVertical * rig.headHeight * 0.012f
            y += (rig.browRaiseLeft*w.leftBrow + rig.browRaiseRight*w.rightBrow) * rig.headHeight * 0.045f
            Float3(x,y,z)
        }
        val indices=mesh.indices
        val normals=MutableList(moved.size) { Float3() }
        for(i in indices.indices step 3) {
            val a=indices[i]; val b=indices[i+1]; val c=indices[i+2]
            val ab=Float3(moved[b].x-moved[a].x,moved[b].y-moved[a].y,moved[b].z-moved[a].z)
            val ac=Float3(moved[c].x-moved[a].x,moved[c].y-moved[a].y,moved[c].z-moved[a].z)
            val n=Float3(ab.y*ac.z-ab.z*ac.y,ab.z*ac.x-ab.x*ac.z,ab.x*ac.y-ab.y*ac.x)
            for(v in listOf(a,b,c)) normals[v]=Float3(normals[v].x+n.x,normals[v].y+n.y,normals[v].z+n.z)
        }
        // EditableMesh stores positions only; recalculated normals are available to the renderer through vertexNormals.
        return mesh.copy(vertices=moved)
    }
}
