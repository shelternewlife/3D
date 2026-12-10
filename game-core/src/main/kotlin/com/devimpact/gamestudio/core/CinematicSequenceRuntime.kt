package com.devimpact.gamestudio.core

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable data class CineVec3(val x:Float,val y:Float,val z:Float) {
    fun lerp(other:CineVec3,t:Float)=CineVec3(x+(other.x-x)*t,y+(other.y-y)*t,z+(other.z-z)*t)
}
@Serializable data class CinematicShot(
    val id:String,val duration:Float,val cameraStart:CineVec3,val cameraEnd:CineVec3,
    val targetStart:CineVec3,val targetEnd:CineVec3,val dialogue:String,val speaker:String,
    val eventId:String,val transitionSeconds:Float=0.45f
)
@Serializable data class CinematicSequence(val id:String,val title:String,val shots:List<CinematicShot>)
@Serializable data class CinematicSnapshot(
    val sequenceIndex:Int=0,val shotIndex:Int=0,val elapsed:Float=0f,val playing:Boolean=false,
    val completed:Boolean=false,val triggeredEvents:Set<String> = emptySet(),
    val camera:CineVec3=CineVec3(0f,2f,8f),val target:CineVec3=CineVec3(0f,1f,0f),
    val dialogue:String="",val speaker:String="",val eventId:String="",val transitionAlpha:Float=1f
)

/** Timeline sequencer for deterministic 3D camera moves, dialogue, event cues and fades. */
class CinematicSequenceRuntime {
    private val lock=Any()
    private val json=Json{prettyPrint=true;ignoreUnknownKeys=true}
    private val sequences=listOf(
        CinematicSequence("first-contact","First Contact",listOf(
            CinematicShot("establishing",5f,CineVec3(0f,4f,12f),CineVec3(2f,3f,8f),CineVec3(0f,1f,0f),CineVec3(0f,1.2f,0f),"The signal came from beyond the ridge.","NARRATOR","signal-detected"),
            CinematicShot("approach",6f,CineVec3(2f,3f,8f),CineVec3(0f,2f,3f),CineVec3(0f,1.2f,0f),CineVec3(0f,1.4f,0f),"Stay close. Something is moving in the mist.","SCOUT","character-approach"),
            CinematicShot("reveal",5f,CineVec3(0f,2f,3f),CineVec3(-3f,2.5f,5f),CineVec3(0f,1.4f,0f),CineVec3(0f,1.8f,-1f),"We are not alone here.","SCOUT","reveal-entity")
        )),
        CinematicSequence("storm-arrival","Storm Arrival",listOf(
            CinematicShot("storm-wide",4f,CineVec3(-8f,7f,10f),CineVec3(-3f,5f,7f),CineVec3(0f,0f,0f),CineVec3(0f,1f,0f),"The storm is closing in.","NARRATOR","storm-start"),
            CinematicShot("ground-level",5f,CineVec3(-3f,5f,7f),CineVec3(4f,1.5f,3f),CineVec3(0f,1f,0f),CineVec3(1f,1f,0f),"Move! We need shelter now.","COMMANDER","evacuation-order"),
            CinematicShot("safe-zone",5f,CineVec3(4f,1.5f,3f),CineVec3(0f,3f,8f),CineVec3(1f,1f,0f),CineVec3(0f,1f,0f),"Everyone made it. Secure the perimeter.","COMMANDER","safe-zone-reached")
        ))
    )
    private var state=CinematicSnapshot()
    fun sequences()=sequences
    fun snapshot()=synchronized(lock){state}
    fun start(sequenceId:String?=null)=synchronized(lock){
        val index=sequenceId?.let{sequences.indexOfFirst{s->s.id==it}}?.takeIf{it>=0}?:0
        state=CinematicSnapshot(sequenceIndex=index,playing=true)
        updatePoseLocked()
        state
    }
    fun setPlaying(playing:Boolean)=synchronized(lock){
        state=state.copy(playing=playing&&!state.completed);state
    }
    fun nextSequence()=synchronized(lock){
        val next=(state.sequenceIndex+1)%sequences.size
        state=CinematicSnapshot(sequenceIndex=next,playing=true);updatePoseLocked();state
    }
    fun skipShot()=synchronized(lock){
        if(state.completed)return@synchronized state
        val shots=sequences[state.sequenceIndex].shots
        val current=shots[state.shotIndex]
        val triggered=state.triggeredEvents+current.eventId
        val next=state.shotIndex+1
        if(next>=shots.size) state=state.copy(shotIndex=shots.lastIndex,elapsed=shots.last().duration,playing=false,completed=true,triggeredEvents=triggered,transitionAlpha=1f)
        else state=state.copy(shotIndex=next,elapsed=0f,triggeredEvents=triggered)
        updatePoseLocked();state
    }
    fun advance(deltaSeconds:Float)=synchronized(lock){
        require(deltaSeconds.isFinite()&&deltaSeconds in 0f..0.25f)
        if(!state.playing||state.completed||deltaSeconds==0f)return@synchronized state
        var remaining=deltaSeconds
        while(remaining>0f&&state.playing&&!state.completed){
            val shot=sequences[state.sequenceIndex].shots[state.shotIndex]
            val step=minOf(remaining,shot.duration-state.elapsed)
            state=state.copy(elapsed=state.elapsed+step)
            remaining-=step
            if(state.elapsed>=shot.duration){
                val triggered=state.triggeredEvents+shot.eventId
                val next=state.shotIndex+1
                state=if(next>=sequences[state.sequenceIndex].shots.size)
                    state.copy(triggeredEvents=triggered,playing=false,completed=true,transitionAlpha=1f)
                else state.copy(shotIndex=next,elapsed=0f,triggeredEvents=triggered,transitionAlpha=1f)
            }
        }
        updatePoseLocked()
        state
    }
    private fun updatePoseLocked(){
        val shot=sequences[state.sequenceIndex].shots[state.shotIndex]
        val t=(state.elapsed/shot.duration).coerceIn(0f,1f)
        val fade=(shot.transitionSeconds.coerceAtLeast(0.01f)/shot.duration).coerceAtMost(0.49f)
        val alpha=when{t<fade->1f-t/fade;t>1f-fade->(t-(1f-fade))/fade;else->0f}
        state=state.copy(camera=shot.cameraStart.lerp(shot.cameraEnd,t),target=shot.targetStart.lerp(shot.targetEnd,t),
            dialogue=shot.dialogue,speaker=shot.speaker,eventId=shot.eventId,transitionAlpha=alpha)
    }
    fun save(file:File)=synchronized(lock){
        file.parentFile?.mkdirs();val tmp=File(file.parentFile,file.name+".tmp")
        tmp.writeText(json.encodeToString(state))
        try{Files.move(tmp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE)}
        catch(_:Exception){Files.move(tmp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING)}
        state
    }
    fun restore(file:File)=synchronized(lock){
        require(file.isFile){"Cinematic save file does not exist."}
        val loaded=json.decodeFromString<CinematicSnapshot>(file.readText())
        require(loaded.sequenceIndex in sequences.indices)
        require(loaded.shotIndex in sequences[loaded.sequenceIndex].shots.indices)
        require(loaded.elapsed.isFinite()&&loaded.elapsed>=0f&&loaded.elapsed<=sequences[loaded.sequenceIndex].shots[loaded.shotIndex].duration)
        state=loaded;updatePoseLocked();state
    }
}
