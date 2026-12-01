package com.allen.pulse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.allen.pulse.data.*
import com.allen.pulse.engine.GestureInputs
import com.allen.pulse.platform.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import javax.inject.Inject

@HiltViewModel class PulseViewModel @Inject constructor(val runtime: PulseRuntime,
    private val dao: PulseDao,private val db: PulseDatabase,val preferences: PreferencesStore): ViewModel() {
    val profiles=dao.profiles().stateIn(viewModelScope,SharingStarted.WhileSubscribed(5000),emptyList())
    val gestures=dao.gestures().stateIn(viewModelScope,SharingStarted.WhileSubscribed(5000),emptyList())
    val macros=dao.macros().stateIn(viewModelScope,SharingStarted.WhileSubscribed(5000),emptyList())
    private fun work(block: suspend ()->Unit) { viewModelScope.launch { try { block() }
        catch(e: CancellationException) { throw e } catch(_: Exception) { runtime.report("Could not save. Check for a conflicting gesture or invalid file.") } } }
    fun save(p: Profile) = work { if(p.id==0L) { val id=dao.insert(p); preferences.active(id) } else dao.update(p) }
    fun activate(p: Profile) = work { preferences.active(p.id); preferences.bool("automatic",false) }
    suspend fun record(p: Profile) {
        if(!p.enabled) dao.update(p.copy(enabled=true))
        preferences.active(p.id); preferences.bool("automatic",false)
        runtime.state.first { it.profile?.id==p.id }; runtime.startRecording()
    }
    fun delete(p: Profile) = work { dao.delete(p) }
    fun duplicate(p: Profile) = work { db.withTransaction {
        val id=dao.insert(p.copy(id=0,name=(p.name+" copy").take(80),address=""))
        gestures.value.filter { it.profileId==p.id }.forEach { dao.insert(it.copy(id=0,profileId=id)) }
    } }
    fun save(g: Gesture) = work { if(g.id==0L) dao.insert(g) else dao.update(g) }
    fun saveMapping(g: Gesture, onSaved: () -> Unit) = work {
        val profile=dao.profiles().first().first { it.id==g.profileId }
        db.withTransaction {
            if(g.id==0L) dao.insert(g) else dao.update(g)
            if(!profile.enabled) dao.update(profile.copy(enabled=true))
        }
        preferences.active(g.profileId)
        preferences.bool("automatic",false)
        preferences.bool("enabled",true)
        runtime.report("Gesture saved. Controller enabled.")
        onSaved()
    }
    fun delete(g: Gesture) = work { dao.delete(g) }
    fun reorder(g: Gesture,other: Gesture) = work { db.withTransaction {
        val sorted=gestures.value.filter { it.profileId==g.profileId }.toMutableList()
        val a=sorted.indexOfFirst { it.id==g.id }; val b=sorted.indexOfFirst { it.id==other.id }
        if(a>=0 && b>=0) { java.util.Collections.swap(sorted,a,b); sorted.forEachIndexed { i,item -> dao.update(item.copy(position=i)) } }
    } }
    fun bool(key: String,value: Boolean)=work { preferences.bool(key,value) }
    fun theme(value: String)=work { preferences.theme(value) }
    fun accent(value: String)=work { preferences.accent(value) }
    fun favorite(id: String)=work { preferences.favorite(id) }
    fun save(m: Macro)=work { if(m.id==0L) dao.insert(m) else dao.update(m) }
    fun delete(m: Macro)=work { db.withTransaction { dao.deleteGestureReferences("macro.${m.id}"); dao.delete(m) } }
    suspend fun export(): String=withContext(Dispatchers.IO) { ProfileTransfer.encode(profiles.value,gestures.value,macros.value) }
    suspend fun import(text: String) = withContext(Dispatchers.IO) {
        val imported=ProfileTransfer.decode(text)
        val importedMacros=ProfileTransfer.decodeMacros(text)
        require(imported.map { it.first.id }.distinct().size==imported.size)
        imported.flatMap { it.second }.forEach { g ->
            if(g.inputId==GestureInputs.CUSTOM_ACTION) {
                require(if(g.action.startsWith("macro.")) importedMacros.any { "macro.${it.id}"==g.action }
                    else ActionRegistry.find(g.action)?.let { ActionRegistry.validate(it,g.parameter) }==true)
            } else require(GestureInputs.isValid(g.inputId) && g.action.isEmpty() && g.parameter.isEmpty())
        }
        db.withTransaction {
            val profileIds=imported.associate { it.first.id to dao.insert(it.first.copy(id=0)) }
            fun remap(action: String,param: String): String = if(action=="internal.activate") profileIds[param.toLongOrNull()]?.toString()?:error("Unknown profile") else param
            val macroIds=importedMacros.associate { macro ->
                val steps=org.json.JSONArray(macro.steps)
                for(i in 0 until steps.length()) { val step=steps.getJSONObject(i); step.put("parameter",remap(step.getString("action"),step.optString("parameter"))) }
                "macro.${macro.id}" to "macro.${dao.insert(macro.copy(id=0,steps=steps.toString()))}"
            }
            imported.forEach { (p,gs) -> val id=profileIds.getValue(p.id); gs.forEach { gesture ->
                val custom=gesture.inputId==GestureInputs.CUSTOM_ACTION
                dao.insert(gesture.copy(profileId=id,
                    action=if(custom) macroIds[gesture.action]?:gesture.action else "",
                    parameter=if(custom) remap(gesture.action,gesture.parameter) else ""))
            } }
        }
    }
}
