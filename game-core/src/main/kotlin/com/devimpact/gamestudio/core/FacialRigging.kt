package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.exp

@Serializable
data class FacialVertexWeights(
    val jaw: Float,
    val leftEye: Float,
    val rightEye: Float,
    val leftMouth: Float,
    val rightMouth: Float,
    val leftBrow: Float,
    val rightBrow: Float,
    val eyeVertical: Float,
    val upperLip: Float = 0f,
    val lowerLip: Float = 0f,
    val leftUpperLid: Float = 0f,
    val leftLowerLid: Float = 0f,
    val rightUpperLid: Float = 0f,
    val rightLowerLid: Float = 0f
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
    val browRaiseRight: Float = 0f,
    val upperLipRaise: Float = 0f,
    val lowerLipDrop: Float = 0f,
    val lipPucker: Float = 0f,
    val upperLidLeft: Float = 0f,
    val lowerLidLeft: Float = 0f,
    val upperLidRight: Float = 0f,
    val lowerLidRight: Float = 0f,
    val eyeLookXLeft: Float = 0f,
    val eyeLookYLeft: Float = 0f,
    val eyeLookXRight: Float = 0f,
    val eyeLookYRight: Float = 0f
) {
    init {
        require(bindVertexCount >= 4 && weights.size == bindVertexCount)
        require(headHeight.isFinite() && headHeight > 0f)
        require(listOf(jawOpen,smileLeft,smileRight,blinkLeft,blinkRight,browRaiseLeft,browRaiseRight,upperLipRaise,lowerLipDrop,lipPucker,upperLidLeft,lowerLidLeft,upperLidRight,lowerLidRight).all { it.isFinite() && it in 0f..1f })
        require(listOf(eyeLookXLeft,eyeLookYLeft,eyeLookXRight,eyeLookYRight).all { it.isFinite() && it in -1f..1f })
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
            val upperLip=gaussian(nx,0f,0.11f)*gaussian(ny,0.891f,0.014f)*front
            val lowerLip=gaussian(nx,0f,0.11f)*gaussian(ny,0.859f,0.016f)*front
            val leftUpperLid=gaussian(nx,-0.145f,0.09f)*gaussian(ny,0.942f,0.014f)*front
            val leftLowerLid=gaussian(nx,-0.145f,0.09f)*gaussian(ny,0.908f,0.014f)*front
            val rightUpperLid=gaussian(nx,0.145f,0.09f)*gaussian(ny,0.942f,0.014f)*front
            val rightLowerLid=gaussian(nx,0.145f,0.09f)*gaussian(ny,0.908f,0.014f)*front
            FacialVertexWeights(jaw,leftEye,rightEye,leftMouth,rightMouth,leftBrow,rightBrow,((ny-0.925f)/0.025f).coerceIn(-1f,1f),upperLip,lowerLip,leftUpperLid,leftLowerLid,rightUpperLid,rightLowerLid)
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
            "upper_lip_raise" -> rig.copy(upperLipRaise=value)
            "lower_lip_drop" -> rig.copy(lowerLipDrop=value)
            "lip_pucker" -> rig.copy(lipPucker=value)
            "upper_lid_left" -> rig.copy(upperLidLeft=value)
            "lower_lid_left" -> rig.copy(lowerLidLeft=value)
            "upper_lid_right" -> rig.copy(upperLidRight=value)
            "lower_lid_right" -> rig.copy(lowerLidRight=value)
            "eye_look_x_left" -> rig.copy(eyeLookXLeft=value*2f-1f)
            "eye_look_y_left" -> rig.copy(eyeLookYLeft=value*2f-1f)
            "eye_look_x_right" -> rig.copy(eyeLookXRight=value*2f-1f)
            "eye_look_y_right" -> rig.copy(eyeLookYRight=value*2f-1f)
            else -> error("Unknown facial control: " + control)
        }
    }

    fun reset(rig: FacialRigComponent): FacialRigComponent = rig.copy(
        jawOpen=0f,smileLeft=0f,smileRight=0f,blinkLeft=0f,blinkRight=0f,
        browRaiseLeft=0f,browRaiseRight=0f,upperLipRaise=0f,lowerLipDrop=0f,lipPucker=0f,
        upperLidLeft=0f,lowerLidLeft=0f,upperLidRight=0f,lowerLidRight=0f,
        eyeLookXLeft=0f,eyeLookYLeft=0f,eyeLookXRight=0f,eyeLookYRight=0f
    )

    fun deform(mesh: EditableMesh, rig: FacialRigComponent): EditableMesh {
        require(mesh.vertices.size==rig.bindVertexCount) { "Mesh topology changed after facial rigging. Regenerate facial weights." }
        val controls = listOf(rig.jawOpen,rig.smileLeft,rig.smileRight,rig.blinkLeft,rig.blinkRight,
            rig.browRaiseLeft,rig.browRaiseRight,rig.upperLipRaise,rig.lowerLipDrop,rig.lipPucker,
            rig.upperLidLeft,rig.lowerLidLeft,rig.upperLidRight,rig.lowerLidRight,
            rig.eyeLookXLeft,rig.eyeLookYLeft,rig.eyeLookXRight,rig.eyeLookYRight)
        if (controls.all { it==0f }) return mesh

        val minX=mesh.vertices.minOf { it.x }; val maxX=mesh.vertices.maxOf { it.x }
        val minY=mesh.vertices.minOf { it.y }; val maxY=mesh.vertices.maxOf { it.y }
        val minZ=mesh.vertices.minOf { it.z }; val maxZ=mesh.vertices.maxOf { it.z }
        val pivotX=(minX+maxX)*0.5f
        val pivotY=minY+(maxY-minY)*0.835f
        val pivotZ=minZ+(maxZ-minZ)*0.35f
        val angle=rig.jawOpen*0.42f
        val cosA=kotlin.math.cos(angle); val sinA=kotlin.math.sin(angle)
        val moved=mesh.vertices.mapIndexed { index,p ->
            val w=rig.weights[index]
            var x=p.x; var y=p.y; var z=p.z
            // The mandible rotates around a hinge near the jaw joints rather than translating the chin.
            if (w.jaw>0f && angle>0f) {
                val localY=p.y-pivotY; val localZ=p.z-pivotZ
                val rotatedY=localY*cosA-localZ*sinA
                val rotatedZ=localY*sinA+localZ*cosA
                y += (rotatedY-localY)*w.jaw
                z += (rotatedZ-localZ)*w.jaw
            }
            y += rig.smileLeft*w.leftMouth*rig.headHeight*0.035f
            y += rig.smileRight*w.rightMouth*rig.headHeight*0.035f
            z -= (rig.smileLeft*w.leftMouth+rig.smileRight*w.rightMouth)*rig.headHeight*0.012f

            val leftBlink=rig.blinkLeft*w.leftEye
            val rightBlink=rig.blinkRight*w.rightEye
            y -= leftBlink*w.eyeVertical*rig.headHeight*0.012f
            y -= rightBlink*w.eyeVertical*rig.headHeight*0.012f
            y += rig.browRaiseLeft*w.leftBrow*rig.headHeight*0.045f
            y += rig.browRaiseRight*w.rightBrow*rig.headHeight*0.045f

            // Upper and lower eyelid controls are independent on each eye.
            y -= rig.upperLidLeft*w.leftUpperLid*rig.headHeight*0.018f
            y += rig.lowerLidLeft*w.leftLowerLid*rig.headHeight*0.012f
            y -= rig.upperLidRight*w.rightUpperLid*rig.headHeight*0.018f
            y += rig.lowerLidRight*w.rightLowerLid*rig.headHeight*0.012f
            // Eyeball gaze is represented by a localized eyelid/eye-socket surface shift.
            x += (rig.eyeLookXLeft*w.leftEye+rig.eyeLookXRight*w.rightEye)*rig.headHeight*0.012f
            y += (rig.eyeLookYLeft*w.leftEye+rig.eyeLookYRight*w.rightEye)*rig.headHeight*0.010f

            // Separate upper/lower lip regions allow phoneme articulation without moving the whole mouth.
            y += rig.upperLipRaise*w.upperLip*rig.headHeight*0.028f
            y -= rig.lowerLipDrop*w.lowerLip*rig.headHeight*0.035f
            x += -((p.x-pivotX)/(maxX-minX).coerceAtLeast(0.0001f))*rig.lipPucker*w.upperLip.coerceAtLeast(w.lowerLip)*rig.headHeight*0.035f
            z += rig.lipPucker*(w.upperLip+w.lowerLip)*rig.headHeight*0.018f
            Float3(x,y,z)
        }
        // The viewport recalculates vertex normals from the deformed triangle surface.
        return mesh.copy(vertices=moved)
    }
}
