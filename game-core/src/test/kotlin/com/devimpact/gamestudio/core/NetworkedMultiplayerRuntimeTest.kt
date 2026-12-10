package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class NetworkedMultiplayerRuntimeTest {
 @Test fun transportCarriesPacketsAndServerReplicatesWorldState() {
  val (client,server)=InMemoryMultiplayerTransport.pair()
  val runtime=NetworkedMultiplayerRuntime("room")
  runtime.addPlayer(MultiplayerPlayer("p1","One","red"),0L)
  runtime.addPlayer(MultiplayerPlayer("p2","Two","blue"),0L)
  runtime.attach("p1",server,1L)
  val incoming=client.receive().map{MultiplayerWireCodec.decode(it)}
  assertTrue(incoming.any{it.kind==MultiplayerPacketKind.SERVER_SNAPSHOT})
  runtime.publishWorldEntity("avatar-1","p1",Float3(4f,0f,2f))
  val delta=client.receive().map{MultiplayerWireCodec.decode(it)}.first{it.kind==MultiplayerPacketKind.WORLD_DELTA}
  assertEquals(Float3(4f,0f,2f),delta.entity!!.position)
  assertEquals(1L,runtime.entity("avatar-1")!!.revision)
  val replica=MultiplayerClientReplica("room","p1")
  val (client2,server2)=InMemoryMultiplayerTransport.pair()
  runtime.attach("p2",server2,2L)
  runtime.publishWorldEntity("avatar-1","p1",Float3(9f,0f,2f))
  replica.receive(client)
  assertEquals(Float3(9f,0f,2f),replica.snapshot()!!.worldEntities.first{it.entityId=="avatar-1"}.position)
 }
 @Test fun heartbeatTimeoutAndGraceWindowSupportReconnect() {
  val (client,server)=InMemoryMultiplayerTransport.pair()
  val runtime=NetworkedMultiplayerRuntime("room",heartbeatTimeoutMillis=1000L,reconnectGraceMillis=5000L)
  runtime.addPlayer(MultiplayerPlayer("p1","One","red"),0L)
  runtime.attach("p1",server,0L)
  runtime.pump(1500L)
  assertEquals(MultiplayerConnectionStatus.RECONNECTING,runtime.player("p1")!!.connection)
  val (client2,server2)=InMemoryMultiplayerTransport.pair()
  assertTrue(runtime.reconnect("p1",server2,2000L,0L))
  assertEquals(MultiplayerConnectionStatus.CONNECTED,runtime.player("p1")!!.connection)
  assertTrue(client2.receive().isNotEmpty())
 }
 @Test fun sharedObjectivesAndResourceTransfersAreAuthoritative() {
  val (c1,s1)=InMemoryMultiplayerTransport.pair()
  val (c2,s2)=InMemoryMultiplayerTransport.pair()
  val runtime=NetworkedMultiplayerRuntime("coop")
  runtime.addPlayer(MultiplayerPlayer("a","A","team"),0L)
  runtime.addPlayer(MultiplayerPlayer("b","B","team"),0L)
  runtime.attach("a",s1,0L);runtime.attach("b",s2,0L)
  runtime.defineObjective("rescue",3)
  runtime.seedResource("a","medkit",5)
  runtime.transferResource("a","b","medkit",2)
  assertEquals(3,runtime.snapshot().inventories["a"]!!["medkit"])
  assertEquals(2,runtime.snapshot().inventories["b"]!!["medkit"])
  val clientPacket=MultiplayerWirePacket("coop","a",1L,kind=MultiplayerPacketKind.MISSION_CONTRIBUTION,objectiveId="rescue",amount=2)
  c1.send(MultiplayerWireCodec.encode(clientPacket));runtime.pump(100L)
  assertEquals(2,runtime.objective("rescue")!!.current)
  assertEquals(2,runtime.objective("rescue")!!.contributors["a"])
 }
 @Test fun rolesAndCompetitiveMatchHaveServerOwnedScores() {
  val runtime=NetworkedMultiplayerRuntime("versus")
  runtime.addPlayer(MultiplayerPlayer("a","A","red"),0L)
  runtime.addPlayer(MultiplayerPlayer("b","B","blue"),0L)
  val (_,s1)=InMemoryMultiplayerTransport.pair();val (_,s2)=InMemoryMultiplayerTransport.pair()
  runtime.attach("a",s1,0L);runtime.attach("b",s2,0L)
  runtime.assignRole("a","medic");assertEquals("medic",runtime.player("a")!!.role)
  runtime.startMatch(3);runtime.recordMatchScore("b",3)
  assertEquals(MultiplayerMatchStatus.FINISHED,runtime.matchState().status)
  assertEquals("blue",runtime.matchState().winningTeamId)
 }
 @Test fun snapshotRestoresSessionWorldAndSharedProgress() {
  val runtime=NetworkedMultiplayerRuntime("persist")
  runtime.addPlayer(MultiplayerPlayer("a","A","team"),0L)
  runtime.publishWorldEntity("avatar","a",Float3(1f,2f,3f))
  runtime.defineObjective("build",4)
  val restored=NetworkedMultiplayerRuntime("persist",initial=runtime.snapshot())
  assertEquals(runtime.snapshot(),restored.snapshot())
 }
}
