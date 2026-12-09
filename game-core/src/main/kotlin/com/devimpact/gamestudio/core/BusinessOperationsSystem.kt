package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable data class BusinessCompany(val id:String,val name:String,val headquartersObjectId:String,val employeeIds:List<String> = emptyList(),val active:Boolean=true) {
 init { require(id.isNotBlank() && name.isNotBlank() && headquartersObjectId.isNotBlank() && employeeIds.distinct().size==employeeIds.size) }
}
@Serializable data class BusinessEmployee(val characterId:String,val role:String,val hourlyWageMinor:Long,val workedSeconds:Double=0.0,val accruedWagesMinor:Long=0L) {
 init { require(characterId.isNotBlank() && role.isNotBlank() && hourlyWageMinor>0L && workedSeconds.isFinite() && workedSeconds>=0.0 && accruedWagesMinor>=0L) }
}
@Serializable data class BusinessStore(val id:String,val companyId:String,val name:String,val sceneObjectId:String,val marketId:String,val active:Boolean=true)
@Serializable data class BusinessFactory(val id:String,val companyId:String,val name:String,val sceneObjectId:String,val active:Boolean=true)
@Serializable data class FactoryRecipe(val id:String,val name:String,val inputs:Map<String,Int>,val outputs:Map<String,Int>,val durationSeconds:Float) {
 init { require(id.isNotBlank() && name.isNotBlank() && inputs.isNotEmpty() && outputs.isNotEmpty() && inputs.all { it.key.isNotBlank() && it.value>0 } && outputs.all { it.key.isNotBlank() && it.value>0 } && durationSeconds.isFinite() && durationSeconds>0f) }
}
@Serializable data class FactoryOrder(val id:Long,val companyId:String,val factoryId:String,val recipeId:String,val quantity:Int,val elapsedSeconds:Float=0f,val completed:Boolean=false)
@Serializable data class BusinessInventory(val companyId:String,val items:Map<String,Int> = emptyMap()) {
 init { require(companyId.isNotBlank() && items.all { it.key.isNotBlank() && it.value>0 }) }
}
@Serializable data class BusinessOperationsSnapshot(
 val companies:List<BusinessCompany> = emptyList(),val employees:List<Pair<String,BusinessEmployee>> = emptyList(),
 val stores:List<BusinessStore> = emptyList(),val factories:List<BusinessFactory> = emptyList(),
 val recipes:List<FactoryRecipe> = emptyList(),val inventories:List<BusinessInventory> = emptyList(),
 val orders:List<FactoryOrder> = emptyList(),val nextOrderId:Long=1L
) {
 init { require(companies.map { it.id }.distinct().size==companies.size && stores.map { it.id }.distinct().size==stores.size &&
 factories.map { it.id }.distinct().size==factories.size && recipes.map { it.id }.distinct().size==recipes.size &&
 inventories.map { it.companyId }.distinct().size==inventories.size && orders.map { it.id }.distinct().size==orders.size && nextOrderId>0L) }
}
data class BusinessOperationResult(val company:BusinessCompany?=null,val employee:BusinessEmployee?=null,val store:BusinessStore?=null,
 val factory:BusinessFactory?=null,val order:FactoryOrder?=null,val inventory:BusinessInventory?=null,val message:String)

/** Actual scene-backed companies, employees, stores and timed factories sharing the economy's wallets and markets. */
class BusinessOperationsSystem(initial:BusinessOperationsSnapshot=BusinessOperationsSnapshot()) {
 private val companies=linkedMapOf<String,BusinessCompany>().apply { initial.companies.forEach { put(it.id,it) } }
 private val employees=linkedMapOf<String,BusinessEmployee>().apply { initial.employees.forEach { put(it.first,it.second) } }
 private val stores=linkedMapOf<String,BusinessStore>().apply { initial.stores.forEach { put(it.id,it) } }
 private val factories=linkedMapOf<String,BusinessFactory>().apply { initial.factories.forEach { put(it.id,it) } }
 private val recipes=linkedMapOf<String,FactoryRecipe>().apply { initial.recipes.forEach { put(it.id,it) } }
 private val inventories=linkedMapOf<String,BusinessInventory>().apply { initial.inventories.forEach { put(it.companyId,it) } }
 private val orders=linkedMapOf<Long,FactoryOrder>().apply { initial.orders.forEach { put(it.id,it) } }
 private var nextOrderId=initial.nextOrderId
 fun company(id:String)=companies[id]
 fun companies()=companies.values.toList()
 fun stores()=stores.values.toList()
 fun factories()=factories.values.toList()
 fun employee(id:String)=employees[id]
 fun inventory(id:String)=inventories[id] ?: BusinessInventory(id)
 fun orders(companyId:String?=null)=orders.values.filter { companyId==null || it.companyId==companyId }

 fun registerCompany(scene:GameObjectScene,economy:EconomyMarketSystem,id:String,name:String,headquartersObjectId:String,capitalMinor:Long):BusinessCompany {
  require(id.isNotBlank() && id !in companies && capitalMinor>0L)
  require(scene.find(headquartersObjectId)?.active==true) { "Company headquarters object missing or inactive." }
  economy.openWallet(id,capitalMinor)
  return BusinessCompany(id,name,headquartersObjectId).also { companies[id]=it;inventories[id]=BusinessInventory(id) }
 }
 fun hire(scene:GameObjectScene,companyId:String,characterId:String,role:String,hourlyWageMinor:Long):BusinessOperationResult {
  val company=companies[companyId] ?: error("Company does not exist.")
  require(company.active && characterId !in employees)
  val person=scene.find(characterId) ?: error("Employee character missing.")
  require(person.active && person.type==GameObjectType.CHARACTER && person.character!=null)
  val employee=BusinessEmployee(characterId,role,hourlyWageMinor);employees[characterId]=employee
  val next=company.copy(employeeIds=company.employeeIds+characterId);companies[companyId]=next
  return BusinessOperationResult(company=next,employee=employee,message="Employee hired.")
 }
 fun fire(companyId:String,characterId:String):BusinessOperationResult {
  val company=companies[companyId] ?: error("Company does not exist.")
  require(characterId in company.employeeIds)
  val employee=employees.remove(characterId) ?: error("Employee record missing.")
  val next=company.copy(employeeIds=company.employeeIds-characterId);companies[companyId]=next
  return BusinessOperationResult(company=next,employee=employee,message="Employment ended; accrued wages remain payable.")
 }
 fun registerStore(scene:GameObjectScene,economy:EconomyMarketSystem,id:String,companyId:String,name:String,sceneObjectId:String,marketId:String,initialStock:Map<String,Int>,targetStock:Map<String,Int>,treasuryMinor:Long=0L):BusinessStore {
  require(id !in stores && companies[companyId]?.active==true)
  require(scene.find(sceneObjectId)?.active==true) { "Store scene object missing or inactive." }
  economy.registerMarket(scene,marketId,name,sceneObjectId,initialStock,targetStock,treasuryMinor)
  return BusinessStore(id,companyId,name,sceneObjectId,marketId).also { stores[id]=it }
 }
 fun registerFactory(scene:GameObjectScene,id:String,companyId:String,name:String,sceneObjectId:String):BusinessFactory {
  require(id !in factories && companies[companyId]?.active==true)
  require(scene.find(sceneObjectId)?.active==true) { "Factory scene object missing or inactive." }
  return BusinessFactory(id,companyId,name,sceneObjectId).also { factories[id]=it }
 }
 fun defineRecipe(recipe:FactoryRecipe) { require(recipe.id !in recipes);recipes[recipe.id]=recipe }
 fun procureGatheredResources(gathering:ResourceGatheringSystem,companyId:String,employeeId:String,itemId:String,quantity:Int):BusinessOperationResult {
  require(companies[companyId]?.employeeIds?.contains(employeeId)==true && itemId.isNotBlank() && quantity>0)
  val old=inventory(companyId)
  val count=Math.addExact(old.items[itemId]?:0,quantity)
  val next=old.copy(items=old.items+(itemId to count))
  gathering.removeItems(employeeId,mapOf(itemId to quantity))
  inventories[companyId]=next
  return BusinessOperationResult(employee=employees[employeeId],inventory=next,message="Resident resources transferred into company raw-material stock.")
 }
 fun removeCompanyStock(companyId:String,itemId:String,quantity:Int):BusinessInventory {
  require(companies[companyId]?.active==true && itemId.isNotBlank() && quantity>0)
  val old=inventory(companyId);val available=old.items[itemId]?:0
  require(available>=quantity) { "Company stock is insufficient." }
  val remaining=available-quantity
  val next=old.copy(items=if(remaining==0)old.items-itemId else old.items+(itemId to remaining))
  inventories[companyId]=next;return next
 }
 fun addCompanyStock(companyId:String,itemId:String,quantity:Int):BusinessInventory {
  require(companies[companyId]?.active==true && itemId.isNotBlank() && quantity>0)
  val old=inventory(companyId);val next=old.copy(items=old.items+(itemId to Math.addExact(old.items[itemId]?:0,quantity)))
  inventories[companyId]=next;return next
 }
 fun startProduction(scene:GameObjectScene,companyId:String,factoryId:String,employeeId:String,recipeId:String,quantity:Int=1,interactionRadius:Float=5f):BusinessOperationResult {
  require(quantity in 1..10000)
  val company=companies[companyId] ?: error("Company does not exist.")
  require(company.active && employeeId in company.employeeIds)
  val worker=scene.find(employeeId) ?: error("Employee missing.")
  val factory=factories[factoryId] ?: error("Factory does not exist.")
  require(factory.companyId==companyId && factory.active && worker.active)
  val site=scene.find(factory.sceneObjectId) ?: error("Factory object missing.")
  require(site.active && interactionRadius.isFinite() && interactionRadius>0f && distanceSquared(worker.transform.position,site.transform.position)<=interactionRadius*interactionRadius) { "Employee must be at the factory." }
  require(orders.values.none { it.factoryId==factoryId && !it.completed }) { "Factory is already producing." }
  val recipe=recipes[recipeId] ?: error("Factory recipe missing.")
  val stock=inventory(companyId);val inputs=recipe.inputs.mapValues { Math.multiplyExact(it.value,quantity) }
  inputs.forEach { (item,n)->require((stock.items[item]?:0)>=n) { "Factory lacks input: "+item } }
  val left=stock.items.toMutableMap()
  inputs.forEach { (item,n)->val remain=left.getValue(item)-n;if(remain==0)left.remove(item)else left[item]=remain}
  val nextStock=stock.copy(items=left);inventories[companyId]=nextStock
  val order=FactoryOrder(nextOrderId++,companyId,factoryId,recipeId,quantity);orders[order.id]=order
  return BusinessOperationResult(factory=factory,order=order,inventory=nextStock,message="Factory production started.")
 }
 fun advance(scene:GameObjectScene,deltaSeconds:Float):List<FactoryOrder> {
  require(deltaSeconds.isFinite() && deltaSeconds in 0f..60f)
  val changed=mutableListOf<FactoryOrder>()
  orders.values.filter { !it.completed }.toList().forEach { order ->
   val factory=factories[order.factoryId] ?: return@forEach
   val obj=scene.find(factory.sceneObjectId)
   if(!factory.active || obj==null || !obj.active)return@forEach
   val recipe=recipes.getValue(order.recipeId);val elapsed=(order.elapsedSeconds+deltaSeconds).coerceAtMost(recipe.durationSeconds)
   val next=order.copy(elapsedSeconds=elapsed,completed=elapsed>=recipe.durationSeconds);orders[order.id]=next;changed+=next
   if(next.completed) {
    val old=inventory(order.companyId);val merged=old.items.toMutableMap()
    recipe.outputs.forEach { (item,n)->merged[item]=Math.addExact(merged[item]?:0,Math.multiplyExact(n,order.quantity))}
    inventories[order.companyId]=old.copy(items=merged)
   }
  }
  return changed
 }
 fun supplyStore(economy:EconomyMarketSystem,factoryId:String,storeId:String,itemId:String,quantity:Int):BusinessOperationResult {
  require(quantity>0)
  val factory=factories[factoryId] ?: error("Factory missing.")
  val store=stores[storeId] ?: error("Store missing.")
  require(factory.companyId==store.companyId)
  val old=inventory(factory.companyId);require((old.items[itemId]?:0)>=quantity) { "Factory stock is insufficient." }
  val left=old.items.toMutableMap();val remain=left.getValue(itemId)-quantity
  if(remain==0)left.remove(itemId)else left[itemId]=remain
  economy.deliverStock(store.marketId,itemId,quantity)
  val next=old.copy(items=left);inventories[factory.companyId]=next
  return BusinessOperationResult(store=store,inventory=next,message="Factory output delivered to store.")
 }
 fun settleStoreRevenue(economy:EconomyMarketSystem,storeId:String,amountMinor:Long):BusinessOperationResult {
  val store=stores[storeId] ?: error("Store missing.")
  economy.collectMarketRevenue(store.marketId,store.companyId,amountMinor)
  return BusinessOperationResult(store=store,message="Store revenue transferred to company account.")
 }
 fun accrueWork(employeeId:String,seconds:Double):BusinessEmployee {
  require(seconds.isFinite() && seconds>0.0)
  val old=employees[employeeId] ?: error("Employee missing.")
  val earned=(old.hourlyWageMinor.toDouble()*seconds/3600.0).toLong()
  return old.copy(workedSeconds=old.workedSeconds+seconds,accruedWagesMinor=Math.addExact(old.accruedWagesMinor,earned)).also { employees[employeeId]=it }
 }
 fun payAccruedWages(economy:EconomyMarketSystem,companyId:String,employeeId:String):BusinessOperationResult {
  require(companies[companyId]?.employeeIds?.contains(employeeId)==true)
  val old=employees[employeeId] ?: error("Employee missing.")
  require(old.accruedWagesMinor>0L)
  economy.transfer(companyId,employeeId,old.accruedWagesMinor)
  val next=old.copy(accruedWagesMinor=0L);employees[employeeId]=next
  return BusinessOperationResult(employee=next,message="Accrued wages paid.")
 }
 fun snapshot()=BusinessOperationsSnapshot(companies.values.toList(),employees.entries.map { it.key to it.value },stores.values.toList(),factories.values.toList(),recipes.values.toList(),inventories.values.toList(),orders.values.toList(),nextOrderId)
 private fun distanceSquared(a:Float3,b:Float3):Float { val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return x*x+y*y+z*z }
}
