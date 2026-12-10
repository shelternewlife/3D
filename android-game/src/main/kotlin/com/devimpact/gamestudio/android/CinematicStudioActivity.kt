package com.devimpact.gamestudio.android

import android.app.Activity
import android.graphics.Color
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.devimpact.gamestudio.core.CinematicSequenceRuntime
import com.devimpact.gamestudio.core.CinematicSnapshot
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** Real-time 3D cinematic preview with a moving virtual camera, timed dialogue and event cuts. */
class CinematicStudioActivity:Activity(){
    private lateinit var runtime:CinematicSequenceRuntime
    private lateinit var saveFile:File
    private lateinit var renderer:CinematicSceneRenderer
    private lateinit var dialogue:TextView
    private lateinit var transition:android.view.View
    private val handler=Handler(Looper.getMainLooper())
    private val refresh=object:Runnable{
        override fun run(){
            if(!::runtime.isInitialized)return
            val state=runtime.snapshot()
            dialogue.text=if(state.dialogue.isBlank())" " else "${state.speaker}:  ${state.dialogue}"
            transition.alpha=state.transitionAlpha.coerceIn(0f,1f)
            status.text=runtime.sequences()[state.sequenceIndex].title+" • SHOT ${state.shotIndex+1}/${runtime.sequences()[state.sequenceIndex].shots.size} • "+if(state.playing)"PLAYING" else if(state.completed)"COMPLETE" else "PAUSED"
            handler.postDelayed(this,100)
        }
    }
    private lateinit var status:TextView

    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        runtime=CinematicSequenceRuntime()
        saveFile=File(filesDir,"game-data/cinematics/state.json")
        if(saveFile.isFile)runCatching{runtime.restore(saveFile)}
        if(runtime.snapshot().dialogue.isBlank())runtime.start()
        val gl=GLSurfaceView(this).apply{setEGLContextClientVersion(2);preserveEGLContextOnPause=true}
        renderer=CinematicSceneRenderer(runtime)
        gl.setRenderer(renderer);gl.renderMode=GLSurfaceView.RENDERMODE_CONTINUOUSLY
        status=TextView(this).apply{setTextColor(Color.WHITE);setPadding(12,8,12,8);setBackgroundColor(0x99000000.toInt());textSize=13f}
        dialogue=TextView(this).apply{setTextColor(Color.WHITE);textSize=16f;setPadding(16,12,16,12);setBackgroundColor(0xCC101820.toInt());minHeight=76}
        transition=android.view.View(this).apply{setBackgroundColor(Color.BLACK);alpha=1f;isClickable=false}
        val buttons=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;setBackgroundColor(0xDD101820.toInt())}
        fun action(label:String,callback:()->Unit){buttons.addView(Button(this).apply{text=label;setOnClickListener(callback)},LinearLayout.LayoutParams(0,-2,1f))}
        action("PLAY / PAUSE"){runtime.setPlaying(!runtime.snapshot().playing);persist()}
        action("SKIP SHOT"){runtime.skipShot();persist()}
        action("NEXT STORY"){runtime.nextSequence();persist()}
        action("RESTART"){runtime.start(runtime.sequences()[runtime.snapshot().sequenceIndex].id);persist()}
        val root=FrameLayout(this);root.addView(gl,FrameLayout.LayoutParams(-1,-1))
        root.addView(status,FrameLayout.LayoutParams(-1,-2,Gravity.TOP))
        root.addView(transition,FrameLayout.LayoutParams(-1,-1))
        val bottom=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        bottom.addView(dialogue,LinearLayout.LayoutParams(-1,-2));bottom.addView(buttons,LinearLayout.LayoutParams(-1,-2))
        root.addView(bottom,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        setContentView(root)
    }
    override fun onResume(){super.onResume();handler.post(refresh)}
    override fun onPause(){handler.removeCallbacks(refresh);persist();super.onPause()}
    private fun persist(){if(::runtime.isInitialized)runCatching{runtime.save(saveFile)}}
}

/** Procedural 3D set rendered with a camera transform driven by the cinematic timeline. */
private class CinematicSceneRenderer(private val runtime:CinematicSequenceRuntime):GLSurfaceView.Renderer{
    private var program=0
    private var mvpLocation=0
    private var colorLocation=0
    private var positionLocation=0
    private val view=FloatArray(16);private val projection=FloatArray(16);private val model=FloatArray(16);private val mvp=FloatArray(16)
    private val cube=buffer(floatArrayOf(
        -.5f,-.5f,-.5f,.5f,-.5f,-.5f,.5f,.5f,-.5f, -.5f,-.5f,-.5f,.5f,.5f,-.5f,-.5f,.5f,-.5f,
        -.5f,-.5f,.5f,.5f,-.5f,.5f,.5f,.5f,.5f, -.5f,-.5f,.5f,.5f,.5f,.5f,-.5f,.5f,.5f,
        -.5f,-.5f,-.5f,-.5f,.5f,-.5f,-.5f,.5f,.5f, -.5f,-.5f,-.5f,-.5f,.5f,.5f,-.5f,-.5f,.5f,
        .5f,-.5f,-.5f,.5f,.5f,-.5f,.5f,.5f,.5f, .5f,-.5f,-.5f,.5f,.5f,.5f,.5f,-.5f,.5f,
        -.5f,.5f,-.5f,.5f,.5f,-.5f,.5f,.5f,.5f, -.5f,.5f,-.5f,.5f,.5f,.5f,-.5f,.5f,.5f,
        -.5f,-.5f,-.5f,.5f,-.5f,-.5f,.5f,-.5f,.5f, -.5f,-.5f,-.5f,.5f,-.5f,.5f,-.5f,-.5f,.5f
    ))
    override fun onSurfaceCreated(gl:GL10?,config:EGLConfig?){
        GLES20.glClearColor(.035f,.055f,.09f,1f);GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        val vertex="attribute vec3 aPosition; uniform mat4 uMvp; void main(){gl_Position=uMvp*vec4(aPosition,1.0);}"
        val fragment="precision mediump float; uniform vec4 uColor; void main(){gl_FragColor=uColor;}"
        program=link(vertex,fragment)
        positionLocation=GLES20.glGetAttribLocation(program,"aPosition")
        mvpLocation=GLES20.glGetUniformLocation(program,"uMvp")
        colorLocation=GLES20.glGetUniformLocation(program,"uColor")
    }
    override fun onSurfaceChanged(gl:GL10?,width:Int,height:Int){
        GLES20.glViewport(0,0,width,height);Matrix.perspectiveM(projection,0,55f,width.toFloat()/height.coerceAtLeast(1),.1f,100f)
    }
    override fun onDrawFrame(gl:GL10?){
        val state=runtime.advance(1f/60f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        Matrix.setLookAtM(view,0,state.camera.x,state.camera.y,state.camera.z,state.target.x,state.target.y,state.target.z,0f,1f,0f)
        draw(-4f,-.5f,0f,18f,1f,18f,.12f,.2f,.24f)
        draw(0f,.5f,0f,1.4f,2f,1.4f,.18f,.42f,.36f)
        draw(-3f,1f,-1f,.7f,2f,.7f,.65f,.32f,.2f)
        draw(2f,1f,-2f,.7f,2f,.7f,.22f,.5f,.78f)
        draw(4f,.25f,1f,2f,.5f,2f,.42f,.38f,.24f)
        draw(-6f,.1f,-3f,1.2f,.2f,1.2f,.16f,.28f,.18f)
        draw(6f,.1f,-4f,1.4f,.2f,1.4f,.16f,.28f,.18f)
        val cue=state.eventId.hashCode()
        val pulse=1f+(kotlin.math.sin(state.elapsed*5f)*.08f)
        draw(0f,2.4f,-1f,pulse,pulse,pulse,if(cue%2==0).95f else .2f,.7f,.18f)
    }
    private fun draw(x:Float,y:Float,z:Float,sx:Float,sy:Float,sz:Float,r:Float,g:Float,b:Float){
        Matrix.setIdentityM(model,0);Matrix.translateM(model,0,x,y,z);Matrix.scaleM(model,0,sx,sy,sz)
        Matrix.multiplyMM(mvp,0,view,0,model,0);Matrix.multiplyMM(mvp,0,projection,0,mvp,0)
        GLES20.glUseProgram(program);GLES20.glUniformMatrix4fv(mvpLocation,1,false,mvp,0);GLES20.glUniform4f(colorLocation,r,g,b,1f)
        GLES20.glEnableVertexAttribArray(positionLocation);GLES20.glVertexAttribPointer(positionLocation,3,GLES20.GL_FLOAT,false,0,cube)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES,0,36);GLES20.glDisableVertexAttribArray(positionLocation)
    }
    private fun buffer(values:FloatArray):FloatBuffer=ByteBuffer.allocateDirect(values.size*4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply{put(values);position(0)}
    private fun link(v:String,f:String):Int{
        fun shader(type:Int,source:String):Int{val s=GLES20.glCreateShader(type);GLES20.glShaderSource(s,source);GLES20.glCompileShader(s);val ok=IntArray(1);GLES20.glGetShaderiv(s,GLES20.GL_COMPILE_STATUS,ok,0);check(ok[0]==GLES20.GL_TRUE){GLES20.glGetShaderInfoLog(s)};return s}
        val p=GLES20.glCreateProgram();GLES20.glAttachShader(p,shader(GLES20.GL_VERTEX_SHADER,v));GLES20.glAttachShader(p,shader(GLES20.GL_FRAGMENT_SHADER,f));GLES20.glLinkProgram(p);val ok=IntArray(1);GLES20.glGetProgramiv(p,GLES20.GL_LINK_STATUS,ok,0);check(ok[0]==GLES20.GL_TRUE){GLES20.glGetProgramInfoLog(p)};return p
    }
}
