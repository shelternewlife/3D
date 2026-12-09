package com.devimpact.gamestudio.desktop
import com.devimpact.gamestudio.core.Float3
import java.io.Closeable
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import kotlin.math.*
/** Actual stereo point-source audio with distance attenuation, directional panning and occlusion filtering. */
internal class SpatialAudioRuntime:Closeable {
 @Volatile private var closed=false;@Volatile private var worker:Thread?=null
 @Synchronized fun playTone(source:Float3,listener:Float3,forward:Float3,occlusion:Float){
  require(occlusion.isFinite()&&occlusion in 0f..1f);worker?.takeIf{it.isAlive}?.interrupt()
  worker=Thread({
   val format=AudioFormat(44100f,16,2,true,false);var line:javax.sound.sampled.SourceDataLine?=null
   try{line=AudioSystem.getSourceDataLine(format);line.open(format,8192);line.start()
    val dx=source.x-listener.x;val dz=source.z-listener.z;val distance=sqrt(dx*dx+(source.y-listener.y)*(source.y-listener.y)+dz*dz)
    val pan=((dx*forward.z-dz*forward.x)/distance.coerceAtLeast(0.001f)).coerceIn(-1f,1f)
    val leftGain=cos((pan+1f)*PI/4.0).toFloat();val rightGain=sin((pan+1f)*PI/4.0).toFloat()
    val attenuation=1f/(1f+distance*0.08f)*(1f-0.65f*occlusion);val bytes=ByteArray(4096);var phase=0.0;var low=0.0;var frames=0
    while(!closed&&frames<44100){var offset=0;while(offset<bytes.size&&frames<44100){phase=(phase+2.0*PI*440.0/44100.0)%(2.0*PI);val raw=sin(phase);val cutoff=(0.92f-0.78f*occlusion).coerceIn(0.08f,0.92f);low+=cutoff*(raw-low);val sample=(low*attenuation*0.32*32767.0).toInt().coerceIn(-32767,32767);val left=(sample*leftGain).toInt();val right=(sample*rightGain).toInt();bytes[offset++]=(left and 255).toByte();bytes[offset++]=((left shr 8) and 255).toByte();bytes[offset++]=(right and 255).toByte();bytes[offset++]=((right shr 8) and 255).toByte();frames++};if(!closed)line.write(bytes,0,offset)}
   }catch(_:Exception){}finally{line?.stop();line?.close()}
  },"DevImpact-Spatial-Audio").apply{isDaemon=true;start()}
 }
 @Synchronized fun stop(){worker?.interrupt();worker=null}
 @Synchronized fun playSiren(source:Float3,listener:Float3,forward:Float3,occlusion:Float,level:Int=3){
  require(occlusion.isFinite()&&occlusion in 0f..1f&&level in 1..3)
  worker?.takeIf{it.isAlive}?.interrupt()
  worker=Thread({
   val format=AudioFormat(44100f,16,2,true,false);var line:javax.sound.sampled.SourceDataLine?=null
   try{line=AudioSystem.getSourceDataLine(format);line.open(format,8192);line.start()
    val dx=source.x-listener.x;val dz=source.z-listener.z;val distance=sqrt(dx*dx+(source.y-listener.y)*(source.y-listener.y)+dz*dz)
    val pan=((dx*forward.z-dz*forward.x)/distance.coerceAtLeast(0.001f)).coerceIn(-1f,1f)
    val leftGain=cos((pan+1f)*PI/4.0).toFloat();val rightGain=sin((pan+1f)*PI/4.0).toFloat()
    val attenuation=1f/(1f+distance*0.035f)*(1f-0.65f*occlusion);val bytes=ByteArray(4096);var frames=0
    while(!closed&&!Thread.currentThread().isInterrupted&&frames<44100*6){var offset=0
     while(offset<bytes.size&&frames<44100*6&&!Thread.currentThread().isInterrupted){
      val frequency=if((frames/11025)%2==0) 760.0+level*95.0 else 1080.0+level*115.0
      val phase=2.0*PI*frequency*(frames%44100)/44100.0
      val envelope=0.22+0.08*sin(2.0*PI*2.2*frames/44100.0)
      val sample=(sin(phase)*envelope*attenuation*32767.0).toInt().coerceIn(-32767,32767)
      val left=(sample*leftGain).toInt();val right=(sample*rightGain).toInt()
      bytes[offset++]=(left and 255).toByte();bytes[offset++]=((left shr 8) and 255).toByte()
      bytes[offset++]=(right and 255).toByte();bytes[offset++]=((right shr 8) and 255).toByte();frames++
     }
     if(!Thread.currentThread().isInterrupted)line.write(bytes,0,offset)
    }
   }catch(_:Exception){}finally{line?.stop();line?.close()}
  },"DevImpact-Field-Siren").apply{isDaemon=true;start()}
 }
 @Synchronized override fun close(){closed=true;worker?.interrupt();worker=null}
}
