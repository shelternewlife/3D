package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Serializable
enum class AccessoryKind {
    HAT, GLASSES, EARRINGS, NECKLACE, WATCH, BELT, BACKPACK, STRAP
}

/** Persistent bone attachment metadata. Offset and rotation are expressed in the target bone frame. */
@Serializable
data class AccessoryComponent(
    val kind: AccessoryKind,
    val characterId: String?,
    val boneName: String,
    val anchorAtTail: Boolean = false,
    val offset: Float3 = Float3(),
    val rotationDegrees: Float3 = Float3()
) {
    init {
        require((characterId == null || characterId.isNotBlank()) && boneName.isNotBlank())
        require(listOf(offset.x, offset.y, offset.z, rotationDegrees.x, rotationDegrees.y, rotationDegrees.z).all { it.isFinite() })
    }
}

/** Generates editable, triangulated accessory geometry; no accessory is a viewport-only icon. */
object AccessoryModeling {
    private class Builder {
        val vertices = mutableListOf<Float3>()
        val indices = mutableListOf<Int>()

        fun triangle(a: Int, b: Int, c: Int) {
            indices += a; indices += b; indices += c
        }

        fun box(center: Float3, size: Float3) {
            val x = size.x * .5f; val y = size.y * .5f; val z = size.z * .5f
            val base = vertices.size
            vertices += listOf(
                Float3(center.x-x,center.y-y,center.z-z), Float3(center.x+x,center.y-y,center.z-z),
                Float3(center.x+x,center.y+y,center.z-z), Float3(center.x-x,center.y+y,center.z-z),
                Float3(center.x-x,center.y-y,center.z+z), Float3(center.x+x,center.y-y,center.z+z),
                Float3(center.x+x,center.y+y,center.z+z), Float3(center.x-x,center.y+y,center.z+z)
            )
            val faces = listOf(
                intArrayOf(0,2,1,0,3,2), intArrayOf(4,5,6,4,6,7),
                intArrayOf(0,1,5,0,5,4), intArrayOf(3,7,6,3,6,2),
                intArrayOf(0,4,7,0,7,3), intArrayOf(1,2,6,1,6,5)
            )
            faces.forEach { f -> triangle(base+f[0],base+f[1],base+f[2]); triangle(base+f[3],base+f[4],base+f[5]) }
        }

        /** A capped cylinder whose axis is local Y. */
        fun cylinder(center: Float3, radius: Float, height: Float, segments: Int = 24) {
            val base = vertices.size
            for (y in listOf(-height*.5f,height*.5f)) for (i in 0 until segments) {
                val a = 2.0 * PI * i / segments
                vertices += Float3(center.x + cos(a).toFloat()*radius, center.y+y, center.z + sin(a).toFloat()*radius)
            }
            val bottomCenter = vertices.size
            vertices += Float3(center.x,center.y-height*.5f,center.z)
            val topCenter = vertices.size
            vertices += Float3(center.x,center.y+height*.5f,center.z)
            for (i in 0 until segments) {
                val next = (i+1)%segments
                triangle(base+i,base+next,base+segments+next)
                triangle(base+i,base+segments+next,base+segments+i)
                triangle(bottomCenter,base+next,base+i)
                triangle(topCenter,base+segments+i,base+segments+next)
            }
        }

        /** Closed torus, with its ring lying in XZ when horizontal=true and XY otherwise. */
        fun torus(center: Float3, major: Float, minor: Float, horizontal: Boolean, majorSegments: Int = 40, minorSegments: Int = 10) {
            val base = vertices.size
            for (i in 0 until majorSegments) {
                val u = 2.0 * PI * i / majorSegments
                for (j in 0 until minorSegments) {
                    val v = 2.0 * PI * j / minorSegments
                    val radial = major + minor*cos(v).toFloat()
                    val vertical = minor*sin(v).toFloat()
                    vertices += if (horizontal) {
                        Float3(center.x+radial*cos(u).toFloat(),center.y+vertical,center.z+radial*sin(u).toFloat())
                    } else {
                        Float3(center.x+radial*cos(u).toFloat(),center.y+radial*sin(u).toFloat(),center.z+vertical)
                    }
                }
            }
            for (i in 0 until majorSegments) for (j in 0 until minorSegments) {
                val a = base+i*minorSegments+j
                val b = base+((i+1)%majorSegments)*minorSegments+j
                val c = base+((i+1)%majorSegments)*minorSegments+(j+1)%minorSegments
                val d = base+i*minorSegments+(j+1)%minorSegments
                triangle(a,b,d); triangle(b,c,d)
            }
        }

        /** Creates a closed-width ribbon following a torso strap path. */
        fun ribbon(path: List<Float3>, width: Float) {
            require(path.size >= 3 && width > 0f)
            val base=vertices.size
            path.forEachIndexed { index,point ->
                val previous=path[(index-1+path.size)%path.size]
                val next=path[(index+1)%path.size]
                val tx=next.x-previous.x
                val ty=next.y-previous.y
                val length=kotlin.math.sqrt(tx*tx+ty*ty).coerceAtLeast(1e-6f)
                val ox=-ty/length*width*.5f
                val oy=tx/length*width*.5f
                vertices += Float3(point.x+ox,point.y+oy,point.z)
                vertices += Float3(point.x-ox,point.y-oy,point.z)
            }
            for(i in path.indices) {
                val next=(i+1)%path.size
                val a=base+i*2; val b=a+1; val c=base+next*2; val d=c+1
                triangle(a,c,b); triangle(c,d,b)
                triangle(b,c,a); triangle(b,d,c)
            }
        }

        fun build(): EditableMesh = EditableMesh(vertices.toList(),indices.toList())
    }

    fun build(kind: AccessoryKind, bodyHeight: Float): EditableMesh {
        require(bodyHeight.isFinite() && bodyHeight > .05f)
        val h = bodyHeight
        val b = Builder()
        when (kind) {
            AccessoryKind.HAT -> {
                b.cylinder(Float3(0f,-.012f*h,0f),.145f*h,.018f*h,48)
                b.cylinder(Float3(0f,.045f*h,0f),.105f*h,.12f*h,40)
                b.torus(Float3(0f,.105f*h,0f),.103f*h,.008f*h,true)
            }
            AccessoryKind.GLASSES -> {
                b.torus(Float3(-.058f*h,0f,.008f*h),.043f*h,.007f*h,false,32,8)
                b.torus(Float3(.058f*h,0f,.008f*h),.043f*h,.007f*h,false,32,8)
                b.cylinder(Float3(0f,0f,.008f*h),.006f*h,.035f*h,12)
                b.box(Float3(-.125f*h,0f,-.018f*h),Float3(.11f*h,.009f*h,.009f*h))
                b.box(Float3(.125f*h,0f,-.018f*h),Float3(.11f*h,.009f*h,.009f*h))
            }
            AccessoryKind.EARRINGS -> {
                b.torus(Float3(-.075f*h,-.025f*h,.018f*h),.025f*h,.0045f*h,false,28,8)
                b.torus(Float3(.075f*h,-.025f*h,.018f*h),.025f*h,.0045f*h,false,28,8)
                b.cylinder(Float3(-.075f*h,.004f*h,.018f*h),.005f*h,.018f*h,10)
                b.cylinder(Float3(.075f*h,.004f*h,.018f*h),.005f*h,.018f*h,10)
            }
            AccessoryKind.NECKLACE -> {
                b.torus(Float3(0f,0f,0f),.105f*h,.006f*h,true,64,8)
                b.torus(Float3(0f,-.105f*h,0f),.018f*h,.006f*h,false,24,8)
                b.box(Float3(0f,-.13f*h,.002f*h),Float3(.018f*h,.035f*h,.012f*h))
            }
            AccessoryKind.WATCH -> {
                b.box(Float3(0f,0f,0f),Float3(.045f*h,.075f*h,.018f*h))
                b.box(Float3(0f,.065f*h,0f),Float3(.025f*h,.065f*h,.009f*h))
                b.box(Float3(0f,-.065f*h,0f),Float3(.025f*h,.065f*h,.009f*h))
                b.box(Float3(0f,0f,.011f*h),Float3(.034f*h,.052f*h,.006f*h))
            }
            AccessoryKind.BELT -> {
                b.torus(Float3(0f,0f,0f),.145f*h,.018f*h,true,64,10)
                b.box(Float3(0f,0f,.151f*h),Float3(.052f*h,.055f*h,.025f*h))
                b.box(Float3(0f,0f,.167f*h),Float3(.027f*h,.03f*h,.008f*h))
            }
            AccessoryKind.BACKPACK -> {
                b.box(Float3(0f,0f,-.115f*h),Float3(.22f*h,.27f*h,.105f*h))
                b.box(Float3(0f,-.105f*h,-.06f*h),Float3(.16f*h,.065f*h,.025f*h))
                b.box(Float3(-.075f*h,0f,-.035f*h),Float3(.025f*h,.23f*h,.025f*h))
                b.box(Float3(.075f*h,0f,-.035f*h),Float3(.025f*h,.23f*h,.025f*h))
            }
            AccessoryKind.STRAP -> {
                b.ribbon(listOf(
                    Float3(-.14f*h,.20f*h,.125f*h),Float3(-.09f*h,.12f*h,.145f*h),
                    Float3(-.025f*h,.035f*h,.15f*h),Float3(.045f*h,-.055f*h,.145f*h),
                    Float3(.105f*h,-.17f*h,.12f*h),Float3(.13f*h,-.18f*h,0f),
                    Float3(.07f*h,-.055f*h,-.14f*h),Float3(-.015f*h,.045f*h,-.15f*h),
                    Float3(-.105f*h,.15f*h,-.12f*h),Float3(-.14f*h,.20f*h,0f)
                ),.035f*h)
            }
        }
        return b.build()
    }

    fun defaultBone(kind: AccessoryKind): String = when (kind) {
        AccessoryKind.HAT, AccessoryKind.GLASSES, AccessoryKind.EARRINGS -> "Head"
        AccessoryKind.NECKLACE -> "Chest"
        AccessoryKind.WATCH -> "Hand_L"
        AccessoryKind.BELT -> "Pelvis"
        AccessoryKind.BACKPACK -> "Chest"
        AccessoryKind.STRAP -> "Chest"
    }

    fun defaultOffset(kind: AccessoryKind, bodyHeight: Float): Float3 {
        val h = bodyHeight
        return when (kind) {
            AccessoryKind.HAT -> Float3(0f,.008f*h,0f)
            AccessoryKind.GLASSES -> Float3(0f,.035f*h,.065f*h)
            AccessoryKind.EARRINGS -> Float3(0f,-.01f*h,.035f*h)
            AccessoryKind.NECKLACE -> Float3(0f,.025f*h,.015f*h)
            AccessoryKind.WATCH -> Float3(0f,-.008f*h,.012f*h)
            AccessoryKind.BELT -> Float3(0f,.015f*h,.0f)
            AccessoryKind.BACKPACK -> Float3(0f,.025f*h,-.02f*h)
            AccessoryKind.STRAP -> Float3(0f,0f,0f)
        }
    }

    fun material(kind: AccessoryKind): MaterialComponent = when (kind) {
        AccessoryKind.HAT -> MaterialComponent(Float3(.18f,.22f,.32f),metallic=.05f,roughness=.78f)
        AccessoryKind.GLASSES -> MaterialComponent(Float3(.08f,.09f,.12f),metallic=.72f,roughness=.24f)
        AccessoryKind.EARRINGS -> MaterialComponent(Float3(.82f,.62f,.22f),metallic=.9f,roughness=.2f)
        AccessoryKind.NECKLACE -> MaterialComponent(Float3(.82f,.68f,.28f),metallic=.92f,roughness=.18f)
        AccessoryKind.WATCH -> MaterialComponent(Float3(.16f,.18f,.2f),metallic=.82f,roughness=.25f)
        AccessoryKind.BELT -> MaterialComponent(Float3(.22f,.12f,.07f),metallic=.35f,roughness=.68f)
        AccessoryKind.BACKPACK -> MaterialComponent(Float3(.12f,.22f,.3f),metallic=.08f,roughness=.82f)
        AccessoryKind.STRAP -> MaterialComponent(Float3(.18f,.16f,.12f),metallic=.04f,roughness=.88f)
    }
}
