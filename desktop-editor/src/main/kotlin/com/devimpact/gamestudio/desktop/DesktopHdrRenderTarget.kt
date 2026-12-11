package com.devimpact.gamestudio.desktop

import org.lwjgl.opengl.EXTFramebufferObject.*
import org.lwjgl.opengl.ARBTextureFloat.GL_RGBA16F_ARB
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL11.*
import org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE
import org.lwjgl.opengl.GL14.GL_DEPTH_COMPONENT24
import org.lwjgl.opengl.GL13.*
import org.lwjgl.opengl.GL20.*

/** Compatibility-profile full-scene HDR target. RGBA16F is accepted only after FBO validation. */
internal class DesktopHdrRenderTarget {
    private var fbo=0; private var color=0; private var depth=0; private var program=0
    private var width=0; private var height=0; private var active=false; private var previousFbo=0
    private val viewport=IntArray(4)
    private var error="Not initialized"
    fun status()=if(fbo!=0) "READY RGBA16F ${width}x${height}" else "UNAVAILABLE: $error"
    fun begin():Boolean {
        if(active)return false
        val vp=IntArray(4);glGetIntegerv(GL_VIEWPORT,vp)
        if(vp[2]<=0||vp[3]<=0){error="Invalid viewport";return false}
        if(!ensure(vp[2],vp[3]))return false
        val old=IntArray(1);glGetIntegerv(GL_FRAMEBUFFER_BINDING_EXT,old);previousFbo=old[0]
        glGetIntegerv(GL_VIEWPORT,viewport)
        glBindFramebufferEXT(GL_FRAMEBUFFER_EXT,fbo);glDrawBuffer(GL_COLOR_ATTACHMENT0_EXT)
        glViewport(0,0,width,height);glClearColor(0f,0f,0f,0f);glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
        active=true;return true
    }
    fun end(exposure:Float,mode:Int) {
        if(!active)return
        active=false;glBindFramebufferEXT(GL_FRAMEBUFFER_EXT,previousFbo);glViewport(viewport[0],viewport[1],viewport[2],viewport[3])
        val oldProgram=IntArray(1);glGetIntegerv(GL_CURRENT_PROGRAM,oldProgram)
        val oldActive=IntArray(1);glGetIntegerv(GL_ACTIVE_TEXTURE,oldActive)
        glPushAttrib(GL_ALL_ATTRIB_BITS);glDisable(GL_DEPTH_TEST);glDisable(GL_BLEND);glDisable(GL_CULL_FACE)
        glColorMask(true,true,true,true)
        glMatrixMode(GL_PROJECTION);glPushMatrix();glLoadIdentity()
        glMatrixMode(GL_MODELVIEW);glPushMatrix();glLoadIdentity()
        glUseProgram(program);glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,color)
        val sampler=glGetUniformLocation(program,"uScene");if(sampler>=0)glUniform1i(sampler,0)
        val exp=glGetUniformLocation(program,"uExposure");if(exp>=0)glUniform1f(exp,exposure.coerceIn(0f,16f))
        val op=glGetUniformLocation(program,"uMode");if(op>=0)glUniform1i(op,mode.coerceIn(0,2))
        glBegin(GL_QUADS)
        glTexCoord2f(0f,0f);glVertex2f(-1f,-1f);glTexCoord2f(1f,0f);glVertex2f(1f,-1f)
        glTexCoord2f(1f,1f);glVertex2f(1f,1f);glTexCoord2f(0f,1f);glVertex2f(-1f,1f)
        glEnd();glBindTexture(GL_TEXTURE_2D,0);glUseProgram(oldProgram[0])
        glMatrixMode(GL_MODELVIEW);glPopMatrix();glMatrixMode(GL_PROJECTION);glPopMatrix()
        glPopAttrib();glActiveTexture(oldActive[0])
    }
    fun close(){
        if(active){glBindFramebufferEXT(GL_FRAMEBUFFER_EXT,previousFbo);glViewport(viewport[0],viewport[1],viewport[2],viewport[3]);active=false}
        if(program!=0)glDeleteProgram(program);if(fbo!=0)glDeleteFramebuffersEXT(fbo)
        if(color!=0)glDeleteTextures(color);if(depth!=0)glDeleteRenderbuffersEXT(depth)
        program=0;fbo=0;color=0;depth=0;width=0;height=0
    }
    private fun ensure(w:Int,h:Int):Boolean {
        if(fbo!=0&&width==w&&height==h)return true
        release()
        if(!GL.getCapabilities().GL_EXT_framebuffer_object||!GL.getCapabilities().GL_ARB_texture_float){error="EXT_framebuffer_object/ARB_texture_float unavailable";return false}
        return try {
            if(program==0)program=link(VS,FS)
            val oldF=IntArray(1);val oldT=IntArray(1);val oldR=IntArray(1)
            glGetIntegerv(GL_FRAMEBUFFER_BINDING_EXT,oldF);glGetIntegerv(GL_TEXTURE_BINDING_2D,oldT);glGetIntegerv(GL_RENDERBUFFER_BINDING_EXT,oldR)
            fbo=glGenFramebuffersEXT();color=glGenTextures()
            glBindTexture(GL_TEXTURE_2D,color);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
            glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA16F_ARB,w,h,0,GL_RGBA,GL_FLOAT,null as java.nio.ByteBuffer?)
            depth=glGenRenderbuffersEXT();glBindRenderbufferEXT(GL_RENDERBUFFER_EXT,depth);glRenderbufferStorageEXT(GL_RENDERBUFFER_EXT,GL_DEPTH_COMPONENT24,w,h)
            glBindFramebufferEXT(GL_FRAMEBUFFER_EXT,fbo);glFramebufferTexture2DEXT(GL_FRAMEBUFFER_EXT,GL_COLOR_ATTACHMENT0_EXT,GL_TEXTURE_2D,color,0)
            glFramebufferRenderbufferEXT(GL_FRAMEBUFFER_EXT,GL_DEPTH_ATTACHMENT_EXT,GL_RENDERBUFFER_EXT,depth)
            val complete=glCheckFramebufferStatusEXT(GL_FRAMEBUFFER_EXT)==GL_FRAMEBUFFER_COMPLETE_EXT
            glBindFramebufferEXT(GL_FRAMEBUFFER_EXT,oldF[0]);glBindTexture(GL_TEXTURE_2D,oldT[0]);glBindRenderbufferEXT(GL_RENDERBUFFER_EXT,oldR[0])
            check(complete){"RGBA16F framebuffer incomplete"}
            width=w;height=h;error="";true
        }catch(t:Throwable){error=t.message?:t.javaClass.simpleName;release();false}
    }
    private fun release(){if(fbo!=0)glDeleteFramebuffersEXT(fbo);if(color!=0)glDeleteTextures(color);if(depth!=0)glDeleteRenderbuffersEXT(depth);fbo=0;color=0;depth=0;width=0;height=0}
    private fun link(v:String,f:String):Int{
        fun compile(type:Int,src:String):Int{val s=glCreateShader(type);glShaderSource(s,src);glCompileShader(s);check(glGetShaderi(s,GL_COMPILE_STATUS)==GL_TRUE){glGetShaderInfoLog(s)};return s}
        val vs=compile(GL_VERTEX_SHADER,v);val fs=try{compile(GL_FRAGMENT_SHADER,f)}catch(t:Throwable){glDeleteShader(vs);throw t}
        val p=glCreateProgram();glAttachShader(p,vs);glAttachShader(p,fs);glLinkProgram(p);val ok=glGetProgrami(p,GL_LINK_STATUS)==GL_TRUE;val log=glGetProgramInfoLog(p);glDeleteShader(vs);glDeleteShader(fs);check(ok){"HDR output shader: $log"};return p
    }
    private companion object {
        const val VS="""#version 120
void main(){gl_TexCoord[0]=gl_MultiTexCoord0;gl_Position=gl_Vertex;}"""
        const val FS="""#version 120
uniform sampler2D uScene;uniform float uExposure;uniform int uMode;
vec3 encodeSrgb(vec3 c){vec3 lo=c*12.92;vec3 hi=1.055*pow(max(c,vec3(0.0)),vec3(1.0/2.4))-0.055;return vec3(c.r<=0.0031308?lo.r:hi.r,c.g<=0.0031308?lo.g:hi.g,c.b<=0.0031308?lo.b:hi.b);}
void main(){vec3 c=max(texture2D(uScene,gl_TexCoord[0].xy).rgb*uExposure,vec3(0.0));if(uMode==0)c=clamp((c*(2.51*c+0.03))/(c*(2.43*c+0.59)+0.14),0.0,1.0);else if(uMode==1)c=c/(c+vec3(1.0));else c=clamp(c,0.0,1.0);gl_FragColor=vec4(encodeSrgb(c),1.0);}"""
    }
}