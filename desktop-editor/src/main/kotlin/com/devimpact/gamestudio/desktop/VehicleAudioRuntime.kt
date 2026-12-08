package com.devimpact.gamestudio.desktop

import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.math.PI
import kotlin.math.sin

/** Real-time synthesized engine and two-tone emergency siren output for the desktop editor. */
internal class VehicleAudioRuntime : AutoCloseable {
    @Volatile private var engineOn=false
    @Volatile private var sirenOn=false
    @Volatile private var throttle=0f
    @Volatile private var closed=false
    private var worker: Thread?=null

    @Synchronized fun startEngine(throttleValue: Float) {
        throttle=throttleValue.coerceIn(0f,1f)
        engineOn=true
        ensureWorker()
    }
    fun setThrottle(value: Float) { throttle=value.coerceIn(0f,1f) }
    fun stopEngine() { engineOn=false }
    @Synchronized fun startSiren() { sirenOn=true; ensureWorker() }
    fun stopSiren() { sirenOn=false }

    @Synchronized private fun ensureWorker() {
        if(worker?.isAlive==true || closed) return
        worker=Thread({
            val format=AudioFormat(22050f,16,1,true,false)
            var line: SourceDataLine?=null
            try {
                line=AudioSystem.getSourceDataLine(format)
                line.open(format,4096)
                line.start()
                val bytes=ByteArray(1024)
                var enginePhase=0.0
                var sirenPhase=0.0
                var sampleClock=0L
                while(!closed && (engineOn || sirenOn)) {
                    for(i in 0 until bytes.size step 2) {
                        val engine=if(engineOn) {
                            val frequency=42.0+throttle*118.0
                            enginePhase=(enginePhase+2.0*PI*frequency/22050.0)%(2.0*PI)
                            (sin(enginePhase)+0.35*sin(enginePhase*2.01)+0.16*sin(enginePhase*3.97))*0.22
                        } else 0.0
                        val siren=if(sirenOn) {
                            val sweep=(sin(2.0*PI*0.72*sampleClock/22050.0)+1.0)*0.5
                            val frequency=620.0+sweep*430.0
                            sirenPhase=(sirenPhase+2.0*PI*frequency/22050.0)%(2.0*PI)
                            sin(sirenPhase)*0.28
                        } else 0.0
                        val sample=((engine+siren).coerceIn(-0.8,0.8)*32767.0).toInt()
                        bytes[i]=(sample and 0xff).toByte()
                        bytes[i+1]=((sample shr 8) and 0xff).toByte()
                        sampleClock++
                    }
                    if(engineOn || sirenOn) line.write(bytes,0,bytes.size)
                }
                line.drain()
            } catch (_: Exception) {
                // Audio hardware may be unavailable; controls remain safe and retry on next start.
            } finally {
                line?.stop()
                line?.close()
            }
        },"DevImpact-Vehicle-Audio").apply { isDaemon=true; start() }
    }

    @Synchronized override fun close() {
        closed=true
        engineOn=false
        sirenOn=false
        worker?.interrupt()
        worker=null
    }
}
