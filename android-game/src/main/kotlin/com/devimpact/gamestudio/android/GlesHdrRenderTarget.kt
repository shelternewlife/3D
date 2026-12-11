package com.devimpact.gamestudio.android

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** GLES 3.0 scene-linear RGBA16F target with an explicit HDR-to-SDR output pass. */
internal class GlesHdrRenderTarget {
    private var fbo=0; private var color=0; private var depth=0; private var program=0; private var vbo=0
    private var width=0; private var height=0; private var previousFbo=0
    private val viewport=IntArray(4)
    private var active=false
    private var error="Not initialized"
    fun status()=if(fbo!=0) "READY RGBA16F ${width}x${height}" else "UNAVAILABLE: $error"
    fun contextLost(){ fbo=0;color=0;depth=0;program=0;vbo=0;width=0;height=0;active=false;error="Awaiting EGL context" }

    fun begin(w:Int,h:Int):Boolean {
        if(active || w<=0 || h<=0 || !ensure(w,h)) return false
        val old=IntArray(1); GLES30.glGetIntegerv(GLES30.GL_FRAMEBUFFER_BINDING,old,0); previousFbo=old[0]
        GLES30.glGetIntegerv(GLES30.GL_VIEWPORT,viewport,0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER,fbo); GLES30.glViewport(0,0,width,height)
        GLES30.glClearColor(0f,0f,0f,0f); GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        active=true; return true
    }
    fun end(exposure:Float,mode:Int) {
        if(!active)return
        active=false
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER,previousFbo)
        GLES30.glViewport(viewport[0],viewport[1],viewport[2],viewport[3])
        val oldProgram=IntArray(1); GLES30.glGetIntegerv(GLES30.GL_CURRENT_PROGRAM,oldProgram,0)
        val oldBuffer=IntArray(1); GLES30.glGetIntegerv(GLES30.GL_ARRAY_BUFFER_BINDING,oldBuffer,0)
        val oldActive=IntArray(1); GLES30.glGetIntegerv(GLES30.GL_ACTIVE_TEXTURE,oldActive,0)
        val depthOn=GLES30.glIsEnabled(GLES30.GL_DEPTH_TEST); val blendOn=GLES30.glIsEnabled(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST); GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glUseProgram(program); GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D,color)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program,"uScene"),0)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program,"uExposure"),exposure.coerceIn(0f,16f))
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program,"uMode"),mode.coerceIn(0,2))
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER,vbo)
        GLES30.glEnableVertexAttribArray(0); GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(0,2,GLES30.GL_FLOAT,false,16,0)
        GLES30.glVertexAttribPointer(1,2,GLES30.GL_FLOAT,false,16,8)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP,0,4)
        GLES30.glDisableVertexAttribArray(0); GLES30.glDisableVertexAttribArray(1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D,0); GLES30.glUseProgram(oldProgram[0])
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER,oldBuffer[0]); GLES30.glActiveTexture(oldActive[0])
        if(depthOn)GLES30.glEnable(GLES30.GL_DEPTH_TEST); if(blendOn)GLES30.glEnable(GLES30.GL_BLEND)
    }
    fun close(){ if(fbo!=0)GLES30.glDeleteFramebuffers(1,intArrayOf(fbo),0); if(color!=0)GLES30.glDeleteTextures(1,intArrayOf(color),0); if(depth!=0)GLES30.glDeleteRenderbuffers(1,intArrayOf(depth),0); if(program!=0)GLES30.glDeleteProgram(program); if(vbo!=0)GLES30.glDeleteBuffers(1,intArrayOf(vbo),0); contextLost() }

    private fun ensure(w:Int,h:Int):Boolean {
        if(fbo!=0 && width==w && height==h)return true
        releaseTarget()
        return try {
            if(program==0)program=link(VS,FS)
            val oldF=IntArray(1);val oldT=IntArray(1);val oldR=IntArray(1)
            GLES30.glGetIntegerv(GLES30.GL_FRAMEBUFFER_BINDING,oldF,0);GLES30.glGetIntegerv(GLES30.GL_TEXTURE_BINDING_2D,oldT,0);GLES30.glGetIntegerv(GLES30.GL_RENDERBUFFER_BINDING,oldR,0)
            val id=IntArray(1)
            GLES30.glGenTextures(1,id,0);color=id[0];GLES30.glBindTexture(GLES30.GL_TEXTURE_2D,color)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D,GLES30.GL_TEXTURE_MIN_FILTER,GLES30.GL_LINEAR);GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D,GLES30.GL_TEXTURE_MAG_FILTER,GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D,GLES30.GL_TEXTURE_WRAP_S,GLES30.GL_CLAMP_TO_EDGE);GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D,GLES30.GL_TEXTURE_WRAP_T,GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D,0,GLES30.GL_RGBA16F,w,h,0,GLES30.GL_RGBA,GLES30.GL_HALF_FLOAT,null)
            GLES30.glGenRenderbuffers(1,id,0);depth=id[0];GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER,depth);GLES30.glRenderbufferStorage(GLES30.GL_RENDERBUFFER,GLES30.GL_DEPTH_COMPONENT24,w,h)
            GLES30.glGenFramebuffers(1,id,0);fbo=id[0];GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER,fbo)
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER,GLES30.GL_COLOR_ATTACHMENT0,GLES30.GL_TEXTURE_2D,color,0)
            GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER,GLES30.GL_DEPTH_ATTACHMENT,GLES30.GL_RENDERBUFFER,depth)
            val complete=GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)==GLES30.GL_FRAMEBUFFER_COMPLETE
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER,oldF[0]);GLES30.glBindTexture(GLES30.GL_TEXTURE_2D,oldT[0]);GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER,oldR[0])
            check(complete){"RGBA16F framebuffer is not renderable on this GLES device"}
            if(vbo==0){GLES30.glGenBuffers(1,id,0);vbo=id[0];val q=floatArrayOf(-1f,-1f,0f,0f,1f,-1f,1f,0f,-1f,1f,0f,1f,1f,1f,1f,1f);val b:FloatBuffer=ByteBuffer.allocateDirect(q.size*4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(q).apply{position(0)};GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER,vbo);GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER,q.size*4,b,GLES30.GL_STATIC_DRAW);GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER,0)}
            width=w;height=h;error="";true
        }catch(t:Throwable){error=t.message?:t.javaClass.simpleName;releaseTarget();false}
    }
    private fun releaseTarget(){if(fbo!=0)GLES30.glDeleteFramebuffers(1,intArrayOf(fbo),0);if(color!=0)GLES30.glDeleteTextures(1,intArrayOf(color),0);if(depth!=0)GLES30.glDeleteRenderbuffers(1,intArrayOf(depth),0);fbo=0;color=0;depth=0;width=0;height=0}
    private fun link(v:String,f:String):Int{
        fun compile(type:Int,src:String):Int{val s=GLES30.glCreateShader(type);GLES30.glShaderSource(s,src);GLES30.glCompileShader(s);val ok=IntArray(1);GLES30.glGetShaderiv(s,GLES30.GL_COMPILE_STATUS,ok,0);check(ok[0]==GLES30.GL_TRUE){GLES30.glGetShaderInfoLog(s)};return s}
        val vs=compile(GLES30.GL_VERTEX_SHADER,v);val fs=try{compile(GLES30.GL_FRAGMENT_SHADER,f)}catch(t:Throwable){GLES30.glDeleteShader(vs);throw t};val p=GLES30.glCreateProgram();GLES30.glAttachShader(p,vs);GLES30.glAttachShader(p,fs);GLES30.glLinkProgram(p);val ok=IntArray(1);GLES30.glGetProgramiv(p,GLES30.GL_LINK_STATUS,ok,0);val log=GLES30.glGetProgramInfoLog(p);GLES30.glDeleteShader(vs);GLES30.glDeleteShader(fs);check(ok[0]==GLES30.GL_TRUE){"HDR output shader: $log"};return p
    }
    private companion object {
        const val VS="""#version 300 es
layout(location=0) in vec2 aPosition;layout(location=1) in vec2 aUv;out vec2 vUv;void main(){vUv=aUv;gl_Position=vec4(aPosition,0.0,1.0);}"""
        const val FS="""#version 300 es
precision highp float;in vec2 vUv;uniform sampler2D uScene;uniform float uExposure;uniform int uMode;out vec4 fragColor;
vec3 enc(vec3 c){vec3 lo=c*12.92;vec3 hi=1.055*pow(max(c,vec3(0.0)),vec3(1.0/2.4))-0.055;return mix(hi,lo,lessThanEqual(c,vec3(0.0031308)));}
void main(){vec3 c=max(texture(uScene,vUv).rgb*uExposure,vec3(0.0));if(uMode==0)c=clamp((c*(2.51*c+0.03))/(c*(2.43*c+0.59)+0.14),0.0,1.0);else if(uMode==1)c=c/(c+vec3(1.0));else c=clamp(c,0.0,1.0);fragColor=vec4(enc(c),1.0);}"""
    }
}