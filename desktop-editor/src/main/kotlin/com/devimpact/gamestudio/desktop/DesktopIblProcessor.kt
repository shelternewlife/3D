package com.devimpact.gamestudio.desktop

import org.lwjgl.opengl.ARBTextureFloat.GL_RGB16F_ARB
import org.lwjgl.opengl.ARBTextureFloat.GL_RGBA16F_ARB
import org.lwjgl.opengl.EXTFramebufferObject.*
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL11.*
import org.lwjgl.opengl.GL12.*
import org.lwjgl.opengl.GL13.*
import org.lwjgl.opengl.GL20.*
import java.nio.ByteBuffer

/** GPU split-sum IBL preprocessing. All calls require the owning current GL context. */
internal class DesktopIblProcessor : AutoCloseable {
    data class Status(val ready: Boolean, val environmentCubemap: Int, val irradianceCubemap: Int,
        val prefilteredCubemap: Int, val brdfLut: Int, val generatedCubemapFaces: Int, val error: String?)

    private var fbo = 0
    private var convertProgram = 0
    private var irradianceProgram = 0
    private var prefilterProgram = 0
    private var brdfProgram = 0
    private var environment = 0
    private var irradiance = 0
    private var prefiltered = 0
    private var lut = 0
    private var ready = false
    private var faces = 0
    private var error: String? = null

    fun generate(hdrEquirectangularTexture: Int): Boolean {
        require(hdrEquirectangularTexture != 0)
        releaseResources()
        val previousViewport = IntArray(4)
        val previousFramebuffer = IntArray(1)
        val previousActiveTexture = IntArray(1)
        val previousProgram = IntArray(1)
        glGetIntegerv(GL_VIEWPORT, previousViewport)
        glGetIntegerv(GL_FRAMEBUFFER_BINDING_EXT, previousFramebuffer)
        glGetIntegerv(GL_ACTIVE_TEXTURE, previousActiveTexture)
        glGetIntegerv(GL_CURRENT_PROGRAM, previousProgram)
        val depthWasEnabled = glIsEnabled(GL_DEPTH_TEST)
        val cullWasEnabled = glIsEnabled(GL_CULL_FACE)
        val blendWasEnabled = glIsEnabled(GL_BLEND)
        val scissorWasEnabled = glIsEnabled(GL_SCISSOR_TEST)
        glDisable(GL_DEPTH_TEST)
        glDisable(GL_CULL_FACE)
        glDisable(GL_BLEND)
        glDisable(GL_SCISSOR_TEST)
        error = null
        faces = 0
        return try {
            val caps = GL.getCapabilities()
            check(caps.GL_EXT_framebuffer_object) { "EXT framebuffer objects are required." }
            check(caps.GL_ARB_texture_float) { "Floating-point textures are required for HDR IBL." }
            check(caps.GL_ARB_shader_texture_lod) { "Explicit cubemap LOD sampling is required." }
            convertProgram = program(VERTEX, CONVERT)
            irradianceProgram = program(VERTEX, IRRADIANCE)
            prefilterProgram = program(VERTEX, PREFILTER)
            brdfProgram = program(VERTEX, BRDF)
            fbo = glGenFramebuffersEXT()
            environment = cubemap(128, 8)
            irradiance = cubemap(32, 1)
            prefiltered = cubemap(128, 5)
            lut = texture2d(128)
            renderCube(environment, 128, 1, convertProgram) { p, _ -> bind2d(p, "uEquirectangularMap", 0, hdrEquirectangularTexture) }
            glBindTexture(GL_TEXTURE_CUBE_MAP, environment)
            glGenerateMipmapEXT(GL_TEXTURE_CUBE_MAP)
            glTexParameteri(GL_TEXTURE_CUBE_MAP, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR)
            glBindTexture(GL_TEXTURE_CUBE_MAP, 0)
            renderCube(irradiance, 32, 1, irradianceProgram) { p, _ -> bindCube(p, "uEnvironmentMap", 0, environment) }
            renderCube(prefiltered, 128, 5, prefilterProgram) { p, mip ->
                bindCube(p, "uEnvironmentMap", 0, environment)
                f1(p, "uRoughness", mip / 4f)
                f1(p, "uSourceResolution", 128f)
            }
            renderLut()
            ready = true
            true
        } catch (t: Throwable) {
            error = t.message ?: t.javaClass.simpleName
            releaseResources()
            false
        } finally {
            glBindFramebufferEXT(GL_FRAMEBUFFER_EXT, previousFramebuffer[0])
            glViewport(previousViewport[0], previousViewport[1], previousViewport[2], previousViewport[3])
            glActiveTexture(previousActiveTexture[0])
            glUseProgram(previousProgram[0])
            if (depthWasEnabled) glEnable(GL_DEPTH_TEST) else glDisable(GL_DEPTH_TEST)
            if (cullWasEnabled) glEnable(GL_CULL_FACE) else glDisable(GL_CULL_FACE)
            if (blendWasEnabled) glEnable(GL_BLEND) else glDisable(GL_BLEND)
            if (scissorWasEnabled) glEnable(GL_SCISSOR_TEST) else glDisable(GL_SCISSOR_TEST)
        }
    }

    fun bind(irradianceUnit: Int, prefilterUnit: Int, lutUnit: Int) {
        check(ready) { "IBL resources are not ready." }
        glActiveTexture(GL_TEXTURE0 + irradianceUnit); glBindTexture(GL_TEXTURE_CUBE_MAP, irradiance)
        glActiveTexture(GL_TEXTURE0 + prefilterUnit); glBindTexture(GL_TEXTURE_CUBE_MAP, prefiltered)
        glActiveTexture(GL_TEXTURE0 + lutUnit); glBindTexture(GL_TEXTURE_2D, lut)
    }

    fun status() = Status(ready, environment, irradiance, prefiltered, lut, faces, error)
    override fun close() = releaseResources()

    private fun cubemap(size: Int, levels: Int): Int {
        val id = glGenTextures(); glBindTexture(GL_TEXTURE_CUBE_MAP, id)
        glTexParameteri(GL_TEXTURE_CUBE_MAP, GL_TEXTURE_MIN_FILTER, if (levels > 1) GL_LINEAR_MIPMAP_LINEAR else GL_LINEAR)
        glTexParameteri(GL_TEXTURE_CUBE_MAP, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_CUBE_MAP, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_CUBE_MAP, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_CUBE_MAP, GL_TEXTURE_WRAP_R, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_CUBE_MAP, GL_TEXTURE_MAX_LEVEL, levels - 1)
        for (m in 0 until levels) for (face in 0..5) {
            val d = (size shr m).coerceAtLeast(1)
            glTexImage2D(GL_TEXTURE_CUBE_MAP_POSITIVE_X + face, m, GL_RGB16F_ARB, d, d, 0, GL_RGB, GL_FLOAT, null as ByteBuffer?)
        }
        glBindTexture(GL_TEXTURE_CUBE_MAP, 0); return id
    }

    private fun texture2d(size: Int): Int {
        val id = glGenTextures(); glBindTexture(GL_TEXTURE_2D, id)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA16F_ARB, size, size, 0, GL_RGBA, GL_FLOAT, null as ByteBuffer?)
        glBindTexture(GL_TEXTURE_2D, 0); return id
    }

    private fun renderCube(tex: Int, base: Int, levels: Int, shader: Int, configure: (Int, Int) -> Unit) {
        glBindFramebufferEXT(GL_FRAMEBUFFER_EXT, fbo); glUseProgram(shader)
        for (mip in 0 until levels) {
            val size = (base shr mip).coerceAtLeast(1); glViewport(0, 0, size, size); configure(shader, mip)
            for (face in 0..5) {
                glFramebufferTexture2DEXT(GL_FRAMEBUFFER_EXT, GL_COLOR_ATTACHMENT0_EXT, GL_TEXTURE_CUBE_MAP_POSITIVE_X + face, tex, mip)
                glDrawBuffer(GL_COLOR_ATTACHMENT0_EXT)
                val status = glCheckFramebufferStatusEXT(GL_FRAMEBUFFER_EXT)
                check(status == GL_FRAMEBUFFER_COMPLETE_EXT) { "IBL cubemap FBO incomplete: face=" + face + " mip=" + mip + " status=" + status }
                i1(shader, "uFace", face); glClear(GL_COLOR_BUFFER_BIT); quad(); faces++
            }
        }
        glUseProgram(0); glBindFramebufferEXT(GL_FRAMEBUFFER_EXT, 0); glActiveTexture(GL_TEXTURE0)
    }

    private fun renderLut() {
        glBindFramebufferEXT(GL_FRAMEBUFFER_EXT, fbo)
        glFramebufferTexture2DEXT(GL_FRAMEBUFFER_EXT, GL_COLOR_ATTACHMENT0_EXT, GL_TEXTURE_2D, lut, 0)
        glDrawBuffer(GL_COLOR_ATTACHMENT0_EXT)
        val status = glCheckFramebufferStatusEXT(GL_FRAMEBUFFER_EXT)
        check(status == GL_FRAMEBUFFER_COMPLETE_EXT) { "BRDF LUT FBO incomplete: " + status }
        glViewport(0, 0, 128, 128); glUseProgram(brdfProgram); glClear(GL_COLOR_BUFFER_BIT); quad()
        glUseProgram(0); glBindFramebufferEXT(GL_FRAMEBUFFER_EXT, 0)
    }

    private fun quad() { glBegin(GL_QUADS); glVertex2f(-1f,-1f); glVertex2f(1f,-1f); glVertex2f(1f,1f); glVertex2f(-1f,1f); glEnd() }
    private fun bind2d(p: Int,n: String,u: Int,id: Int) { glActiveTexture(GL_TEXTURE0+u); glBindTexture(GL_TEXTURE_2D,id); i1(p,n,u) }
    private fun bindCube(p: Int,n: String,u: Int,id: Int) { glActiveTexture(GL_TEXTURE0+u); glBindTexture(GL_TEXTURE_CUBE_MAP,id); i1(p,n,u) }
    private fun i1(p: Int,n: String,v: Int) { val l=glGetUniformLocation(p,n); if(l>=0) glUniform1i(l,v) }
    private fun f1(p: Int,n: String,v: Float) { val l=glGetUniformLocation(p,n); if(l>=0) glUniform1f(l,v) }

    private fun program(vs: String, fs: String): Int {
        val v=compile(GL_VERTEX_SHADER,vs)
        val f=try { compile(GL_FRAGMENT_SHADER,fs) } catch(t:Throwable) { glDeleteShader(v); throw t }
        val p=glCreateProgram(); glAttachShader(p,v); glAttachShader(p,f); glLinkProgram(p)
        val ok=glGetProgrami(p,GL_LINK_STATUS)==GL_TRUE; val log=glGetProgramInfoLog(p)
        glDeleteShader(v); glDeleteShader(f); check(ok) { "IBL link failed: " + log }; return p
    }
    private fun compile(type: Int, source: String): Int {
        val s=glCreateShader(type); glShaderSource(s,source); glCompileShader(s)
        val ok=glGetShaderi(s,GL_COMPILE_STATUS)==GL_TRUE; val log=glGetShaderInfoLog(s)
        check(ok) { "IBL shader compile failed: " + log }; return s
    }
    private fun releaseResources() {
        intArrayOf(environment,irradiance,prefiltered,lut).filter { it!=0 }.forEach(::glDeleteTextures)
        intArrayOf(convertProgram,irradianceProgram,prefilterProgram,brdfProgram).filter { it!=0 }.forEach(::glDeleteProgram)
        if(fbo!=0 && GL.getCapabilities().GL_EXT_framebuffer_object) glDeleteFramebuffersEXT(fbo)
        environment=0; irradiance=0; prefiltered=0; lut=0; fbo=0
        convertProgram=0; irradianceProgram=0; prefilterProgram=0; brdfProgram=0; ready=false
    }

    companion object {
        private const val VERTEX = """
            #version 120
            varying vec2 vUv;
            void main(){ vUv=gl_Vertex.xy*0.5+0.5; gl_Position=vec4(gl_Vertex.xy,0.0,1.0); }
        """
        private const val FACE = """
            vec3 faceDir(int f,vec2 p){
              if(f==0)return normalize(vec3(1.0,-p.y,-p.x)); if(f==1)return normalize(vec3(-1.0,-p.y,p.x));
              if(f==2)return normalize(vec3(p.x,1.0,p.y)); if(f==3)return normalize(vec3(p.x,-1.0,-p.y));
              if(f==4)return normalize(vec3(p.x,-p.y,1.0)); return normalize(vec3(-p.x,-p.y,-1.0));
            }
        """
        private val CONVERT = """
            #version 120
            uniform sampler2D uEquirectangularMap; uniform int uFace; varying vec2 vUv; const float PI=3.14159265359;
            """ + FACE + """
            void main(){ vec3 d=faceDir(uFace,vUv*2.0-1.0); vec2 uv=vec2(atan(d.z,d.x)/(2.0*PI)+0.5,asin(clamp(d.y,-1.0,1.0))/PI+0.5); gl_FragColor=vec4(texture2D(uEquirectangularMap,uv).rgb,1.0); }
        """
        private val IRRADIANCE = """
            #version 120
            uniform samplerCube uEnvironmentMap; uniform int uFace; varying vec2 vUv; const float PI=3.14159265359;
            """ + FACE + """
            void main(){ vec3 N=faceDir(uFace,vUv*2.0-1.0); vec3 up=abs(N.y)<0.999?vec3(0.0,1.0,0.0):vec3(1.0,0.0,0.0); vec3 T=normalize(cross(up,N)); vec3 B=normalize(cross(N,T)); vec3 sum=vec3(0.0); const int S=128; const float GA=2.39996323; for(int i=0;i<S;i++){ float k=float(i)+0.5; float ct=sqrt(1.0-k/float(S)); float st=sqrt(max(0.0,1.0-ct*ct)); float phi=k*GA; vec3 l=normalize(T*cos(phi)*st+B*sin(phi)*st+N*ct); sum+=textureCube(uEnvironmentMap,l).rgb; } gl_FragColor=vec4(PI*sum/float(S),1.0); }
        """
        private val PREFILTER = """
            #version 120
            #extension GL_ARB_shader_texture_lod : enable
            uniform samplerCube uEnvironmentMap; uniform int uFace; uniform float uRoughness; uniform float uSourceResolution; varying vec2 vUv; const float PI=3.14159265359;
            """ + FACE + """
            float radicalInverse(float b){ float r=0.0; float inv=0.5; for(int i=0;i<16;i++){ r+=mod(b,2.0)*inv; b=floor(b*0.5); inv*=0.5; } return r; }
            vec3 sampleGGX(vec2 Xi,vec3 N,float rough){ float a=max(rough*rough,0.001); float phi=2.0*PI*Xi.x; float ct=sqrt((1.0-Xi.y)/(1.0+(a*a-1.0)*Xi.y)); float st=sqrt(max(0.0,1.0-ct*ct)); vec3 H=vec3(cos(phi)*st,sin(phi)*st,ct); vec3 up=abs(N.z)<0.999?vec3(0.0,0.0,1.0):vec3(1.0,0.0,0.0); vec3 T=normalize(cross(up,N)); return normalize(T*H.x+cross(N,T)*H.y+N*H.z); }
            void main(){ vec3 N=faceDir(uFace,vUv*2.0-1.0); vec3 V=N; if(uRoughness<0.001){ gl_FragColor=vec4(textureCube(uEnvironmentMap,N).rgb,1.0); return; } vec3 sum=vec3(0.0); float weight=0.0; const int S=128; for(int i=0;i<S;i++){ vec2 Xi=vec2(float(i)/float(S),radicalInverse(float(i))); vec3 H=sampleGGX(Xi,N,uRoughness); vec3 L=normalize(2.0*dot(V,H)*H-V); float nl=max(dot(N,L),0.0); if(nl>0.0){ float nh=max(dot(N,H),0.0); float vh=max(dot(V,H),0.0001); float a=uRoughness*uRoughness; float a2=a*a; float d=a2/max(PI*pow(nh*nh*(a2-1.0)+1.0,2.0),0.0001); float pdf=max(d*nh/(4.0*vh),0.0001); float sampleSA=1.0/(float(S)*pdf); float texelSA=4.0*PI/(6.0*uSourceResolution*uSourceResolution); float sourceMip=max(0.0,0.5*log2(sampleSA/texelSA)); sum+=textureCubeLodARB(uEnvironmentMap,L,sourceMip).rgb*nl; weight+=nl; } } gl_FragColor=vec4(sum/max(weight,0.0001),1.0); }
        """
        private val BRDF = """
            #version 120
            varying vec2 vUv; const float PI=3.14159265359;
            float radicalInverse(float b){ float r=0.0; float inv=0.5; for(int i=0;i<16;i++){ r+=mod(b,2.0)*inv; b=floor(b*0.5); inv*=0.5; } return r; }
            vec3 sampleGGX(vec2 Xi,float rough){ float a=max(rough*rough,0.001); float phi=2.0*PI*Xi.x; float ct=sqrt((1.0-Xi.y)/(1.0+(a*a-1.0)*Xi.y)); float st=sqrt(max(0.0,1.0-ct*ct)); return vec3(cos(phi)*st,sin(phi)*st,ct); }
            float geometry(float nv,float rough){ float k=rough*rough*0.5; return nv/max(nv*(1.0-k)+k,0.0001); }
            void main(){ float nv=max(vUv.x,0.001); float rough=max(vUv.y,0.001); vec3 V=vec3(sqrt(max(0.0,1.0-nv*nv)),0.0,nv); float A=0.0; float B=0.0; const int S=256; for(int i=0;i<S;i++){ vec2 Xi=vec2(float(i)/float(S),radicalInverse(float(i))); vec3 H=sampleGGX(Xi,rough); vec3 L=normalize(2.0*dot(V,H)*H-V); float nl=max(L.z,0.0); float nh=max(H.z,0.0); float vh=max(dot(V,H),0.0); if(nl>0.0){ float G=geometry(nv,rough)*geometry(nl,rough); float gv=G*vh/max(nh*nv,0.0001); float Fc=pow(1.0-vh,5.0); A+=(1.0-Fc)*gv; B+=Fc*gv; } } gl_FragColor=vec4(A/float(S),B/float(S),0.0,1.0); }
        """
    }
}