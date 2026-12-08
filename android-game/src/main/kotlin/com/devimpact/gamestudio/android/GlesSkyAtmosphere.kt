package com.devimpact.gamestudio.android

import android.opengl.GLES30
import com.devimpact.gamestudio.core.Camera3D
import com.devimpact.gamestudio.core.EnvironmentLightingSnapshot
import kotlin.math.*

/** GLES 3.0 atmospheric sky used by the Android game runtime. */
internal class GlesSkyAtmosphere {
    private var program = 0
    private var initialized = false
    var available = false
        private set
    var error: String? = null
        private set

    fun initialize(): Boolean {
        if (initialized) return available
        initialized = true
        return try {
            val vertex = compile(GLES30.GL_VERTEX_SHADER, VERTEX)
            val fragment = compile(GLES30.GL_FRAGMENT_SHADER, FRAGMENT)
            program = GLES30.glCreateProgram()
            GLES30.glAttachShader(program, vertex)
            GLES30.glAttachShader(program, fragment)
            GLES30.glLinkProgram(program)
            val status = IntArray(1)
            GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, status, 0)
            check(status[0] == GLES30.GL_TRUE) { "GLES sky program link failed: " + GLES30.glGetProgramInfoLog(program) }
            GLES30.glDeleteShader(vertex)
            GLES30.glDeleteShader(fragment)
            available = true
            true
        } catch (failure: Throwable) {
            error = failure.message ?: failure.javaClass.simpleName
            if (program != 0) GLES30.glDeleteProgram(program)
            program = 0
            available = false
            false
        }
    }

    fun draw(snapshot: EnvironmentLightingSnapshot, camera: Camera3D, aspect: Float, timeSeconds: Float) {
        if (!available || program == 0) return
        val dx = camera.target.x-camera.position.x
        val dy = camera.target.y-camera.position.y
        val dz = camera.target.z-camera.position.z
        val forward = normalize(dx,dy,dz)
        val right = if (abs(forward[0])+abs(forward[2])<0.0001f) floatArrayOf(1f,0f,0f)
            else normalize(-forward[2],0f,forward[0])
        val up = normalize(
            right[1]*forward[2]-right[2]*forward[1],
            right[2]*forward[0]-right[0]*forward[2],
            right[0]*forward[1]-right[1]*forward[0]
        )
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glUseProgram(program)
        uniform3("uForward",forward)
        uniform3("uRight",right)
        uniform3("uUp",up)
        uniform3("uSunDirection",floatArrayOf(snapshot.sunDirection.x,snapshot.sunDirection.y,snapshot.sunDirection.z))
        uniform3("uMoonDirection",floatArrayOf(snapshot.moonDirection.x,snapshot.moonDirection.y,snapshot.moonDirection.z))
        uniform3("uHorizon",floatArrayOf(snapshot.skyHorizonColor.x,snapshot.skyHorizonColor.y,snapshot.skyHorizonColor.z))
        uniform3("uZenith",floatArrayOf(snapshot.skyZenithColor.x,snapshot.skyZenithColor.y,snapshot.skyZenithColor.z))
        uniform1("uAspect",aspect)
        uniform1("uTanHalfFov",tan(Math.toRadians(camera.fieldOfViewDegrees.toDouble()*0.5)).toFloat())
        uniform1("uSunIntensity",snapshot.sunIntensity)
        uniform1("uMoonIntensity",snapshot.moonIntensity)
        uniform1("uStarsVisibility",snapshot.starsVisibility)
        uniform1("uCloudCoverage",0.25f)
        uniform1("uTime",timeSeconds)
        uniform1("uWindX",snapshot.windVelocity.x)
        uniform1("uWindZ",snapshot.windVelocity.z)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES,0,3)
        GLES30.glUseProgram(0)
        GLES30.glDepthMask(true)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_BLEND)
    }

    fun dispose() {
        if (program != 0) GLES30.glDeleteProgram(program)
        program=0; available=false; initialized=false
    }

    private fun compile(type:Int,source:String):Int {
        val shader=GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader,source)
        GLES30.glCompileShader(shader)
        val status=IntArray(1)
        GLES30.glGetShaderiv(shader,GLES30.GL_COMPILE_STATUS,status,0)
        check(status[0]==GLES30.GL_TRUE) { "GLES sky shader compile failed: "+GLES30.glGetShaderInfoLog(shader) }
        return shader
    }
    private fun uniform1(name:String,value:Float) {
        val location=GLES30.glGetUniformLocation(program,name)
        if(location>=0) GLES30.glUniform1f(location,value)
    }
    private fun uniform3(name:String,value:FloatArray) {
        val location=GLES30.glGetUniformLocation(program,name)
        if(location>=0) GLES30.glUniform3f(location,value[0],value[1],value[2])
    }
    private fun normalize(x:Float,y:Float,z:Float):FloatArray {
        val length=sqrt(x*x+y*y+z*z).coerceAtLeast(0.00001f)
        return floatArrayOf(x/length,y/length,z/length)
    }

    companion object {
        private val VERTEX = """
            #version 300 es
            out vec2 vScreen;
            void main() {
                vec2 p=vec2(float((gl_VertexID<<1)&2),float(gl_VertexID&2));
                vScreen=p*2.0-1.0;
                gl_Position=vec4(vScreen,1.0,1.0);
            }
        """.trimIndent()
        private val FRAGMENT = """
            #version 300 es
            precision highp float;
            in vec2 vScreen;
            out vec4 fragColor;
            uniform vec3 uForward,uRight,uUp,uSunDirection,uMoonDirection,uHorizon,uZenith;
            uniform float uAspect,uTanHalfFov,uSunIntensity,uMoonIntensity,uStarsVisibility;
            uniform float uCloudCoverage,uTime,uWindX,uWindZ;
            float hash31(vec3 p) {
                p=fract(p*0.1031); p+=dot(p,p.yzx+33.33);
                return fract((p.x+p.y)*p.z);
            }
            float noise3(vec3 p) {
                vec3 i=floor(p),f=fract(p); f=f*f*(3.0-2.0*f);
                float a=mix(hash31(i),hash31(i+vec3(1,0,0)),f.x);
                float b=mix(hash31(i+vec3(0,1,0)),hash31(i+vec3(1,1,0)),f.x);
                float c=mix(hash31(i+vec3(0,0,1)),hash31(i+vec3(1,0,1)),f.x);
                float d=mix(hash31(i+vec3(0,1,1)),hash31(i+vec3(1,1,1)),f.x);
                return mix(mix(a,b,f.y),mix(c,d,f.y),f.z);
            }
            float fbm(vec3 p) {
                float sum=0.0,amp=0.57;
                for(int i=0;i<3;i++){sum+=noise3(p)*amp;p=p*2.02+vec3(5.1,2.7,8.3);amp*=0.5;}
                return sum;
            }
            vec3 skyScatter(vec3 rd,vec3 sun) {
                float up=max(rd.y,0.0),mu=max(dot(rd,sun),0.0);
                vec3 base=mix(uHorizon,uZenith,pow(up,0.62));
                float rayleigh=0.72+0.28*up;
                float mie=pow(mu,18.0)*0.18+pow(mu,150.0)*0.82;
                return base+vec3(0.22,0.42,0.82)*rayleigh*(0.18+0.82*uSunIntensity)
                    +vec3(1.0,0.48,0.22)*mie*uSunIntensity*1.5;
            }
            float starField(vec3 rd) {
                vec3 cell=floor(rd*820.0); float seed=hash31(cell);
                float twinkle=0.72+0.28*sin(uTime*2.0+seed*91.0);
                return step(0.9978,seed)*twinkle*(0.35+pow(hash31(cell+17.7),8.0)*2.2)*uStarsVisibility;
            }
            vec4 cloudMarch(vec3 rd,vec3 sun) {
                if(rd.y<=0.008||uCloudCoverage<=0.001)return vec4(0.0);
                float nearT=850.0/max(rd.y,0.025),farT=1650.0/max(rd.y,0.025);
                float trans=1.0;vec3 radiance=vec3(0.0);
                for(int i=0;i<8;i++) {
                    float t=mix(nearT,farT,(float(i)+0.5)/8.0);
                    vec3 world=rd*t;
                    vec3 p=world*0.00115+vec3(uWindX,0.0,uWindZ)*uTime*0.035+vec3(0.0,2.7,0.0);
                    float density=smoothstep(0.60-uCloudCoverage*0.34,0.83,fbm(p*0.72)+noise3(p*4.2)*0.13);
                    float alpha=1.0-exp(-density*(farT-nearT)/8.0*0.00082);
                    float silver=0.35+0.65*max(dot(normalize(vec3(-0.25,0.8,0.45)),sun),0.0);
                    vec3 lit=mix(vec3(0.24,0.29,0.37),vec3(1.0,0.91,0.78),silver*uSunIntensity);
                    radiance+=trans*alpha*lit;trans*=1.0-alpha;
                    if(trans<0.025)break;
                }
                return vec4(radiance,1.0-trans);
            }
            void main() {
                vec3 rd=normalize(uForward+vScreen.x*uRight*uAspect*uTanHalfFov+vScreen.y*uUp*uTanHalfFov);
                vec3 sun=normalize(uSunDirection),moon=normalize(uMoonDirection);
                float sd=dot(rd,sun),md=dot(rd,moon);
                vec3 color=skyScatter(rd,sun);
                color+=vec3(1.0,0.78,0.48)*(smoothstep(cos(0.010),cos(0.004),sd)*2.8+pow(max(sd,0.0),24.0)*0.22)*uSunIntensity;
                color+=vec3(0.62,0.72,0.95)*(smoothstep(cos(0.009),cos(0.004),md)*0.95+pow(max(md,0.0),36.0)*0.12)*uMoonIntensity*4.0;
                color+=vec3(0.72,0.82,1.0)*starField(rd)*smoothstep(0.02,0.25,rd.y);
                vec4 clouds=cloudMarch(rd,sun);
                color=mix(color,clouds.rgb/max(clouds.a,0.001),clouds.a);
                color=mix(vec3(0.018,0.022,0.028),color,smoothstep(-0.035,0.025,rd.y));
                color=vec3(1.0)-exp(-color*1.15);
                fragColor=vec4(pow(max(color,vec3(0.0)),vec3(1.0/2.2)),1.0);
            }
        """.trimIndent()
    }
}
