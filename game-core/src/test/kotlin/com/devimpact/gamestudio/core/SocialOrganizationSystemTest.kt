package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class SocialOrganizationSystemTest {
    @Test fun reputationReactionsOrganizationsRanksAlliancesConflictsAndAgreementsWork() {
        val scene=GameObjectScene()
        val society=SocietySystem()
        val player=scene.create(GameObjectType.CHARACTER,"Player")
        val worker=scene.create(GameObjectType.CHARACTER,"Union Worker")
        val founder=scene.create(GameObjectType.CHARACTER,"Faction Founder")
        society.createCommunity(scene,"city","City",player.id,CommunityCulture("Common",emptySet(),emptyList()))
        society.addMember(scene,"city",worker.id,20f,"WORKER",Lifestyle.URBAN,0L)
        society.addMember(scene,"city",founder.id,50f,"ORGANIZER",Lifestyle.GOVERNANCE,0L)
        val social=SocialOrganizationSystem(scene,society)
        assertEquals(0,social.registerPlayer(player.id).reputation)
        social.registerInstitution("city-hall")
        social.recordPublicEvent(player.id,"city","HELPED_COMMUNITY",35,12)
        assertEquals(35,social.reputation(player.id))
        assertEquals(12,social.fame(player.id))
        assertTrue(social.reactionsFor(player.id).any{it.kind==SocialReactionKind.TRUST})

        val union=social.createOrganization("union","Workers Union",SocialOrganizationKind.UNION,"city",worker.id)
        val faction=social.createOrganization("civic-faction","Civic League",SocialOrganizationKind.FACTION,"city",founder.id)
        assertEquals("MEMBER",social.join(union.id,player.id).rank)
        assertEquals("STEWARD",social.promote(union.id,worker.id,player.id,"STEWARD",20).rank)
        val alliance=social.formAlliance("alliance-1",union.id,faction.id,65f)
        assertEquals(65f,alliance.strength,0f)

        val conflict=social.declareConflict("conflict-1",union.id,faction.id)
        social.contributeConflict(conflict.id,union.id,8f)
        social.contributeConflict(conflict.id,faction.id,3f)
        assertEquals(union.id,social.resolveConflict(conflict.id).winnerOrganizationId)

        val agreement=social.proposeAgreement("agreement-1","Workplace Charter",setOf(union.id,faction.id),"Protect worker safety and maintain dialogue.")
        assertEquals(SocialAgreementStatus.PROPOSED,social.signAgreement(agreement.id,union.id).status)
        assertEquals(SocialAgreementStatus.ACTIVE,social.signAgreement(agreement.id,faction.id).status)
        assertEquals(SocialAgreementStatus.BREACHED,social.breachAgreement(agreement.id,faction.id,"Refused safety inspection").status)
        assertTrue(social.reputation(founder.id)<0)
    }

    @Test fun reputationChangesActualEconomyTradePriceModifier() {
        val scene=GameObjectScene()
        val economy=EconomyMarketSystem()
        val society=SocietySystem()
        val player=scene.create(GameObjectType.CHARACTER,"Player")
        val merchant=scene.create(GameObjectType.CHARACTER,"Merchant")
        society.createCommunity(scene,"market-town","Market Town",player.id,CommunityCulture("Common",emptySet(),emptyList()))
        society.addMember(scene,"market-town",merchant.id,30f,"MERCHANT",Lifestyle.COMMERCIAL,0L)
        economy.openWallet(player.id,100_000L)
        economy.defineGood(EconomyGood("grain","Grain",100L))
        val market=scene.create(GameObjectType.EMPTY_PARENT,"Market")
        economy.registerMarket(scene,"market","Market",market.id,mapOf("grain" to 10),mapOf("grain" to 10),100_000L,0.1,0.5)
        val social=SocialOrganizationSystem(scene,society,economy)
        social.registerPlayer(player.id)
        social.registerInstitution("market-house")
        social.changeReputation(player.id,80,"RELIABLE_CUSTOMER")
        val before=economy.wallet(player.id).balanceMinor
        val result=social.buy(scene,player.id,"market","grain",1,"market-house",100f)
        assertTrue(result.reputationMultiplier<1.0)
        assertTrue(economy.wallet(player.id).balanceMinor<before)
        assertEquals(1,economy.inventory(player.id).quantities["grain"])
    }
}
