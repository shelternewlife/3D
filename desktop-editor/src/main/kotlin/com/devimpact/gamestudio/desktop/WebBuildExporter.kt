package com.devimpact.gamestudio.desktop

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Creates a portable static browser build from the saved game project.
 * The browser runtime currently renders scene primitive meshes; source assets
 * and all scene documents are included unchanged for downstream web runtime work.
 */
internal object WebBuildExporter {
    data class Result(val directory: File, val archive: File, val sceneCount: Int, val assetCount: Int)

    fun export(projectDirectory: File, outputDirectory: String, version: String): Result {
        require(projectDirectory.isDirectory) { "Open a valid game project before exporting Web." }
        val projectRoot = projectDirectory.canonicalFile
        val output = File(projectRoot, outputDirectory.trim()).canonicalFile
        require(output.toPath().startsWith(projectRoot.toPath()) && output != projectRoot) {
            "Web output must be a subfolder inside the selected project."
        }
        val webRoot = File(output, "web").apply { if (!exists()) require(mkdirs()) { "Cannot create Web output folder." } }
        val scenesSource = File(projectRoot, "scenes")
        require(scenesSource.isDirectory) { "The project has no scenes folder. Save a scene before exporting Web." }
        val scenes = scenesSource.walkTopDown().filter { it.isFile && it.name.endsWith(".scene.json", true) }.toList()
        require(scenes.isNotEmpty()) { "No .scene.json files were found in the project's scenes folder." }
        val activeScene = File(projectRoot, ".active-scene").takeIf { it.isFile }
            ?.readText(Charsets.UTF_8)?.trim()?.replace('\\', '/')
            ?.takeIf { it.startsWith("scenes/") && File(projectRoot, it).isFile }
            ?: scenes.first().relativeTo(projectRoot).invariantSeparatorsPath
        File(webRoot, "scenes").deleteRecursively()
        copyTree(scenesSource, File(webRoot, "scenes"))
        val assetsSource = File(projectRoot, "assets")
        val assetCount = if (assetsSource.isDirectory) {
            File(webRoot, "assets").deleteRecursively()
            copyTree(assetsSource, File(webRoot, "assets"))
            File(webRoot, "assets").walkTopDown().count { it.isFile }
        } else 0
        val safeActiveScene = activeScene.replace("\\", "\\\\").replace("\"", "\\\"").replace("<", "\\u003c").replace("\n", "")
        File(webRoot, "index.html").writeText(html(safeActiveScene), Charsets.UTF_8)
        File(webRoot, "README.txt").writeText(
            "DevImpact 3D Web Build\n" +
                "Version: $version\n" +
                "Scenes exported: ${scenes.size}\n" +
                "Assets copied: $assetCount\n\n" +
                "Run locally from this folder: python -m http.server 8000\n" +
                "Then open http://localhost:8000 in a modern browser.\n\n" +
                "The included browser runtime renders active primitive meshes (cube, sphere, plane, cylinder and capsule approximation), transforms and base material colors.\n" +
                "All scene JSON files and the assets folder are copied into this package. Imported model rendering, full physics, audio, scripts, skeletal animation and particle simulation are not yet implemented by this browser runtime.\n",
            Charsets.UTF_8
        )
        File(webRoot, "web-build.json").writeText(
            "{\n  \"format\": \"devimpact-web-build-v1\",\n  \"version\": \"$version\",\n  \"activeScene\": \"$activeScene\",\n  \"sceneCount\": ${scenes.size},\n  \"assetCount\": $assetCount\n}\n",
            Charsets.UTF_8
        )
        val archive = File(output, "web-build-$version.zip")
        archive.parentFile.mkdirs()
        ZipOutputStream(archive.outputStream().buffered()).use { zip ->
            webRoot.walkTopDown().filter { it.isFile }.forEach { file ->
                val name = "web/" + file.relativeTo(webRoot).invariantSeparatorsPath
                zip.putNextEntry(ZipEntry(name))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        require(archive.isFile && archive.length() > 0L) { "Web archive was not created." }
        return Result(webRoot, archive, scenes.size, assetCount)
    }

    private fun copyTree(source: File, destination: File) {
        source.walkTopDown().forEach { item ->
            val target = File(destination, item.relativeTo(source).path)
            if (item.isDirectory) {
                require(target.exists() || target.mkdirs()) { "Cannot create export folder: ${target.absolutePath}" }
            } else {
                target.parentFile.mkdirs()
                item.copyTo(target, overwrite = true)
            }
        }
    }

    private fun html(activeScene: String): String = """
<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>DevImpact 3D Web Build</title>
<style>
*{box-sizing:border-box}html,body{margin:0;width:100%;height:100%;overflow:hidden;background:#101522;color:#e8edf7;font:14px system-ui,sans-serif}
#view{display:block;width:100%;height:100%;touch-action:none}#bar{position:fixed;left:16px;top:14px;z-index:2;padding:10px 14px;border:1px solid #ffffff22;border-radius:10px;background:#111827dd;backdrop-filter:blur(8px)}
#bar strong{display:block;font-size:14px}#status{color:#aebbd0;font-size:12px;margin-top:4px}#help{position:fixed;right:16px;bottom:14px;padding:9px 12px;border-radius:9px;background:#111827bb;color:#c7d2e3;font-size:12px}
#error{color:#ff9b9b}
</style></head>
<body>
<canvas id="view"></canvas>
<div id="bar"><strong>DevImpact 3D — Web Runtime</strong><div id="status">Loading scene…</div></div>
<div id="help">Drag: orbit · Wheel: zoom · R: reset view</div>
<script>
(function(){
"use strict";
const SCENE_URL = "$activeScene";
const canvas=document.getElementById("view"), status=document.getElementById("status");
const gl=canvas.getContext("webgl",{antialias:true,alpha:false});
if(!gl){status.innerHTML='<span id="error">WebGL is not available in this browser.</span>';return;}
const vs="attribute vec3 p;uniform mat4 mvp;void main(){gl_Position=mvp*vec4(p,1.0);}";
const fs="precision mediump float;uniform vec3 color;void main(){vec3 n=normalize(vec3(0.35,0.8,0.45));float l=0.28+0.72*max(dot(normalize(vec3(0.0,0.0,1.0)),n),0.0);gl_FragColor=vec4(color*l,1.0);}";
function shader(type,src){const s=gl.createShader(type);gl.shaderSource(s,src);gl.compileShader(s);if(!gl.getShaderParameter(s,gl.COMPILE_STATUS))throw new Error(gl.getShaderInfoLog(s));return s;}
const program=gl.createProgram();gl.attachShader(program,shader(gl.VERTEX_SHADER,vs));gl.attachShader(program,shader(gl.FRAGMENT_SHADER,fs));gl.linkProgram(program);
if(!gl.getProgramParameter(program,gl.LINK_STATUS))throw new Error(gl.getProgramInfoLog(program));
gl.useProgram(program);const pLoc=gl.getAttribLocation(program,"p"),mLoc=gl.getUniformLocation(program,"mvp"),cLoc=gl.getUniformLocation(program,"color");
gl.enable(gl.DEPTH_TEST);
function mul(a,b){const o=new Float32Array(16);for(let c=0;c<4;c++)for(let r=0;r<4;r++)o[c*4+r]=a[r]*b[c*4]+a[4+r]*b[c*4+1]+a[8+r]*b[c*4+2]+a[12+r]*b[c*4+3];return o;}
function ident(){return new Float32Array([1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1]);}
function trans(x,y,z){const m=ident();m[12]=x;m[13]=y;m[14]=z;return m;}
function scale(x,y,z){const m=ident();m[0]=x;m[5]=y;m[10]=z;return m;}
function rx(a){const c=Math.cos(a),s=Math.sin(a);return new Float32Array([1,0,0,0,0,c,s,0,0,-s,c,0,0,0,0,1]);}
function ry(a){const c=Math.cos(a),s=Math.sin(a);return new Float32Array([c,0,-s,0,0,1,0,0,s,0,c,0,0,0,0,1]);}
function rz(a){const c=Math.cos(a),s=Math.sin(a);return new Float32Array([c,s,0,0,-s,c,0,0,0,0,1,0,0,0,0,1]);}
function perspective(f,asp,n,far){const t=1/Math.tan(f/2),m=new Float32Array(16);m[0]=t/asp;m[5]=t;m[10]=(far+n)/(n-far);m[11]=-1;m[14]=2*far*n/(n-far);return m;}
function lookAt(eye,center){let z=norm(sub(eye,center)),x=norm(cross([0,1,0],z)),y=cross(z,x);return new Float32Array([x[0],y[0],z[0],0,x[1],y[1],z[1],0,x[2],y[2],z[2],0,-dot(x,eye),-dot(y,eye),-dot(z,eye),1]);}
function sub(a,b){return [a[0]-b[0],a[1]-b[1],a[2]-b[2]];}function dot(a,b){return a[0]*b[0]+a[1]*b[1]+a[2]*b[2];}function cross(a,b){return [a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]];}function norm(a){const l=Math.hypot(a[0],a[1],a[2])||1;return a.map(v=>v/l);}
function cube(){return [-.5,-.5,.5,.5,-.5,.5,.5,.5,.5,-.5,-.5,.5,.5,.5,.5,-.5,.5,.5,.5,-.5,-.5,-.5,-.5,.5,-.5,.5,.5,-.5,-.5,-.5,.5,.5,.5,.5,-.5,.5,-.5,-.5,-.5,-.5,.5,-.5,.5,.5,-.5,-.5,.5,.5,.5,.5,-.5,.5,.5,-.5,-.5,-.5,-.5,-.5,.5,-.5,.5,.5,.5,-.5,-.5,-.5,.5,.5,.5,.5,-.5,.5,.5,-.5,-.5,-.5,-.5,-.5,.5,-.5,.5,.5,-.5,-.5,-.5,.5,.5,-.5,.5,.5,.5,-.5,.5,-.5].reduce((a,v)=>{a.push(v);return a;},[]);}
function makeGeometry(kind){let v=[];
if(kind==="PLANE"){v=[-5,0,-5,5,0,-5,5,0,5,-5,0,-5,5,0,5,-5,0,5];}
else if(kind==="SPHERE"||kind==="CAPSULE"||kind==="CHARACTER"){const lat=16,lon=24;for(let y=0;y<lat;y++){const a=Math.PI*y/lat,b=Math.PI*(y+1)/lat;for(let x=0;x<lon;x++){const c=2*Math.PI*x/lon,d=2*Math.PI*(x+1)/lon;const pt=(t,q)=>[Math.sin(t)*Math.cos(q)*.5,Math.cos(t)*.5,Math.sin(t)*Math.sin(q)*.5];const p1=pt(a,c),p2=pt(b,c),p3=pt(b,d),p4=pt(a,d);v.push(...p1,...p2,...p3,...p1,...p3,...p4);}}}
else if(kind==="CYLINDER"){const n=24;for(let i=0;i<n;i++){const a=i*2*Math.PI/n,b=(i+1)*2*Math.PI/n,x=Math.cos(a)*.5,z=Math.sin(a)*.5,X=Math.cos(b)*.5,Z=Math.sin(b)*.5;v.push(x,-.5,z,X,-.5,Z,X,.5,Z,x,-.5,z,X,.5,Z,x,.5,z,0,.5,0,X,.5,Z,x,.5,z,0,-.5,0,x,-.5,z,X,-.5,Z,0,-.5,0);}}
else {const faces=[[-.5,-.5,.5,.5,-.5,.5,.5,.5,.5,-.5,-.5,.5,.5,.5,.5,-.5,.5,.5],[.5,-.5,-.5,-.5,-.5,-.5,-.5,.5,-.5,.5,-.5,-.5,-.5,.5,-.5,.5,.5,-.5],[ -.5,-.5,-.5,-.5,-.5,.5,-.5,.5,.5,-.5,-.5,-.5,-.5,.5,.5,-.5,.5,-.5],[.5,-.5,.5,.5,-.5,-.5,.5,.5,-.5,.5,-.5,.5,.5,.5,-.5,.5,.5,.5],[-.5,.5,.5,.5,.5,.5,.5,.5,-.5,-.5,.5,.5,.5,.5,-.5,-.5,.5,-.5],[-.5,-.5,-.5,.5,-.5,-.5,.5,-.5,.5,-.5,-.5,-.5,.5,-.5,.5,-.5,-.5,.5]];faces.forEach(f=>v.push(...f));}
return new Float32Array(v);}
const cache={};function buffer(kind){if(!cache[kind]){const b=gl.createBuffer(),data=makeGeometry(kind);gl.bindBuffer(gl.ARRAY_BUFFER,b);gl.bufferData(gl.ARRAY_BUFFER,data,gl.STATIC_DRAW);cache[kind]={b,count:data.length/3};}return cache[kind];}
let objects=[],angle=.75,elevation=.42,distance=12,drag=null,bg=[.035,.045,.075];
function resize(){const d=Math.min(devicePixelRatio||1,2),w=Math.max(1,Math.floor(canvas.clientWidth*d)),h=Math.max(1,Math.floor(canvas.clientHeight*d));if(canvas.width!==w||canvas.height!==h){canvas.width=w;canvas.height=h;gl.viewport(0,0,w,h);}}
function frame(){resize();gl.clearColor(bg[0],bg[1],bg[2],1);gl.clear(gl.COLOR_BUFFER_BIT|gl.DEPTH_BUFFER_BIT);
const eye=[Math.sin(angle)*Math.cos(elevation)*distance,Math.sin(elevation)*distance,Math.cos(angle)*Math.cos(elevation)*distance],view=lookAt(eye,[0,0,0]),proj=perspective(Math.PI/3,canvas.width/canvas.height,.05,1000);
objects.forEach(o=>{if(o.active===false||o.meshRenderer&&o.meshRenderer.enabled===false||o.meshFilter&&o.meshFilter.visible===false)return;let kind=(o.meshFilter&&o.meshFilter.primitive)||(o.mesh&&o.mesh.primitive)||o.type;if(kind==="EMPTY"||kind==="EMPTY_PARENT"||kind==="CAMERA"||kind==="LIGHT"||kind==="PARTICLE_SYSTEM")return;if(kind==="TERRAIN")kind="PLANE";if(!["CUBE","SPHERE","PLANE","CYLINDER","CAPSULE","CHARACTER"].includes(kind))return;
const t=o.transform||{},p=t.position||{},r=t.rotationDegrees||{},s=t.scale||{},rad=Math.PI/180;
let model=mul(trans(p.x||0,p.y||0,p.z||0),mul(rz((r.z||0)*rad),mul(ry((r.y||0)*rad),mul(rx((r.x||0)*rad),scale(s.x||1,s.y||1,s.z||1)))));
if(kind==="PLANE"||kind==="TERRAIN"){model=mul(model,scale(1,.01,1));}
const mvp=mul(proj,mul(view,model)),g=buffer(kind);gl.bindBuffer(gl.ARRAY_BUFFER,g.b);gl.enableVertexAttribArray(pLoc);gl.vertexAttribPointer(pLoc,3,gl.FLOAT,false,0,0);gl.uniformMatrix4fv(mLoc,false,mvp);
const col=(o.material&&o.material.color)||(o.mesh&&o.mesh.color)||{x:.42,y:.62,z:.88};gl.uniform3f(cLoc,Math.max(0,col.x||0),Math.max(0,col.y||0),Math.max(0,col.z||0));gl.drawArrays(gl.TRIANGLES,0,g.count);
});requestAnimationFrame(frame);}
canvas.addEventListener("pointerdown",e=>{drag=[e.clientX,e.clientY];canvas.setPointerCapture(e.pointerId);});
canvas.addEventListener("pointermove",e=>{if(!drag)return;angle+=(e.clientX-drag[0])*.008;elevation=Math.max(-1.35,Math.min(1.35,elevation+(e.clientY-drag[1])*.008));drag=[e.clientX,e.clientY];});
canvas.addEventListener("pointerup",()=>drag=null);canvas.addEventListener("pointercancel",()=>drag=null);
canvas.addEventListener("wheel",e=>{distance=Math.max(2,Math.min(80,distance*Math.exp(e.deltaY*.001)));e.preventDefault();},{passive:false});
window.addEventListener("keydown",e=>{if(e.key.toLowerCase()==="r"){angle=.75;elevation=.42;distance=12;}});
fetch(SCENE_URL).then(r=>{if(!r.ok)throw new Error("Could not load scene file: "+SCENE_URL);return r.json();}).then(scene=>{
objects=scene.objects||[];const c=scene.settings&&scene.settings.environmentColor;if(c)bg=[c.x,c.y,c.z];status.textContent=objects.length+" scene object(s) · "+SCENE_URL+" · primitive WebGL renderer";frame();
}).catch(e=>{status.innerHTML='<span id="error">'+String(e.message)+"</span>";});
})();
</script></body></html>
""".trimIndent()
}
