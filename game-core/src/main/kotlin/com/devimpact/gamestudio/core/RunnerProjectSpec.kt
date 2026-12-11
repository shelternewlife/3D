package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
data class RunnerProjectSpec(
    val schemaVersion: Int = 1,
    val title: String,
    val packageName: String = "com.devimpact.generated.runner",
    val theme: String = "city",
    val laneCount: Int = 3,
    val startSpeed: Float = 8f,
    val player: PlayerAsset = PlayerAsset(),
    val environment: RunnerEnvironmentAsset = RunnerEnvironmentAsset(),
    val obstacles: List<ObstacleAsset> = listOf(ObstacleAsset("barrier"), ObstacleAsset("train")),
    val coin: CoinAsset = CoinAsset(),
    val actions: List<String> = listOf("left", "right", "jump", "slide")
)
@Serializable data class PlayerAsset(val id:String="runner",val shape:String="capsule",val color:String="#16C7E8",val height:Float=1.8f)
@Serializable data class RunnerEnvironmentAsset(val id:String="environment",val groundColor:String="#29364A",val skyColor:String="#101A2B",val props:List<String> = listOf("lamps"))
@Serializable data class ObstacleAsset(val id:String,val shape:String="box",val color:String="#F05252",val width:Float=0.8f,val height:Float=1f)
@Serializable data class CoinAsset(val color:String="#FFC928",val radius:Float=0.22f,val value:Int=1)

object RunnerSpecCodec {
    private val json=Json { prettyPrint=true; ignoreUnknownKeys=false; encodeDefaults=true }
    fun decode(source:String):RunnerProjectSpec {
        require(source.isNotBlank()) { "Paste a JSON game specification first." }
        val result=try { json.decodeFromString<RunnerProjectSpec>(source) }
        catch(e:SerializationException) { throw IllegalArgumentException("Invalid specification JSON: ${e.message}",e) }
        val errors=result.validate()
        require(errors.isEmpty()) { errors.joinToString("\n") }
        return result
    }
    fun encode(spec:RunnerProjectSpec)=json.encodeToString(RunnerProjectSpec.serializer(),spec)
}
fun RunnerProjectSpec.validate():List<String> = buildList {
    if(schemaVersion!=1)add("schemaVersion must be 1.")
    if(title.isBlank())add("title is required.")
    if(!Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*){2,}").matches(packageName))add("Invalid Android packageName.")
    if(theme !in setOf("city","jungle","desert","snow","futuristic"))add("Unsupported theme.")
    if(laneCount !in 3..5)add("laneCount must be between 3 and 5.")
    if(!startSpeed.isFinite()||startSpeed !in 2f..30f)add("startSpeed must be between 2 and 30.")
    if(!player.height.isFinite()||player.height !in 0.5f..4f)add("Invalid player height.")
    if(!player.color.matches(Regex("#[0-9a-fA-F]{6}")))add("Invalid player color.")
    if(!environment.groundColor.matches(Regex("#[0-9a-fA-F]{6}"))||!environment.skyColor.matches(Regex("#[0-9a-fA-F]{6}")))add("Invalid environment color.")
    if(obstacles.isEmpty())add("At least one obstacle is required.")
    obstacles.forEach { if(it.id.isBlank()||!it.color.matches(Regex("#[0-9a-fA-F]{6}"))||!it.width.isFinite()||it.width !in 0.2f..4f||!it.height.isFinite()||it.height !in 0.2f..5f)add("Invalid obstacle: ${it.id}") }
    if(!coin.radius.isFinite()||coin.radius !in 0.05f..1f||coin.value<1||!coin.color.matches(Regex("#[0-9a-fA-F]{6}")))add("Invalid coin configuration.")
    if(actions.isEmpty()||actions.any{it !in setOf("left","right","jump","slide")})add("Unsupported action.")
}
