package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.EnvironmentLightingSnapshot
import com.devimpact.gamestudio.core.Camera3D
import org.lwjgl.opengl.GL20.*
import org.lwjgl.opengl.GL11.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.*

/**
 * Real-time procedural sky for the desktop OpenGL compatibility renderer.
 *
 * Atmosphere, stars, solar/lunar discs and a ray-marched cloud slab are evaluated
 * per fragment. It deliberately uses GLSL 1.20 because the editor currently owns
 * an OpenGL 2.1 compatibility context.
 */
internal class GlslSkyAtmosphere {
    private var program = 0
    private var initialized = false
    var isAvailable: Boolean = false
        private set
    var lastError: String? = null
        private set

    fun initialize(): Boolean {
        if (initialized) return isAvailable
        initialized = true
        return try {
            val vertex = compile(GL_VERTEX_SHADER, VERTEX_SHADER)
            val fragment = compile(GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
            program = glCreateProgram()
            glAttachShader(program, vertex)
            glAttachShader(program, fragment)
            glLinkProgram(program)
            val linked = glGetProgrami(program, GL_LINK_STATUS) == GL_TRUE
            val log = glGetProgramInfoLog(program)
            glDeleteShader(vertex)
            glDeleteShader(fragment)
            check(linked) { "Sky shader link failed: $log" }
            isAvailable = true
            true
        } catch (failure: Throwable) {
            lastError = failure.message ?: failure.javaClass.simpleName
            if (program != 0) glDeleteProgram(program)
            program = 0
            isAvailable = false
            false
        }
    }

    fun draw(
        lighting: EnvironmentLightingSnapshot,
        camera: Camera3D,
        viewportWidth: Int,
        viewportHeight: Int,
        cloudCoverage: Float,
        timeSeconds: Float,
        quality: String
    ) {
        if (!isAvailable || program == 0) return
        val forward = normalize(
            camera.target.x-camera.position.x,
            camera.target.y-camera.position.y,
            camera.target.z-camera.position.z
        )
        val right = if (abs(forward[0]) + abs(forward[2]) < 0.0001f) {
            floatArrayOf(1f, 0f, 0f)
        } else normalize(-forward[2], 0f, forward[0])
        val up = normalize(
            right[1]*forward[2]-right[2]*forward[1],
            right[2]*forward[0]-right[0]*forward[2],
            right[0]*forward[1]-right[1]*forward[0]
        )
        val tanHalfFov = tan(Math.toRadians(camera.fieldOfViewDegrees.toDouble()*0.5)).toFloat()
        val aspect = viewportWidth.coerceAtLeast(1).toFloat()/viewportHeight.coerceAtLeast(1).toFloat()
        val steps = when(quality) { "low" -> 4f; "medium" -> 6f; "ultra" -> 12f; else -> 8f }

        glPushAttrib(GL_ALL_ATTRIB_BITS)
        glMatrixMode(GL_PROJECTION)
        glPushMatrix()
        glLoadIdentity()
        glMatrixMode(GL_MODELVIEW)
        glPushMatrix()
        glLoadIdentity()
        glDisable(GL_DEPTH_TEST)
        glDepthMask(false)
        glDisable(GL_LIGHTING)
        glDisable(GL_FOG)
        glDisable(GL_CULL_FACE)
        glDisable(GL_BLEND)
        glDisable(GL_TEXTURE_2D)
        glColorMask(true,true,true,true)
        glUseProgram(program)
        uniform3("uForward",forward[0],forward[1],forward[2])
        uniform3("uRight",right[0],right[1],right[2])
        uniform3("uUp",up[0],up[1],up[2])
        uniform3("uSunDirection",lighting.sunDirection.x,lighting.sunDirection.y,lighting.sunDirection.z)
        uniform3("uMoonDirection",lighting.moonDirection.x,lighting.moonDirection.y,lighting.moonDirection.z)
        uniform3("uHorizon",lighting.skyHorizonColor.x,lighting.skyHorizonColor.y,lighting.skyHorizonColor.z)
        uniform3("uZenith",lighting.skyZenithColor.x,lighting.skyZenithColor.y,lighting.skyZenithColor.z)
        uniform1("uAspect",aspect)
        uniform1("uTanHalfFov",tanHalfFov)
        uniform1("uSunIntensity",lighting.sunIntensity)
        uniform1("uMoonIntensity",lighting.moonIntensity)
        uniform1("uStarsVisibility",lighting.starsVisibility)
        uniform1("uCloudCoverage",cloudCoverage.coerceIn(0f,1f))
        uniform1("uCloudSteps",steps)
        uniform1("uTime",timeSeconds)
        uniform1("uWindX",lighting.windVelocity.x)
        uniform1("uWindZ",lighting.windVelocity.z)
        glBegin(GL_QUADS)
        glVertex2f(-1f,-1f)
        glVertex2f(1f,-1f)
        glVertex2f(1f,1f)
        glVertex2f(-1f,1f)
        glEnd()
        glUseProgram(0)
        glMatrixMode(GL_MODELVIEW)
        glPopMatrix()
        glMatrixMode(GL_PROJECTION)
        glPopMatrix()
        glMatrixMode(GL_MODELVIEW)
        glPopAttrib()
    }

    fun dispose() {
        if (program != 0) glDeleteProgram(program)
        program = 0
        isAvailable = false
        initialized = false
    }

    private fun compile(type:Int,source:String):Int {
        val shader=glCreateShader(type)
        glShaderSource(shader,source)
        glCompileShader(shader)
        val compiled=glGetShaderi(shader,GL_COMPILE_STATUS)==GL_TRUE
        val log=glGetShaderInfoLog(shader)
        check(compiled) { "Sky shader compile failed: $log" }
        return shader
    }
    private fun uniform1(name:String,value:Float) {
        val location=glGetUniformLocation(program,name)
        if(location>=0) glUniform1f(location,value)
    }
    private fun uniform3(name:String,x:Float,y:Float,z:Float) {
        val location=glGetUniformLocation(program,name)
        if(location>=0) glUniform3f(location,x,y,z)
    }
    private fun normalize(x:Float,y:Float,z:Float):FloatArray {
        val length=sqrt(x*x+y*y+z*z).coerceAtLeast(0.00001f)
        return floatArrayOf(x/length,y/length,z/length)
    }

    companion object {
        private val VERTEX_SHADER = """
            #version 120
            varying vec2 vScreen;
            void main() {
                vScreen = gl_Vertex.xy;
                gl_Position = gl_Vertex;
            }
        """.trimIndent()

        private val FRAGMENT_SHADER = """
            #version 120
            varying vec2 vScreen;
            uniform vec3 uForward;
            uniform vec3 uRight;
            uniform vec3 uUp;
            uniform vec3 uSunDirection;
            uniform vec3 uMoonDirection;
            uniform vec3 uHorizon;
            uniform vec3 uZenith;
            uniform float uAspect;
            uniform float uTanHalfFov;
            uniform float uSunIntensity;
            uniform float uMoonIntensity;
            uniform float uStarsVisibility;
            uniform float uCloudCoverage;
            uniform float uCloudSteps;
            uniform float uTime;
            uniform float uWindSpeed;
            uniform float uWindX;
            uniform float uWindZ;

            float hash31(vec3 p) {
                p = fract(p * 0.1031);
                p += dot(p, p.yzx + 33.33);
                return fract((p.x + p.y) * p.z);
            }
            float noise3(vec3 p) {
                vec3 i=floor(p), f=fract(p);
                f=f*f*(3.0-2.0*f);
                float n000=hash31(i+vec3(0,0,0));
                float n100=hash31(i+vec3(1,0,0));
                float n010=hash31(i+vec3(0,1,0));
                float n110=hash31(i+vec3(1,1,0));
                float n001=hash31(i+vec3(0,0,1));
                float n101=hash31(i+vec3(1,0,1));
                float n011=hash31(i+vec3(0,1,1));
                float n111=hash31(i+vec3(1,1,1));
                return mix(mix(mix(n000,n100,f.x),mix(n010,n110,f.x),f.y),
                           mix(mix(n001,n101,f.x),mix(n011,n111,f.x),f.y),f.z);
            }
            float cloudFbm(vec3 p) {
                float value=0.0;
                float amplitude=0.56;
                for(int octave=0;octave<4;octave++) {
                    value += noise3(p)*amplitude;
                    p=p*2.03+vec3(7.1,3.7,5.3);
                    amplitude*=0.5;
                }
                return value;
            }
            vec3 atmosphere(vec3 rd, vec3 sunDir) {
                float up=max(rd.y,0.0);
                float mu=max(dot(rd,sunDir),0.0);
                float rayleigh=0.72+0.28*up;
                float mie=pow(mu,18.0)*0.18 + pow(mu,180.0)*0.82;
                vec3 base=mix(uHorizon,uZenith,pow(up,0.62));
                vec3 scatter=vec3(0.22,0.42,0.82)*rayleigh*(0.18+0.82*uSunIntensity);
                vec3 warm=vec3(1.0,0.48,0.22)*mie*uSunIntensity*1.6;
                return base+scatter+warm;
            }
            float stars(vec3 rd) {
                vec3 cell=floor(rd*820.0);
                float seed=hash31(cell);
                float twinkle=0.72+0.28*sin(uTime*2.1+seed*91.0);
                float point=step(0.9978,seed);
                float size=pow(hash31(cell+17.7),8.0);
                return point*twinkle*(0.35+size*2.2)*uStarsVisibility;
            }
            vec4 volumetricClouds(vec3 rd, vec3 sunDir) {
                if(rd.y<=0.008 || uCloudCoverage<=0.001) return vec4(0.0);
                float nearDistance=850.0/max(rd.y,0.025);
                float farDistance=1650.0/max(rd.y,0.025);
                float count=clamp(uCloudSteps,4.0,12.0);
                float stepLength=(farDistance-nearDistance)/count;
                float transmittance=1.0;
                vec3 cloudLight=vec3(0.0);
                for(int i=0;i<16;i++) {
                    if(float(i)>=count) break;
                    float t=nearDistance+(float(i)+0.5)*stepLength;
                    vec3 world=rd*t;
                    vec3 wind=vec3(uWindX,0.0,uWindZ)*uTime*0.035;
                    vec3 p=world*0.00115+wind+vec3(0.0,2.7,0.0);
                    float broad=cloudFbm(p*0.72);
                    float detail=noise3(p*4.2)*0.13;
                    float density=smoothstep(0.60-uCloudCoverage*0.34,0.83,broad+detail);
                    density*=smoothstep(0.0,0.12,rd.y);
                    float alpha=1.0-exp(-density*stepLength*0.00082);
                    float silver=0.35+0.65*max(dot(normalize(vec3(-0.25,0.8,0.45)),sunDir),0.0);
                    vec3 lit=mix(vec3(0.24,0.29,0.37),vec3(1.0,0.91,0.78),silver*uSunIntensity);
                    cloudLight+=transmittance*alpha*lit;
                    transmittance*=1.0-alpha;
                    if(transmittance<0.025) break;
                }
                return vec4(cloudLight,1.0-transmittance);
            }
            void main() {
                vec3 rd=normalize(uForward+vScreen.x*uRight*uAspect*uTanHalfFov+vScreen.y*uUp*uTanHalfFov);
                float sunDot=dot(rd,normalize(uSunDirection));
                float moonDot=dot(rd,normalize(uMoonDirection));
                vec3 color=atmosphere(rd,normalize(uSunDirection));
                float sunDisc=smoothstep(cos(0.010),cos(0.004),sunDot);
                float sunGlow=pow(max(sunDot,0.0),24.0)*0.22+pow(max(sunDot,0.0),5.0)*0.045;
                color+=vec3(1.0,0.78,0.48)*(sunDisc*2.8+sunGlow)*uSunIntensity;
                float moonDisc=smoothstep(cos(0.009),cos(0.004),moonDot);
                float moonHalo=pow(max(moonDot,0.0),36.0)*0.12;
                color+=vec3(0.62,0.72,0.95)*(moonDisc*0.95+moonHalo)*uMoonIntensity*4.0;
                float star=stars(rd)*smoothstep(0.02,0.25,rd.y);
                color+=vec3(0.72,0.82,1.0)*star;
                vec4 clouds=volumetricClouds(rd,normalize(uSunDirection));
                color=mix(color,clouds.rgb/max(clouds.a,0.001),clouds.a);
                vec3 ground=vec3(0.018,0.022,0.028);
                float horizonBlend=smoothstep(-0.035,0.025,rd.y);
                color=mix(ground,color,horizonBlend);
                color=vec3(1.0)-exp(-color*1.15);
                gl_FragColor=vec4(pow(max(color,vec3(0.0)),vec3(1.0/2.2)),1.0);
            }
        """.trimIndent()
    }
}
