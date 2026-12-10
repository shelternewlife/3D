package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.max

@Serializable
enum class ExtractableKind { METAL_ORE, STONE, GEM, INDUSTRIAL_MINERAL }

@Serializable
data class MineralDeposit(val materialId:String,val kind:ExtractableKind,val remainingUnits:Double,
    val grade:Float=1f,val hardness:Float=1f) {
    init { require(materialId.isNotBlank() && remainingUnits.isFinite() && remainingUnits>=0.0 &&
        grade.isFinite() && grade in 0f..1f && hardness.isFinite() && hardness>0f) }
}

@Serializable
data class MineSite(val id:String,val sceneObjectId:String,val name:String,val depthMetres:Float,
    val deposits:List<MineralDeposit>,val excavationMetres:Float=0f,val active:Boolean=true) {
    init { require(id.isNotBlank() && sceneObjectId.isNotBlank() && name.isNotBlank() &&
        depthMetres.isFinite() && depthMetres>=0f && excavationMetres.isFinite() && excavationMetres>=0f) }
}

@Serializable
data class IndustrialMaterial(val id:String,val name:String,val kind:ExtractableKind,
    val unitMassKg:Float,val baseValue:Double=1.0) {
    init { require(id.isNotBlank() && name.isNotBlank() && unitMassKg.isFinite() && unitMassKg>0f &&
        baseValue.isFinite() && baseValue>=0.0) }
}

@Serializable
data class IndustrialRecipe(val id:String,val name:String,val inputs:Map<String,Int>,
    val outputs:Map<String,Int>,val cycleSeconds:Float,val energyKwh:Float=0f) {
    init { require(id.isNotBlank() && name.isNotBlank() && inputs.isNotEmpty() && outputs.isNotEmpty() &&
        inputs.values.all{it>0} && outputs.values.all{it>0} &&
        cycleSeconds.isFinite() && cycleSeconds>0f && energyKwh.isFinite() && energyKwh>=0f) }
}

@Serializable
data class FactoryLine(val id:String,val sceneObjectId:String,val factoryId:String,val recipeId:String,
    val enabled:Boolean=true,val elapsedSeconds:Float=0f,val efficiency:Float=1f,val powerAvailable:Boolean=true) {
    init { require(id.isNotBlank() && sceneObjectId.isNotBlank() && factoryId.isNotBlank() &&
        recipeId.isNotBlank() && elapsedSeconds.isFinite() && elapsedSeconds>=0f &&
        efficiency.isFinite() && efficiency in 0.1f..3f) }
}

@Serializable
data class IndustrialFactory(val id:String,val sceneObjectId:String,val name:String,
    val warehouseId:String,val powerCapacityKwh:Float=1000f,val enabled:Boolean=true,val powerStoredKwh:Float=powerCapacityKwh) {
    init { require(id.isNotBlank() && sceneObjectId.isNotBlank() && name.isNotBlank() &&
        warehouseId.isNotBlank() && powerCapacityKwh.isFinite() && powerCapacityKwh>=0f && powerStoredKwh.isFinite() && powerStoredKwh in 0f..powerCapacityKwh) }
}

@Serializable
data class IndustrialWarehouse(val id:String,val sceneObjectId:String,val name:String,
    val capacityKg:Float,val stock:Map<String,Int> = emptyMap(),val cashBalance:Double=0.0,val reorderPoints:Map<String,Int> = emptyMap()) {
    init { require(id.isNotBlank() && sceneObjectId.isNotBlank() && name.isNotBlank() &&
        capacityKg.isFinite() && capacityKg>0f && stock.keys.all{it.isNotBlank()} && stock.values.all{it>=0} && cashBalance.isFinite() && cashBalance>=0.0 && reorderPoints.keys.all{it.isNotBlank()} && reorderPoints.values.all{it>=0}) }
}

@Serializable
enum class FreightStatus { PREPARED, IN_TRANSIT, ARRIVED, DELIVERED, CANCELLED }

@Serializable
data class FreightShipment(val id:String,val vehicleId:String,val sourceWarehouseId:String,
    val destinationWarehouseId:String,val cargo:Map<String,Int>,val totalMassKg:Float,
    val status:FreightStatus=FreightStatus.PREPARED) {
    init { require(id.isNotBlank() && vehicleId.isNotBlank() && sourceWarehouseId.isNotBlank() &&
        destinationWarehouseId.isNotBlank() && sourceWarehouseId!=destinationWarehouseId &&
        cargo.isNotEmpty() && cargo.values.all{it>0} && totalMassKg.isFinite() && totalMassKg>0f) }
}

@Serializable
data class SupplyOrder(val id:String,val materialId:String,val quantity:Int,val destinationWarehouseId:String,
    val fulfilledQuantity:Int=0) {
    init { require(id.isNotBlank() && materialId.isNotBlank() && quantity>0 &&
        destinationWarehouseId.isNotBlank() && fulfilledQuantity in 0..quantity) }
}

@Serializable
data class MiningIndustrySnapshot(
    val materials:List<IndustrialMaterial> = emptyList(),
    val mines:List<MineSite> = emptyList(),
    val factories:List<IndustrialFactory> = emptyList(),
    val recipes:List<IndustrialRecipe> = emptyList(),
    val lines:List<FactoryLine> = emptyList(),
    val warehouses:List<IndustrialWarehouse> = emptyList(),
    val shipments:List<FreightShipment> = emptyList(),
    val orders:List<SupplyOrder> = emptyList(),
    val extractedTotals:Map<String,Double> = emptyMap(),
    val producedTotals:Map<String,Long> = emptyMap(),
    val consumedTotals:Map<String,Long> = emptyMap(),
    val prospectingReports:List<ProspectingReport> = emptyList()
) {
    init {
        require(materials.map{it.id}.distinct().size==materials.size)
        require(mines.map{it.id}.distinct().size==mines.size)
        require(factories.map{it.id}.distinct().size==factories.size)
        require(lines.map{it.id}.distinct().size==lines.size)
        require(warehouses.map{it.id}.distinct().size==warehouses.size)
        require(shipments.map{it.id}.distinct().size==shipments.size)
        require(orders.map{it.id}.distinct().size==orders.size)
        require(prospectingReports.map{it.surveyId}.distinct().size==prospectingReports.size)
    }
}

data class MiningReport(val mineId:String,val materialId:String,val units:Double,val wasteUnits:Double,
    val remainingUnits:Double,val depthMetres:Float)

@Serializable
data class ProspectingReport(val surveyId:String,val mineId:String,val surveyedHours:Float,
    val estimatedReserveUnits:Double,val averageGrade:Float,val confidence:Float) {
    init { require(surveyId.isNotBlank() && mineId.isNotBlank() && surveyedHours.isFinite() && surveyedHours>0f &&
        estimatedReserveUnits.isFinite() && estimatedReserveUnits>=0.0 && averageGrade.isFinite() && averageGrade in 0f..1f &&
        confidence.isFinite() && confidence in 0f..1f) }
}

data class CommercialInventoryReport(val warehouseId:String,val materialId:String,val quantity:Int,
    val totalValue:Double,val transactionType:String,val remainingCash:Double)

data class FactoryProductionReport(val lineId:String,val cycles:Int,val consumed:Map<String,Int>,
    val produced:Map<String,Int>,val energyUsedKwh:Float)

data class SupplyChainReport(val orderId:String,val requested:Int,val fulfilled:Int,val outstanding:Int)

/**
 * Persistent resource-to-market simulation. Mining consumes finite deposits; processing and
 * factory lines transform warehouse stock; shipments physically follow scene vehicles.
 */
class MiningIndustrySystem(initial:MiningIndustrySnapshot=MiningIndustrySnapshot()) {
    private val materials=linkedMapOf<String,IndustrialMaterial>().apply{initial.materials.forEach{put(it.id,it)}}
    private val mines=linkedMapOf<String,MineSite>().apply{initial.mines.forEach{put(it.id,it)}}
    private val factories=linkedMapOf<String,IndustrialFactory>().apply{initial.factories.forEach{put(it.id,it)}}
    private val recipes=linkedMapOf<String,IndustrialRecipe>().apply{initial.recipes.forEach{put(it.id,it)}}
    private val lines=linkedMapOf<String,FactoryLine>().apply{initial.lines.forEach{put(it.id,it)}}
    private val warehouses=linkedMapOf<String,IndustrialWarehouse>().apply{initial.warehouses.forEach{put(it.id,it)}}
    private val shipments=linkedMapOf<String,FreightShipment>().apply{initial.shipments.forEach{put(it.id,it)}}
    private val orders=linkedMapOf<String,SupplyOrder>().apply{initial.orders.forEach{put(it.id,it)}}
    private val extracted=initial.extractedTotals.toMutableMap()
    private val produced=initial.producedTotals.toMutableMap()
    private val consumed=initial.consumedTotals.toMutableMap()
    private val prospectingReports=linkedMapOf<String,ProspectingReport>().apply{initial.prospectingReports.forEach{put(it.surveyId,it)}}

    fun material(id:String)=materials[id]
    fun mine(id:String)=mines[id]
    fun factory(id:String)=factories[id]
    fun warehouse(id:String)=warehouses[id]
    fun shipment(id:String)=shipments[id]
    fun order(id:String)=orders[id]
    fun stock(warehouseId:String,materialId:String)=warehouses[warehouseId]?.stock?.get(materialId)?:0

    fun defineMaterial(material:IndustrialMaterial) {
        require(material.id !in materials){"Material already defined."}
        materials[material.id]=material
    }
    fun defineRecipe(recipe:IndustrialRecipe) {
        require(recipe.id !in recipes){"Recipe already defined."}
        require((recipe.inputs.keys+recipe.outputs.keys).all{it in materials}){"Recipe references an undefined material."}
        recipes[recipe.id]=recipe
    }

    fun registerStandardIndustry() {
        listOf(
            IndustrialMaterial("iron_ore","Iron ore",ExtractableKind.METAL_ORE,1.8f,3.0),
            IndustrialMaterial("copper_ore","Copper ore",ExtractableKind.METAL_ORE,1.6f,4.0),
            IndustrialMaterial("limestone","Limestone",ExtractableKind.STONE,2.2f,1.2),
            IndustrialMaterial("granite","Granite",ExtractableKind.STONE,2.7f,1.8),
            IndustrialMaterial("iron_ingot","Iron ingot",ExtractableKind.METAL_ORE,1.0f,8.0),
            IndustrialMaterial("copper_ingot","Copper ingot",ExtractableKind.METAL_ORE,1.0f,12.0),
            IndustrialMaterial("aggregate","Crushed aggregate",ExtractableKind.STONE,1.5f,2.2),
            IndustrialMaterial("steel_beam","Steel beam",ExtractableKind.INDUSTRIAL_MINERAL,12f,45.0),
            IndustrialMaterial("copper_wire","Copper wire",ExtractableKind.INDUSTRIAL_MINERAL,0.2f,18.0)
        ).forEach{if(it.id !in materials)materials[it.id]=it}
        listOf(
            IndustrialRecipe("smelt_iron","Iron smelting",mapOf("iron_ore" to 3),mapOf("iron_ingot" to 2),18f,12f),
            IndustrialRecipe("smelt_copper","Copper smelting",mapOf("copper_ore" to 3),mapOf("copper_ingot" to 2),20f,14f),
            IndustrialRecipe("crush_stone","Stone crushing",mapOf("limestone" to 4),mapOf("aggregate" to 3),10f,4f),
            IndustrialRecipe("roll_steel","Steel beam rolling",mapOf("iron_ingot" to 4),mapOf("steel_beam" to 2),24f,16f),
            IndustrialRecipe("draw_wire","Copper wire drawing",mapOf("copper_ingot" to 2),mapOf("copper_wire" to 8),15f,8f)
        ).forEach{if(it.id !in recipes)recipes[it.id]=it}
    }

    fun createMine(scene:GameObjectScene,id:String,name:String,position:Float3,depthMetres:Float,
        deposits:List<MineralDeposit>):MineSite {
        require(id.isNotBlank() && id !in mines && deposits.isNotEmpty())
        require(deposits.all{it.materialId in materials})
        val obj=scene.create(GameObjectType.CUBE,"Mine: $name")
        obj.transform=ObjectTransform(position=position,scale=Float3(5f,2.2f,5f))
        obj.material=MaterialComponent(Float3(0.35f,0.29f,0.22f),0.25f,0.8f)
        obj.collider=ColliderComponent(ColliderShape.BOX)
        return MineSite(id,obj.id,name,depthMetres,deposits.toList()).also{mines[id]=it}
    }

    /** Geological prospecting records an estimate and confidence without consuming the deposit. */
    fun prospect(mineId:String,surveyId:String,surveyHours:Float):ProspectingReport {
        require(surveyId.isNotBlank() && surveyId !in prospectingReports && surveyHours.isFinite() && surveyHours>0f)
        val mine=mines[mineId]?:error("Mine does not exist.")
        require(mine.active){"Mine is closed."}
        val confidence=(1.0-kotlin.math.exp(-surveyHours.toDouble()/8.0)).toFloat().coerceIn(0f,0.99f)
        val reserve=mine.deposits.sumOf{it.remainingUnits}*confidence
        val grade=if(mine.deposits.isEmpty())0f else mine.deposits.map{it.grade}.average().toFloat()
        return ProspectingReport(surveyId,mineId,surveyHours,reserve,grade,confidence)
            .also{prospectingReports[surveyId]=it}
    }

    /** Digging consumes work and advances the mine's measured excavation depth. */
    fun excavate(mineId:String,workHours:Float,excavatorPower:Float=1f):MineSite {
        require(workHours.isFinite() && workHours>0f && excavatorPower.isFinite() && excavatorPower>0f)
        val mine=mines[mineId]?:error("Mine does not exist.")
        require(mine.active){"Mine is closed."}
        val advance=workHours*excavatorPower*0.8f
        return mine.copy(excavationMetres=(mine.excavationMetres+advance).coerceAtMost(mine.depthMetres+500f))
            .also{mines[mineId]=it}
    }

    /** Drill/blast extraction is bounded by deposit reserve, grade, hardness and excavated depth. */
    fun extract(mineId:String,materialId:String,requestedUnits:Double,excavationWorkHours:Float=0f,
        equipmentPower:Float=1f,recoveryRate:Float=0.82f):MiningReport {
        require(requestedUnits.isFinite() && requestedUnits>0.0 && excavationWorkHours.isFinite() &&
            excavationWorkHours>=0f && equipmentPower.isFinite() && equipmentPower>0f &&
            recoveryRate.isFinite() && recoveryRate in 0.05f..1f)
        if(excavationWorkHours>0f)excavate(mineId,excavationWorkHours,equipmentPower)
        val mine=mines[mineId]?:error("Mine does not exist.")
        require(mine.active && mine.excavationMetres>=mine.depthMetres){"Excavate to the deposit depth before extraction."}
        val index=mine.deposits.indexOfFirst{it.materialId==materialId}
        require(index>=0){"This deposit is not present in the mine."}
        val deposit=mine.deposits[index]
        val recoverable=minOf(requestedUnits,deposit.remainingUnits,recoveryRate*equipmentPower*deposit.grade/deposit.hardness*100.0).toLong().toDouble()
        require(recoverable>0.0){"Deposit is exhausted or has no recoverable grade."}
        val remaining=deposit.remainingUnits-recoverable
        val updated=mine.copy(deposits=mine.deposits.toMutableList().also{it[index]=deposit.copy(remainingUnits=remaining)})
        mines[mineId]=updated
        extracted[materialId]=(extracted[materialId]?:0.0)+recoverable
        return MiningReport(mineId,materialId,recoverable,recoverable*(1.0/recoveryRate-1.0),remaining,mine.excavationMetres)
    }

    fun extractToWarehouse(mineId:String,warehouseId:String,materialId:String,requestedUnits:Int,
        excavationWorkHours:Float=0f,equipmentPower:Float=1f):Pair<MiningReport,IndustrialWarehouse> {
        require(requestedUnits>0)
        val warehouse=warehouses[warehouseId]?:error("Warehouse does not exist.")
        val material=materials[materialId]?:error("Material does not exist.")
        require(totalMass(warehouse.stock)+material.unitMassKg*requestedUnits<=warehouse.capacityKg+0.001f) {
            "Warehouse has insufficient capacity for the requested extraction."
        }
        val report=extract(mineId,materialId,requestedUnits.toDouble(),excavationWorkHours,equipmentPower,1f)
        val received=receive(warehouseId,materialId,report.units.toInt())
        return report to received
    }

    fun createWarehouse(scene:GameObjectScene,id:String,name:String,position:Float3,capacityKg:Float):IndustrialWarehouse {
        require(id.isNotBlank() && id !in warehouses)
        val obj=scene.create(GameObjectType.CUBE,"Warehouse: $name")
        obj.transform=ObjectTransform(position=position,scale=Float3(4f,3f,4f))
        obj.material=MaterialComponent(Float3(0.28f,0.42f,0.52f),0.15f,0.65f)
        obj.collider=ColliderComponent(ColliderShape.BOX)
        return IndustrialWarehouse(id,obj.id,name,capacityKg).also{warehouses[id]=it}
    }

    fun fundWarehouse(warehouseId:String,amount:Double):IndustrialWarehouse {
        require(amount.isFinite() && amount>0.0)
        val warehouse=warehouses[warehouseId]?:error("Warehouse does not exist.")
        return warehouse.copy(cashBalance=warehouse.cashBalance+amount).also{warehouses[warehouseId]=it}
    }

    fun setReorderPoint(warehouseId:String,materialId:String,minimumQuantity:Int):IndustrialWarehouse {
        require(materialId in materials && minimumQuantity>=0)
        val warehouse=warehouses[warehouseId]?:error("Warehouse does not exist.")
        return warehouse.copy(reorderPoints=warehouse.reorderPoints+(materialId to minimumQuantity))
            .also{warehouses[warehouseId]=it}
    }

    fun inventoryAlerts(warehouseId:String):Map<String,Int> {
        val warehouse=warehouses[warehouseId]?:error("Warehouse does not exist.")
        return warehouse.reorderPoints.mapNotNull{(id,minimum)->
            val shortage=minimum-(warehouse.stock[id]?:0)
            if(shortage>0)id to shortage else null
        }.toMap()
    }

    fun sellStock(warehouseId:String,materialId:String,quantity:Int,unitPrice:Double):CommercialInventoryReport {
        require(quantity>0 && unitPrice.isFinite() && unitPrice>=0.0)
        val warehouse=warehouses[warehouseId]?:error("Warehouse does not exist.")
        val current=warehouse.stock[materialId]?:0
        require(current>=quantity){"Insufficient commercial stock."}
        val value=quantity*unitPrice
        val left=current-quantity
        val next=warehouse.copy(stock=if(left==0)warehouse.stock-materialId else warehouse.stock+(materialId to left),
            cashBalance=warehouse.cashBalance+value)
        warehouses[warehouseId]=next
        return CommercialInventoryReport(warehouseId,materialId,quantity,value,"SALE",next.cashBalance)
    }

    fun purchaseStock(warehouseId:String,materialId:String,quantity:Int,unitPrice:Double):CommercialInventoryReport {
        require(quantity>0 && unitPrice.isFinite() && unitPrice>=0.0 && materialId in materials)
        val warehouse=warehouses[warehouseId]?:error("Warehouse does not exist.")
        val cost=quantity*unitPrice
        require(warehouse.cashBalance+0.000001>=cost){"Insufficient commercial funds."}
        val nextStock=warehouse.stock+(materialId to Math.addExact(warehouse.stock[materialId]?:0,quantity))
        require(totalMass(nextStock)<=warehouse.capacityKg+0.001f){"Purchased stock exceeds warehouse capacity."}
        val next=warehouse.copy(stock=nextStock,cashBalance=(warehouse.cashBalance-cost).coerceAtLeast(0.0))
        warehouses[warehouseId]=next
        return CommercialInventoryReport(warehouseId,materialId,quantity,cost,"PURCHASE",next.cashBalance)
    }

    fun receive(warehouseId:String,materialId:String,quantity:Int):IndustrialWarehouse {
        require(quantity>0 && materialId in materials)
        val warehouse=warehouses[warehouseId]?:error("Warehouse does not exist.")
        val nextStock=warehouse.stock+(materialId to Math.addExact(warehouse.stock[materialId]?:0,quantity))
        require(totalMass(nextStock)<=warehouse.capacityKg+0.001f){"Warehouse capacity exceeded."}
        return warehouse.copy(stock=nextStock).also{warehouses[warehouseId]=it}
    }

    fun withdraw(warehouseId:String,materialId:String,quantity:Int):IndustrialWarehouse {
        require(quantity>0)
        val warehouse=warehouses[warehouseId]?:error("Warehouse does not exist.")
        val current=warehouse.stock[materialId]?:0
        require(current>=quantity){"Insufficient warehouse stock."}
        val left=current-quantity
        return warehouse.copy(stock=if(left==0)warehouse.stock-materialId else warehouse.stock+(materialId to left))
            .also{warehouses[warehouseId]=it}
    }

    /** Ore beneficiation: consumes raw ore and credits refined material with a real recovery yield. */
    fun processOre(warehouseId:String,oreId:String,refinedId:String,oreUnits:Int,
        yieldPerOre:Float=0.72f):Int {
        require(oreUnits>0 && yieldPerOre.isFinite() && yieldPerOre in 0.05f..1f)
        require(oreId in materials && refinedId in materials)
        val output=(oreUnits*yieldPerOre).toInt()
        require(output>0)
        val warehouse=warehouses[warehouseId]?:error("Warehouse does not exist.")
        require((warehouse.stock[oreId]?:0)>=oreUnits){"Not enough raw ore."}
        val next=warehouse.stock.toMutableMap()
        val left=next.getValue(oreId)-oreUnits
        if(left==0)next.remove(oreId) else next[oreId]=left
        next[refinedId]=Math.addExact(next[refinedId]?:0,output)
        require(totalMass(next)<=warehouse.capacityKg+0.001f){"Processing output exceeds warehouse capacity."}
        warehouses[warehouseId]=warehouse.copy(stock=next)
        consumed[oreId]=(consumed[oreId]?:0L)+oreUnits
        produced[refinedId]=(produced[refinedId]?:0L)+output
        return output
    }

    fun createFactory(scene:GameObjectScene,id:String,name:String,position:Float3,warehouseId:String,
        powerCapacityKwh:Float=1000f):IndustrialFactory {
        require(id.isNotBlank() && id !in factories && warehouseId in warehouses)
        val obj=scene.create(GameObjectType.CUBE,"Factory: $name")
        obj.transform=ObjectTransform(position=position,scale=Float3(6f,3.5f,6f))
        obj.material=MaterialComponent(Float3(0.38f,0.43f,0.48f),0.45f,0.55f)
        obj.collider=ColliderComponent(ColliderShape.BOX)
        return IndustrialFactory(id,obj.id,name,warehouseId,powerCapacityKwh).also{factories[id]=it}
    }

    fun chargeFactory(factoryId:String,energyKwh:Float):IndustrialFactory {
        require(energyKwh.isFinite() && energyKwh>0f)
        val factory=factories[factoryId]?:error("Factory does not exist.")
        return factory.copy(powerStoredKwh=(factory.powerStoredKwh+energyKwh).coerceAtMost(factory.powerCapacityKwh))
            .also{factories[factoryId]=it}
    }

    fun addProductionLine(scene:GameObjectScene,id:String,factoryId:String,recipeId:String,
        position:Float3,efficiency:Float=1f):FactoryLine {
        require(id.isNotBlank() && id !in lines && factoryId in factories && recipeId in recipes)
        val obj=scene.create(GameObjectType.CYLINDER,"Production machine: $id")
        obj.transform=ObjectTransform(position=position,scale=Float3(1.4f,1.8f,1.4f))
        obj.material=MaterialComponent(Float3(0.62f,0.52f,0.25f),0.65f,0.35f)
        obj.collider=ColliderComponent(ColliderShape.BOX)
        return FactoryLine(id,obj.id,factoryId,recipeId,efficiency=efficiency).also{lines[id]=it}
    }

    fun setLineEnabled(lineId:String,enabled:Boolean):FactoryLine {
        val line=lines[lineId]?:error("Production line does not exist.")
        return line.copy(enabled=enabled).also{lines[lineId]=it}
    }

    fun produceOnce(lineId:String):FactoryProductionReport {
        val line=lines[lineId]?:error("Production line does not exist.")
        require(line.enabled && line.powerAvailable){"Production line is stopped or unpowered."}
        val factory=factories[line.factoryId]?:error("Factory does not exist.")
        require(factory.enabled){"Factory is disabled."}
        val recipe=recipes[line.recipeId]?:error("Recipe does not exist.")
        require(factory.powerStoredKwh+0.0001f>=recipe.energyKwh){"Factory has insufficient stored energy."}
        val warehouse=warehouses[factory.warehouseId]?:error("Factory warehouse is missing.")
        recipe.inputs.forEach{(id,qty)->require((warehouse.stock[id]?:0)>=qty){"Missing input: $id"}}
        val next=warehouse.stock.toMutableMap()
        recipe.inputs.forEach{(id,qty)->val left=next.getValue(id)-qty;if(left==0)next.remove(id) else next[id]=left}
        recipe.outputs.forEach{(id,qty)->next[id]=Math.addExact(next[id]?:0,qty)}
        require(totalMass(next)<=warehouse.capacityKg+0.001f){"Finished goods exceed warehouse capacity."}
        warehouses[warehouse.id]=warehouse.copy(stock=next)
        factories[factory.id]=factory.copy(powerStoredKwh=(factory.powerStoredKwh-recipe.energyKwh).coerceAtLeast(0f))
        recipe.inputs.forEach{(id,q)->consumed[id]=(consumed[id]?:0L)+q}
        recipe.outputs.forEach{(id,q)->produced[id]=(produced[id]?:0L)+q}
        return FactoryProductionReport(lineId,1,recipe.inputs,recipe.outputs,recipe.energyKwh)
    }

    /** Fixed-step production: each completed cycle atomically consumes inputs and stores outputs. */
    fun advance(deltaSeconds:Float):List<FactoryProductionReport> {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..1f)
        val reports=mutableListOf<FactoryProductionReport>()
        lines.values.toList().forEach{line->
            if(!line.enabled || !line.powerAvailable)return@forEach
            val factory=factories[line.factoryId]?:return@forEach
            if(!factory.enabled)return@forEach
            val recipe=recipes[line.recipeId]?:return@forEach
            val nextElapsed=line.elapsedSeconds+deltaSeconds*line.efficiency
            var current=line.copy(elapsedSeconds=nextElapsed)
            var cycles=0
            while(current.elapsedSeconds+0.0001f>=recipe.cycleSeconds && cycles<10) {
                try { produceOnce(line.id);current=current.copy(elapsedSeconds=current.elapsedSeconds-recipe.cycleSeconds);cycles++ }
                catch(_:IllegalArgumentException) { current=current.copy(elapsedSeconds=recipe.cycleSeconds);break }
                catch(_:IllegalStateException) { current=current.copy(elapsedSeconds=recipe.cycleSeconds);break }
            }
            lines[line.id]=current
            if(cycles>0)reports+=FactoryProductionReport(line.id,cycles,
                recipe.inputs.mapValues{it.value*cycles},recipe.outputs.mapValues{it.value*cycles},recipe.energyKwh*cycles)
        }
        return reports
    }

    fun createSupplyOrder(id:String,materialId:String,quantity:Int,destinationWarehouseId:String):SupplyOrder {
        require(id.isNotBlank() && id !in orders && materialId in materials && quantity>0 && destinationWarehouseId in warehouses)
        return SupplyOrder(id,materialId,quantity,destinationWarehouseId).also{orders[id]=it}
    }

    /** Dispatch stock from one warehouse to another using a real scene vehicle and cargo capacity. */
    fun dispatchShipment(scene:GameObjectScene,id:String,vehicleId:String,sourceWarehouseId:String,
        destinationWarehouseId:String,cargo:Map<String,Int>):FreightShipment {
        require(id.isNotBlank() && id !in shipments && sourceWarehouseId!=destinationWarehouseId &&
            cargo.isNotEmpty() && cargo.values.all{it>0})
        val vehicle=scene.find(vehicleId)?:error("Freight vehicle does not exist.")
        val source=warehouses[sourceWarehouseId]?:error("Source warehouse does not exist.")
        val destination=warehouses[destinationWarehouseId]?:error("Destination warehouse does not exist.")
        require(vehicle.active && vehicle.vehicle!=null){"A working vehicle is required for freight."}
        require(distance(vehicle.transform.position,scene.find(source.sceneObjectId)?.transform?.position
            ?:error("Source warehouse object is missing."))<=8f){"Vehicle must be at the source warehouse."}
        cargo.forEach{(material,qty)->require(material in materials && (source.stock[material]?:0)>=qty){"Insufficient cargo: $material"}}
        val mass=cargo.entries.sumOf{(id,q)->materials.getValue(id).unitMassKg.toDouble()*q}.toFloat()
        require(mass<=VehicleTransportLogisticsSystem.cargoCapacityKg(vehicle.vehicle!!.kind)){"Vehicle payload capacity exceeded."}
        val sourceNext=source.stock.toMutableMap()
        cargo.forEach{(id,q)->val left=sourceNext.getValue(id)-q;if(left==0)sourceNext.remove(id) else sourceNext[id]=left}
        warehouses[sourceWarehouseId]=source.copy(stock=sourceNext)
        return FreightShipment(id,vehicleId,sourceWarehouseId,destinationWarehouseId,cargo.toMap(),mass,FreightStatus.IN_TRANSIT)
            .also{shipments[id]=it}
    }

    /** Shipment is credited only when its vehicle reaches the destination warehouse. */
    fun advanceShipments(scene:GameObjectScene):List<FreightShipment> {
        val arrived=mutableListOf<FreightShipment>()
        shipments.values.filter{it.status==FreightStatus.IN_TRANSIT}.toList().forEach{shipment->
            val vehicle=scene.find(shipment.vehicleId)?:return@forEach
            val destination=warehouses[shipment.destinationWarehouseId]?:return@forEach
            val target=scene.find(destination.sceneObjectId)?.transform?.position?:return@forEach
            if(vehicle.active && distance(vehicle.transform.position,target)<=10f) {
                val stock=destination.stock.toMutableMap()
                shipment.cargo.forEach{(id,q)->stock[id]=Math.addExact(stock[id]?:0,q)}
                require(totalMass(stock)<=destination.capacityKg+0.001f){"Destination warehouse capacity exceeded."}
                warehouses[destination.id]=destination.copy(stock=stock)
                val delivered=shipment.copy(status=FreightStatus.DELIVERED)
                shipments[shipment.id]=delivered
                arrived+=delivered
                shipment.cargo.forEach{(id,q)->orders.values.filter{it.materialId==id && it.destinationWarehouseId==destination.id && it.fulfilledQuantity<it.quantity}
                    .forEach{order->
                        val amount=minOf(q,order.quantity-order.fulfilledQuantity)
                        orders[order.id]=order.copy(fulfilledQuantity=order.fulfilledQuantity+amount)
                    }}
            }
        }
        return arrived
    }

    fun supplyReport(orderId:String):SupplyChainReport {
        val order=orders[orderId]?:error("Supply order does not exist.")
        return SupplyChainReport(order.id,order.quantity,order.fulfilledQuantity,order.quantity-order.fulfilledQuantity)
    }

    fun snapshot()=MiningIndustrySnapshot(materials.values.toList(),mines.values.toList(),factories.values.toList(),
        recipes.values.toList(),lines.values.toList(),warehouses.values.toList(),shipments.values.toList(),
        orders.values.toList(),extracted.toMap(),produced.toMap(),consumed.toMap(),prospectingReports.values.toList())

    private fun totalMass(stock:Map<String,Int>):Float=stock.entries.sumOf{(id,q)->
        (materials[id]?:error("Unknown material in stock: $id")).unitMassKg.toDouble()*q
    }.toFloat()

    private fun distance(a:Float3,b:Float3):Float {
        val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z
        return kotlin.math.sqrt(x*x+y*y+z*z)
    }
}
