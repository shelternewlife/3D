package com.devimpact.gamestudio.android

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.ar.core.Anchor
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Camera
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** ARCore-backed camera tracking, plane discovery, world anchors, spatial selection and image capture. */
class RealityStudioActivity : Activity() {
    private lateinit var gl: GLSurfaceView
    private lateinit var renderer: RealityArRenderer
    private lateinit var status: TextView
    private var session: Session? = null
    private var installRequested = false
    private var zoom = 1f
    private var exposure = 1f
    private var filter = 0
    private val ui = Handler(Looper.getMainLooper())
    private val filters = arrayOf("Natural", "Mono", "Warm", "Cool", "High contrast")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        gl = GLSurfaceView(this).apply {
            preserveEGLContextOnPause = true
            setEGLContextClientVersion(2)
            this@RealityStudioActivity.renderer = RealityArRenderer { message -> runOnUiThread { status.text = message } }
            setRenderer(this@RealityStudioActivity.renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_UP) {
                    this@RealityStudioActivity.renderer.tap(event.x, event.y)
                    true
                } else true
            }
        }
        status = TextView(this).apply {
            setTextColor(Color.WHITE);textSize=12f;setPadding(12,8,12,8)
            setBackgroundColor(0x99000000.toInt());text="AR camera waiting for permission and tracking."
        }
        val controls = LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL;setBackgroundColor(0x99000000.toInt()) }
        fun control(label:String, action:()->Unit) {
            controls.addView(Button(this).apply { text=label;setOnClickListener(action) },
                LinearLayout.LayoutParams(0,-2,1f))
        }
        control("PLACE") { renderer.setPlacementEnabled(true);toast("Tap a detected surface to place an anchored object.") }
        control("STYLE") { renderer.cycleStyle();toast("Next placed object style selected.") }
        control("CLEAR") { renderer.clearAnchors();toast("Anchored objects removed from this AR session.") }
        val cameraControls=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL;setBackgroundColor(0x99000000.toInt()) }
        fun cameraButton(label:String,action:()->Unit) {
            cameraControls.addView(Button(this).apply{text=label;setOnClickListener(action)},LinearLayout.LayoutParams(0,-2,1f))
        }
        cameraButton("ZOOM −"){zoom=(zoom-0.15f).coerceAtLeast(1f);renderer.setCameraControls(zoom,exposure,filter)}
        cameraButton("ZOOM +"){zoom=(zoom+0.15f).coerceAtMost(2.5f);renderer.setCameraControls(zoom,exposure,filter)}
        cameraButton("BRIGHT −"){exposure=(exposure-0.1f).coerceAtLeast(0.4f);renderer.setCameraControls(zoom,exposure,filter)}
        cameraButton("BRIGHT +"){exposure=(exposure+0.1f).coerceAtMost(1.8f);renderer.setCameraControls(zoom,exposure,filter)}
        cameraButton("FILTER"){filter=(filter+1)%filters.size;renderer.setCameraControls(zoom,exposure,filter);toast("Camera filter: ${filters[filter]}")}
        val capture=Button(this).apply{text="CAPTURE PHOTO";setOnClickListener{capturePhoto()}}
        val cinema=Button(this).apply{text="OPEN CINEMATIC STUDIO";setOnClickListener{startActivity(android.content.Intent(this@RealityStudioActivity,CinematicStudioActivity::class.java))}}
        val root=FrameLayout(this)
        root.addView(gl,FrameLayout.LayoutParams(-1,-1))
        root.addView(status,FrameLayout.LayoutParams(-1,-2,Gravity.TOP))
        val panel=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        panel.addView(controls);panel.addView(cameraControls);panel.addView(capture,LinearLayout.LayoutParams(-1,-2));panel.addView(cinema,LinearLayout.LayoutParams(-1,-2))
        root.addView(panel,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        gl.onResume()
        if (checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA),9101);return
        }
        startArSession()
    }

    private fun startArSession() {
        try {
            val install=ArCoreApk.getInstance().requestInstall(this,!installRequested)
            if(install==ArCoreApk.InstallStatus.INSTALL_REQUESTED){installRequested=true;return}
            if(session==null){
                val newSession=Session(this)
                session=newSession
                val config=Config(newSession).apply{
                    planeFindingMode=Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                    lightEstimationMode=Config.LightEstimationMode.ENVIRONMENTAL_HDR
                    focusMode=Config.FocusMode.AUTO
                    updateMode=Config.UpdateMode.LATEST_CAMERA_IMAGE
                }
                newSession.configure(config)
                renderer.attachSession(newSession)
            }
            session?.resume()
        } catch (failure: Exception) {
            toast("AR could not start: ${failure.message ?: failure.javaClass.simpleName}")
            status.text="AR unavailable on this device. Check Google Play Services for AR and camera support."
        }
    }

    override fun onPause() {
        gl.onPause()
        runCatching { session?.pause() }
        super.onPause()
    }

    override fun onDestroy() {
        renderer.releaseAnchors()
        session?.close()
        session=null
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==9101){
            if(grantResults.firstOrNull()==PackageManager.PERMISSION_GRANTED) startArSession()
            else toast("Camera permission is required for AR tracking and capture.")
        }else if(requestCode==9102){
            if(grantResults.firstOrNull()==PackageManager.PERMISSION_GRANTED) capturePhoto()
            else toast("Storage permission is required to save photos on this Android version.")
        }
    }

    private fun capturePhoto(){
        if(Build.VERSION.SDK_INT<=28&&checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),9102)
            return
        }
        val bitmap=Bitmap.createBitmap(gl.width.coerceAtLeast(1),gl.height.coerceAtLeast(1),Bitmap.Config.ARGB_8888)
        android.view.PixelCopy.request(gl,bitmap,{result->
            if(result!=android.view.PixelCopy.SUCCESS){
                bitmap.recycle()
                toast("Could not capture the AR camera frame.")
            }else{
            var savedUri:android.net.Uri?=null
            try{
                val values=ContentValues().apply{
                    put(MediaStore.Images.Media.DISPLAY_NAME,"GPlatform-AR-${System.currentTimeMillis()}.jpg")
                    put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg")
                    if(Build.VERSION.SDK_INT>=29){
                        put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/GPlatform")
                        put(MediaStore.Images.Media.IS_PENDING,1)
                    }
                }
                val uri=contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values)
                    ?:error("Could not create image in the photo library.")
                savedUri=uri
                contentResolver.openOutputStream(uri)?.use{out->check(bitmap.compress(Bitmap.CompressFormat.JPEG,94,out)){"JPEG encoding failed."}}
                    ?:error("Could not open image destination.")
                if(Build.VERSION.SDK_INT>=29)contentResolver.update(uri,ContentValues().apply{put(MediaStore.Images.Media.IS_PENDING,0)},null,null)
                toast("Photo saved to Pictures/GPlatform.")
            }catch(failure:Exception){
                savedUri?.let{runCatching{contentResolver.delete(it,null,null)}}
                toast(failure.message?:"Photo save failed.")
            }finally{bitmap.recycle()}
            }
        },ui)
    }

    private fun toast(message:String)=Toast.makeText(this,message,Toast.LENGTH_SHORT).show()
}

private data class ArPlacedObject(val anchor:Anchor,var style:Int,var scale:Float=1f)

/** OpenGL camera background and ARCore world-space plane/anchor renderer. */
private class RealityArRenderer(private val onStatus:(String)->Unit):GLSurfaceView.Renderer{
    @Volatile private var session:Session?=null
    private var cameraTexture=0
    private var cameraProgram=0
    private var objectProgram=0
    private var planeProgram=0
    private var cameraPosition=0
    private var cameraTexCoord=0
    private var cameraSampler=0
    private var filterUniform=0
    private var exposureUniform=0
    private var zoomUniform=0
    private var objectMvp=0
    private var objectColor=0
    private var planeMvp=0
    private var planeColor=0
    private var objectPosition=0
    private var planePosition=0
    private val ndc=direct(floatArrayOf(-1f,-1f,1f,-1f,-1f,1f,1f,1f))
    private val tex=direct(FloatArray(8))
    private val vertices=direct(floatArrayOf(
        -1f,-1f,0f,1f,-1f,0f,-1f,1f,0f,1f,1f,0f
    ))
    private val cube=direct(floatArrayOf(
        -.5f,-.5f,-.5f,.5f,-.5f,-.5f,.5f,.5f,-.5f, -.5f,-.5f,-.5f,.5f,.5f,-.5f,-.5f,.5f,-.5f,
        -.5f,-.5f,.5f,.5f,-.5f,.5f,.5f,.5f,.5f, -.5f,-.5f,.5f,.5f,.5f,.5f,-.5f,.5f,.5f,
        -.5f,-.5f,-.5f,-.5f,.5f,-.5f,-.5f,.5f,.5f, -.5f,-.5f,-.5f,-.5f,.5f,.5f,-.5f,-.5f,.5f,
        .5f,-.5f,-.5f,.5f,.5f,-.5f,.5f,.5f,.5f, .5f,-.5f,-.5f,.5f,.5f,.5f,.5f,-.5f,.5f,
        -.5f,.5f,-.5f,.5f,.5f,-.5f,.5f,.5f,.5f, -.5f,.5f,-.5f,.5f,.5f,.5f,-.5f,.5f,.5f,
        -.5f,-.5f,-.5f,.5f,-.5f,-.5f,.5f,-.5f,.5f, -.5f,-.5f,-.5f,.5f,-.5f,.5f,-.5f,-.5f,.5f
    ))
    private val planeQuad=direct(floatArrayOf(-.5f,0f,-.5f,.5f,0f,-.5f,.5f,0f,.5f,-.5f,0f,.5f))
    private val view=FloatArray(16);private val projection=FloatArray(16);private val model=FloatArray(16);private val mvp=FloatArray(16)
    private val objects=ArrayList<ArPlacedObject>()
    private val pendingTap=AtomicReference<Pair<Float,Float>?>(null)
    @Volatile private var width=1;@Volatile private var height=1
    @Volatile private var zoom=1f;@Volatile private var exposure=1f;@Volatile private var filter=0
    @Volatile private var placementEnabled=true
    @Volatile private var style=0
    private var lastStatus=0L

    fun attachSession(value:Session){session=value}
    fun setCameraControls(z:Float,e:Float,f:Int){zoom=z;exposure=e;filter=f}
    fun setPlacementEnabled(enabled:Boolean){placementEnabled=enabled}
    fun cycleStyle(){style=(style+1)%4}
    fun tap(x:Float,y:Float){pendingTap.set(x to y)}
    fun clearAnchors(){synchronized(objects){objects.forEach{it.anchor.detach()};objects.clear()}}
    fun releaseAnchors(){clearAnchors()}

    override fun onSurfaceCreated(gl:GL10?,config:EGLConfig?){
        GLES20.glClearColor(0f,0f,0f,1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        cameraProgram=program(CAMERA_VERTEX,CAMERA_FRAGMENT)
        objectProgram=program(OBJECT_VERTEX,OBJECT_FRAGMENT)
        planeProgram=program(OBJECT_VERTEX,OBJECT_FRAGMENT)
        cameraPosition=GLES20.glGetAttribLocation(cameraProgram,"aPosition")
        cameraTexCoord=GLES20.glGetAttribLocation(cameraProgram,"aTexCoord")
        cameraSampler=GLES20.glGetUniformLocation(cameraProgram,"sTexture")
        filterUniform=GLES20.glGetUniformLocation(cameraProgram,"uFilter")
        exposureUniform=GLES20.glGetUniformLocation(cameraProgram,"uExposure")
        zoomUniform=GLES20.glGetUniformLocation(cameraProgram,"uZoom")
        objectPosition=GLES20.glGetAttribLocation(objectProgram,"aPosition")
        planePosition=GLES20.glGetAttribLocation(planeProgram,"aPosition")
        objectMvp=GLES20.glGetUniformLocation(objectProgram,"uMvp")
        objectColor=GLES20.glGetUniformLocation(objectProgram,"uColor")
        planeMvp=GLES20.glGetUniformLocation(planeProgram,"uMvp")
        planeColor=GLES20.glGetUniformLocation(planeProgram,"uColor")
        val ids=IntArray(1);GLES20.glGenTextures(1,ids,0);cameraTexture=ids[0]
        GLES20.glBindTexture(0x8D65,cameraTexture)
        GLES20.glTexParameteri(0x8D65,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR)
        GLES20.glTexParameteri(0x8D65,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR)
        GLES20.glTexParameteri(0x8D65,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(0x8D65,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE)
        session?.setCameraTextureName(cameraTexture)
    }
    override fun onSurfaceChanged(gl:GL10?,w:Int,h:Int){width=w.coerceAtLeast(1);height=h.coerceAtLeast(1);GLES20.glViewport(0,0,width,height)}
    override fun onDrawFrame(gl:GL10?){
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val s=session?:return
        try{
            s.setCameraTextureName(cameraTexture)
            val frame=s.update()
            drawCamera(frame)
            val camera=frame.camera
            if(camera.trackingState!=TrackingState.TRACKING){postStatus("Tracking camera: ${camera.trackingState}. Move the device slowly to initialize.");return}
            camera.getViewMatrix(view,0);camera.getProjectionMatrix(projection,0,0.1f,100f)
            projection[0]*=zoom;projection[5]*=zoom
            drawPlanes(s)
            processTap(frame)
            drawObjects(frame)
            val light=frame.lightEstimate.pixelIntensity.coerceIn(0.35f,1.8f)
            postStatus("TRACKING • planes ${s.getAllTrackables(Plane::class.java).count{it.trackingState==TrackingState.TRACKING}} • anchors ${synchronized(objects){objects.size}} • light ${"%.2f".format(light)}")
        }catch(failure:Exception){postStatus("AR frame: ${failure.message?:failure.javaClass.simpleName}")}
    }
    private fun drawCamera(frame:Frame){
        ndc.position(0);tex.position(0);frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES,ndc,Coordinates2d.TEXTURE_NORMALIZED,tex);ndc.position(0);tex.position(0)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glUseProgram(cameraProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(0x8D65,cameraTexture)
        GLES20.glUniform1i(cameraSampler,0);GLES20.glUniform1i(filterUniform,filter);GLES20.glUniform1f(exposureUniform,exposure);GLES20.glUniform1f(zoomUniform,zoom)
        GLES20.glEnableVertexAttribArray(cameraPosition);GLES20.glVertexAttribPointer(cameraPosition,2,GLES20.GL_FLOAT,false,0,ndc)
        GLES20.glEnableVertexAttribArray(cameraTexCoord);GLES20.glVertexAttribPointer(cameraTexCoord,2,GLES20.GL_FLOAT,false,0,tex)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4)
        GLES20.glDisableVertexAttribArray(cameraPosition);GLES20.glDisableVertexAttribArray(cameraTexCoord)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }
    private fun drawPlanes(s:Session){
        for(plane in s.getAllTrackables(Plane::class.java)){
            if(plane.trackingState!=TrackingState.TRACKING||plane.subsumedBy!=null)continue
            val pose=plane.centerPose;pose.toMatrix(model,0)
            Matrix.scaleM(model,0,plane.extentX.coerceAtLeast(.05f),1f,plane.extentZ.coerceAtLeast(.05f))
            mvp(pose=model)
            GLES20.glUseProgram(planeProgram);GLES20.glUniformMatrix4fv(planeMvp,1,false,mvp,0)
            GLES20.glUniform4f(planeColor,.15f,.85f,.55f,.24f)
            GLES20.glEnable(GLES20.GL_BLEND);GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA,GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glEnableVertexAttribArray(planePosition);GLES20.glVertexAttribPointer(planePosition,3,GLES20.GL_FLOAT,false,0,planeQuad)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_FAN,0,4);GLES20.glDisableVertexAttribArray(planePosition);GLES20.glDisable(GLES20.GL_BLEND)
        }
    }
    private fun processTap(frame:Frame){
        val tap=pendingTap.getAndSet(null)?:return
        if(!placementEnabled)return
        val hits=frame.hitTest(tap.first,tap.second)
        val hit=hits.firstOrNull{it.trackable is Plane&&(it.trackable as Plane).trackingState==TrackingState.TRACKING&&(it.trackable as Plane).isPoseInPolygon(it.hitPose)}
        if(hit==null){postStatus("No detected surface at that point. Scan a floor, table or wall first.");return}
        val pose=hit.hitPose
        synchronized(objects){
            val existing=objects.firstOrNull{val p=it.anchor.pose;distance(p,pose)<0.18f}
            if(existing!=null){existing.style=(existing.style+1)%4;existing.scale=(existing.scale*1.15f).coerceAtMost(2.5f);postStatus("Spatial interaction: selected object changed style and scale.");return}
            if(objects.size>=24){postStatus("Anchor limit reached. Clear objects to place more.");return}
            objects.add(ArPlacedObject(hit.createAnchor(),style))
        }
        postStatus("Virtual object anchored to detected real-world surface.")
    }
    private fun drawObjects(frame:Frame){
        val light=frame.lightEstimate.pixelIntensity.coerceIn(.35f,1.8f)
        synchronized(objects){
            val iterator=objects.iterator()
            while(iterator.hasNext()){
                val obj=iterator.next()
                if(obj.anchor.trackingState==TrackingState.STOPPED){obj.anchor.detach();iterator.remove();continue}
                obj.anchor.pose.toMatrix(model,0)
                Matrix.translateM(model,0,0f,.08f,0f)
                Matrix.scaleM(model,0,.13f*obj.scale,.13f*obj.scale,.13f*obj.scale)
                mvp(model)
                val colors=arrayOf(floatArrayOf(.15f,.75f,1f,1f),floatArrayOf(1f,.55f,.12f,1f),floatArrayOf(.55f,1f,.35f,1f),floatArrayOf(.9f,.35f,.8f,1f))
                val color=colors[obj.style]
                GLES20.glUseProgram(objectProgram);GLES20.glUniformMatrix4fv(objectMvp,1,false,mvp,0)
                GLES20.glUniform4f(objectColor,color[0]*light,color[1]*light,color[2]*light,1f)
                GLES20.glEnableVertexAttribArray(objectPosition);GLES20.glVertexAttribPointer(objectPosition,3,GLES20.GL_FLOAT,false,0,cube)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLES,0,36);GLES20.glDisableVertexAttribArray(objectPosition)
            }
        }
    }
    private fun mvp(pose:FloatArray){Matrix.multiplyMM(mvp,0,projection,0,view,0);Matrix.multiplyMM(mvp,0,mvp,0,pose,0)}
    private fun mvp(pose:Pose){pose.toMatrix(model,0);mvp(model)}
    private fun distance(a:Pose,b:Pose):Float{val x=a.tx()-b.tx();val y=a.ty()-b.ty();val z=a.tz()-b.tz();return kotlin.math.sqrt(x*x+y*y+z*z)}
    private fun postStatus(message:String){val now=System.currentTimeMillis();if(now-lastStatus>400){lastStatus=now;onStatus(message)}}
    private fun direct(values:FloatArray):FloatBuffer=ByteBuffer.allocateDirect(values.size*4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply{put(values);position(0)}
    private fun program(vertex:String,fragment:String):Int{
        fun compile(type:Int,source:String):Int{val shader=GLES20.glCreateShader(type);GLES20.glShaderSource(shader,source);GLES20.glCompileShader(shader);val ok=IntArray(1);GLES20.glGetShaderiv(shader,GLES20.GL_COMPILE_STATUS,ok,0);check(ok[0]==GLES20.GL_TRUE){GLES20.glGetShaderInfoLog(shader)};return shader}
        val p=GLES20.glCreateProgram();GLES20.glAttachShader(p,compile(GLES20.GL_VERTEX_SHADER,vertex));GLES20.glAttachShader(p,compile(GLES20.GL_FRAGMENT_SHADER,fragment));GLES20.glLinkProgram(p);val ok=IntArray(1);GLES20.glGetProgramiv(p,GLES20.GL_LINK_STATUS,ok,0);check(ok[0]==GLES20.GL_TRUE){GLES20.glGetProgramInfoLog(p)};return p
    }
    companion object{
        private const val CAMERA_VERTEX="attribute vec2 aPosition; attribute vec2 aTexCoord; varying vec2 vTex; uniform float uZoom; void main(){gl_Position=vec4(aPosition,0.0,1.0);vTex=vec2(0.5)+(aTexCoord-vec2(0.5))/uZoom;}"
        private const val CAMERA_FRAGMENT="#extension GL_OES_EGL_image_external : require\nprecision mediump float; varying vec2 vTex; uniform samplerExternalOES sTexture; uniform int uFilter; uniform float uExposure; void main(){vec4 c=texture2D(sTexture,vTex)*uExposure;float l=dot(c.rgb,vec3(0.299,0.587,0.114));if(uFilter==1)c.rgb=vec3(l);else if(uFilter==2)c.rgb=vec3(c.r*1.12,c.g*0.96,c.b*0.82);else if(uFilter==3)c.rgb=vec3(c.r*0.82,c.g*0.96,c.b*1.12);else if(uFilter==4)c.rgb=(c.rgb-0.5)*1.35+0.5;gl_FragColor=vec4(clamp(c.rgb,0.0,1.0),1.0);}"
        private const val OBJECT_VERTEX="attribute vec3 aPosition; uniform mat4 uMvp; void main(){gl_Position=uMvp*vec4(aPosition,1.0);}"
        private const val OBJECT_FRAGMENT="precision mediump float; uniform vec4 uColor; void main(){gl_FragColor=uColor;}"
    }
}
