package com.allen.pulse.ui

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.allen.pulse.*
import com.allen.pulse.R
import com.allen.pulse.data.*
import com.allen.pulse.engine.*
import com.allen.pulse.platform.*
import com.allen.pulse.ui.theme.PulseTheme
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun PulseApp(vm: PulseViewModel,probe: MediaProbe) {
    val state by vm.runtime.state.collectAsStateWithLifecycle()
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val gestures by vm.gestures.collectAsStateWithLifecycle()
    val macros by vm.macros.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf("Profiles") }
    var detail by rememberSaveable { mutableStateOf<Long?>(null) }
    var profileEditor by remember { mutableStateOf<Profile?>(null) }
    var gestureEditor by remember { mutableStateOf<Gesture?>(null) }
    var recording by remember { mutableStateOf(false) }
    var preparingRecording by remember { mutableStateOf(false) }
    var lab by rememberSaveable { mutableStateOf(false) }
    var macroEditor by remember { mutableStateOf<Macro?>(null) }
    var accessExplanation by remember { mutableStateOf<String?>(null) }
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    fun prepareRecorder(start: suspend () -> Unit) {
        preparingRecording=true
        scope.launch {
            try { probe.start(); delay(300); start() }
            catch(e: CancellationException) { probe.stop(); vm.runtime.stopRecording(); throw e }
            catch(_: Exception) { probe.stop(); vm.runtime.stopRecording(); vm.runtime.report("Could not start gesture recording. Try again.") }
            finally { preparingRecording=false }
        }
    }
    val snackbar=remember { SnackbarHostState() }
    val cameraPermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> vm.runtime.report(if(granted) "Flashlight permission granted." else "Flashlight permission not granted.") }
    val activeDetail=profiles.firstOrNull { it.id==detail }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if(Build.VERSION.SDK_INT<31 || granted[Manifest.permission.BLUETOOTH_CONNECT]==true) {
            try { context.startForegroundService(Intent(context,ControllerService::class.java).setAction("monitor")); vm.bool("enabled",true) }
            catch(_: RuntimeException) { vm.runtime.report("Open Earbud Gestures to start background monitoring.") }
        } else vm.runtime.report("Bluetooth access was not granted. Headset device detection may be limited.")
    }
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if(uri!=null) scope.launch { try {
            val data=vm.export(); withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri)?.use { it.write(data.toByteArray()) }?:error("No output") }
            vm.runtime.report("Profiles exported. Action parameters are included; share with care.")
        } catch(_: Exception) { vm.runtime.report("Could not export profiles.") } }
    }
    val import=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null) scope.launch { try {
            val text=withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { stream ->
                val output=java.io.ByteArrayOutputStream(); val buffer=ByteArray(8192)
                while(true) { val count=stream.read(buffer); if(count<0) break; require(output.size()+count<=1_000_000); output.write(buffer,0,count) }
                output.toString("UTF-8") }?:error("No input") }
            vm.import(text); vm.runtime.report("Profiles imported. Review and enable each gesture before use.")
        } catch(_: Exception) { vm.runtime.report("Invalid or unsupported profile file.") } }
    }
    LaunchedEffect(state.message) { if(state.message.isNotEmpty()) { snackbar.showSnackbar(state.message); vm.runtime.clearMessage() } }
    LaunchedEffect(state.routing) {
        if(state.routing) try { context.startForegroundService(Intent(context,ControllerService::class.java).setAction("route")) }
        catch(_: RuntimeException) { vm.runtime.report("Could not start background gesture routing.") }
    }
    LaunchedEffect(state.recording,recording) { if(recording && !state.recording) probe.stop() }
    LaunchedEffect(recording,state.recording,state.captured?.fingerprint) {
        val captured=state.captured
        if(!recording || state.recording || captured==null) return@LaunchedEffect
        val profileId=detail?:state.profile?.id?:0
        val saved=gestures.firstOrNull { it.profileId==profileId && it.appPackage.isEmpty() && Fingerprint.conflict(it.fingerprint,captured.fingerprint) }
        if(saved==null && Fingerprint.valid(captured.fingerprint)) {
            recording=false
            vm.runtime.stopRecording()
            probe.stop()
            gestureEditor=Gesture(profileId=profileId,name="",fingerprint=captured.fingerprint,action="",inputId=GestureInputs.CUSTOM_ACTION)
        }
    }
    BackHandler(detail!=null || lab) { detail=null; lab=false }
    val dark=when(state.preferences.theme) { "Dark"->true; "Light"->false; else->isSystemInDarkTheme() }
    PulseTheme(dark,state.preferences.accent) {
        Scaffold(snackbarHost={ SnackbarHost(snackbar) },bottomBar={
            if(detail==null && !lab) NavigationBar(containerColor=MaterialTheme.colorScheme.surface) {
                listOf("Profiles" to PulseIcons.profiles,"Actions" to PulseIcons.actions,"Settings" to PulseIcons.settings).forEach { (title,icon) ->
                    NavigationBarItem(selected=tab==title,onClick={ tab=title },icon={ Icon(icon,null) },label={ Text(title) })
                }
            }
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal=24.dp)) {
                Row(Modifier.fillMaxWidth().padding(top=18.dp,bottom=24.dp),verticalAlignment=Alignment.CenterVertically) {
                    if(detail!=null || lab) TextButton(onClick={ detail=null; lab=false }) { Text("‹ Back") }
                    else Icon(painterResource(R.drawable.ic_pulse),null,Modifier.size(27.dp),tint=MaterialTheme.colorScheme.primary)
                    Text(if(lab) "Gesture Lab" else activeDetail?.name?:stringResource(R.string.app_name),
                        Modifier.weight(1f).padding(start=10.dp),fontSize=26.sp,fontWeight=FontWeight.SemiBold,letterSpacing=(-1).sp)
                    if(detail==null && !lab) Box(Modifier.size(8.dp).background(if(state.preferences.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,CircleShape))
                }
                when {
                    lab -> Lab(state,vm,probe,{ start -> prepareRecorder(start) })
                    activeDetail!=null -> {
                        val p=activeDetail
                        LazyColumn(verticalArrangement=Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(bottom=24.dp)) {
                            item { Row(verticalAlignment=Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) { Eyebrow(p.connection.uppercase()); Text(if(state.profile?.id==p.id) "Active profile" else "Ready when you are",color=MaterialTheme.colorScheme.onSurfaceVariant) }
                                Switch(p.enabled,{ vm.save(p.copy(enabled=it)) })
                            } }
                            item { Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick={ vm.activate(p) }) { Text("Activate") }
                                TextButton(onClick={ profileEditor=p }) { Text("Edit profile") }
                                TextButton(onClick={ lab=true }) { Text("Lab") }
                            } }
                            item { Spacer(Modifier.height(12.dp)); Eyebrow("GESTURES") }
                            val mapped=gestures.filter { it.profileId==p.id }
                            if(mapped.isEmpty()) item { EmptyState("Make it yours", "Record a button gesture, then choose what it does.") }
                            items(mapped,key={ it.id }) { g ->
                                Surface(shape=RoundedCornerShape(18.dp),color=MaterialTheme.colorScheme.surfaceContainer,onClick={ gestureEditor=g }) {
                                    Column(Modifier.padding(18.dp)) {
                                        Row(verticalAlignment=Alignment.CenterVertically) { Column(Modifier.weight(1f)) {
                                            Text(g.name,fontWeight=FontWeight.Medium)
                                            Text(gestureInputName(g,macros),style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                        }; Switch(g.enabled,{ vm.save(g.copy(enabled=it)) }) }
                                        Row { if(mapped.indexOf(g)>0) TextButton(onClick={ vm.reorder(g,mapped[mapped.indexOf(g)-1]) }) { Text("Move up") }
                                            TextButton(onClick={ vm.delete(g); scope.launch { if(snackbar.showSnackbar("Gesture removed","Undo")==SnackbarResult.ActionPerformed) vm.save(g.copy(id=0)) } }) { Text("Remove") } }
                                    }
                                }
                            }
                            item { Button(enabled=!preparingRecording,onClick={
                                prepareRecorder { vm.record(p); recording=true }
                            },modifier=Modifier.fillMaxWidth()) { Text(if(preparingRecording) "Preparing recorder…" else "+  Add gesture") } }
                        }
                    }
                    tab=="Profiles" -> LazyColumn(verticalArrangement=Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(bottom=24.dp)) {
                        item {
                            Surface(color=MaterialTheme.colorScheme.surfaceContainer,shape=RoundedCornerShape(24.dp)) {
                                Column(Modifier.fillMaxWidth().padding(22.dp)) {
                                    Row(verticalAlignment=Alignment.CenterVertically) { Eyebrow(if(state.preferences.enabled) "CONTROLLER ON" else "CONTROLLER PAUSED"); Spacer(Modifier.weight(1f)); Switch(state.preferences.enabled,{ vm.bool("enabled",it) }) }
                                    Spacer(Modifier.height(20.dp))
                                    Text(state.devices.firstOrNull()?.name?:"Your sound.\nYour shortcuts.",fontSize=27.sp,lineHeight=33.sp,fontWeight=FontWeight.Medium)
                                    Spacer(Modifier.height(8.dp)); Text(state.profile?.let { "${it.name} · ${if(state.routing) "Gesture routing active" else "Controller ready"}" }?:"Connect your headphones and create a profile.",color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                        item { Row(Modifier.padding(top=16.dp),verticalAlignment=Alignment.CenterVertically) { Eyebrow("YOUR PROFILES"); Spacer(Modifier.weight(1f)); TextButton(onClick={ profileEditor=Profile(name="") }) { Text("+ New") } } }
                        if(profiles.isEmpty()) item { EmptyState("A shortcut to everything", "Start with the headphones you use most."); Button(onClick={ profileEditor=Profile(name="") }) { Text("Create profile") } }
                        items(profiles,key={ it.id }) { p ->
                            Surface(onClick={ detail=p.id },shape=RoundedCornerShape(18.dp),color=MaterialTheme.colorScheme.surfaceContainer) {
                                Row(Modifier.padding(18.dp),verticalAlignment=Alignment.CenterVertically) {
                                    Icon(PulseIcons.profiles,null,Modifier.padding(end=18.dp).size(28.dp),tint=MaterialTheme.colorScheme.primary)
                                    Column(Modifier.weight(1f)) { Text(p.name,fontWeight=FontWeight.Medium); Text("${p.connection} · ${gestures.count { it.profileId==p.id }} gestures",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant) }
                                    Text(if(state.profile?.id==p.id) "Active" else "›",color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                    tab=="Actions" -> {
                        var showMacros by remember { mutableStateOf(false) }
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) { FilterChip(!showMacros,{ showMacros=false },{ Text("Action library") }); FilterChip(showMacros,{ showMacros=true },{ Text("Macros") }) }
                        if(showMacros) LazyColumn(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                            item { Button(onClick={ macroEditor=Macro(name="",steps="[]") }) { Text("+ Create macro") } }
                            items(macros,key={ it.id }) { m -> SettingRow(m.name,"${JSONArray(m.steps).length()} steps",{ macroEditor=m }) }
                            item { TextButton(onClick=vm.runtime::cancelMacro) { Text("Stop running macro") } }
                        } else ActionList(vm,macros,includeMacros=false) { spec ->
                            gestureEditor=Gesture(profileId=-1,name=spec.name,fingerprint="",action=spec.id,inputId=GestureInputs.CUSTOM_ACTION)
                        }
                    }
                    else -> LazyColumn(verticalArrangement=Arrangement.spacedBy(6.dp),contentPadding=PaddingValues(bottom=24.dp)) {
                        item { Eyebrow("CONTROLLER") }
                        item { ToggleRow("Controller enabled",state.preferences.enabled) { vm.bool("enabled",it) } }
                        item { ToggleRow("Automatic profile switching",state.preferences.automatic) { vm.bool("automatic",it); vm.runtime.refreshDevices() } }
                        item { SettingRow("Background gesture routing","Keeps headset controls routed through Earbud Gestures",{ accessExplanation="background" }) }
                        item { SettingRow("Battery & background settings","Allow background activity; enable Autostart on Xiaomi/Redmi",{
                            val power=context.getSystemService(android.os.PowerManager::class.java)
                            try {
                                if(!power.isIgnoringBatteryOptimizations(context.packageName))
                                    context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,Uri.parse("package:${context.packageName}")))
                                else context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:${context.packageName}")))
                            } catch(_: ActivityNotFoundException) {
                                try { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:${context.packageName}"))) }
                                catch(_: ActivityNotFoundException) { vm.runtime.report("App battery settings are unavailable on this device.") }
                            }
                        }) }
                        item { SettingRow("Stop background routing","Activity capture stays available",{ context.stopService(Intent(context,ControllerService::class.java)) }) }
                        item { ToggleRow("Restore monitor after reboot",state.preferences.reboot) { vm.bool("reboot",it) } }
                        item { HorizontalDivider(); Eyebrow("APPEARANCE & FEEDBACK") }
                        item { Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) { listOf("System","Dark","Light").forEach { theme -> FilterChip(state.preferences.theme==theme,{ vm.theme(theme) },{ Text(theme) }) } } }
                        item { Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) { listOf("Violet","Blue").forEach { accent -> FilterChip(state.preferences.accent==accent,{ vm.accent(accent) },{ Text(accent) }) } } }
                        item { ToggleRow("Haptic feedback",state.preferences.haptic) { vm.bool("haptic",it) } }
                        item { ToggleRow("Voice feedback",state.preferences.voice) { vm.bool("voice",it) } }
                        item { HorizontalDivider(); Eyebrow("ACCESS & DIAGNOSTICS") }
                        item { SettingRow("Headset & device controls",state.accessibilityKeyFilterConflicts.takeIf { it.isNotEmpty() }
                            ?.let { "Key filter conflict: ${it.joinToString()}" }
                            ?: if(state.accessConnected) "Accessibility connected" else "Enable for reliable locked-screen key capture",{ accessExplanation="access" }) }
                        item { SettingRow("Media controls", "${state.mediaSessions.size} available media sessions",{ accessExplanation="media" }) }
                        item { SettingRow("Brightness access","Optional system settings access",{ accessExplanation="settings" }) }
                        item { SettingRow("Do Not Disturb access","Optional interruption control",{ accessExplanation="dnd" }) }
                        item { SettingRow("Flashlight access","Camera permission is used only for the torch",{ cameraPermission.launch(Manifest.permission.CAMERA) }) }
                        item { SettingRow("Gesture Lab","Inspect real device events",{ lab=true }) }
                        item { HorizontalDivider(); Eyebrow("YOUR DATA") }
                        item { SettingRow("Export profiles & macros","Includes action parameters; excludes device addresses",{ export.launch("pulse-profiles.json") }) }
                        item { SettingRow("Import profiles","Imported gestures start disabled",{ import.launch(arrayOf("application/json","text/plain")) }) }
                        item { Text("${stringResource(R.string.app_name)} 1.0\nLocal by design. No accounts, ads or analytics.",Modifier.padding(vertical=20.dp),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        }
        profileEditor?.let { p -> ProfileEditor(p,state.devices,{ profileEditor=null },{ vm.save(it); profileEditor=null },
            onDuplicate={ vm.duplicate(p); profileEditor=null },onDelete={ vm.delete(p); profileEditor=null; detail=null }) }
        if(recording) ModalBottomSheet(onDismissRequest={ recording=false; vm.runtime.stopRecording(); probe.stop() }) {
            Column(Modifier.fillMaxWidth().padding(28.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                if(state.recording) {
                    val animation=rememberInfiniteTransition(label="listening")
                    val scale by animation.animateFloat(0.92f,1.08f,infiniteRepeatable(tween(900),RepeatMode.Reverse),label="ring")
                    Box(Modifier.padding(24.dp).size(90.dp).scale(scale).border(2.dp,MaterialTheme.colorScheme.primary,CircleShape),contentAlignment=Alignment.Center) { Icon(painterResource(R.drawable.ic_pulse),null,Modifier.size(38.dp)) }
                    Text("Perform a gesture",style=MaterialTheme.typography.headlineSmall)
                    Text("Earbud Gestures plays silence briefly so Android can route headset media commands here.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(state.live,Modifier.padding(16.dp),style=MaterialTheme.typography.bodySmall)
                    TextButton(onClick={ recording=false; vm.runtime.stopRecording(); probe.stop() }) { Text("Cancel") }
                } else state.captured?.let { captured ->
                    val saved=gestures.firstOrNull { it.profileId==(detail?:state.profile?.id?:0) && it.appPackage.isEmpty() && Fingerprint.conflict(it.fingerprint,captured.fingerprint) }
                    Text(if(saved!=null) "Already assigned to ${saved.name}." else "Could not use this signal.",style=MaterialTheme.typography.headlineSmall)
                    Text(preview(captured.fingerprint),Modifier.padding(18.dp),fontFamily=FontFamily.Monospace)
                    if(saved!=null) TextButton(onClick={ recording=false; gestureEditor=saved }) { Text("Edit existing gesture") }
                    TextButton(enabled=!preparingRecording,onClick={ prepareRecorder { vm.runtime.startRecording() } }) { Text("Record a different gesture") }
                }
                if(!state.recording && state.captured==null) {
                    Text(if(state.live.startsWith("No input")) "No headset input arrived. Check the connection and try again." else "Ready to listen again.",style=MaterialTheme.typography.bodyMedium)
                    Button(enabled=!preparingRecording,onClick={ prepareRecorder { vm.runtime.startRecording() } }) { Text(if(preparingRecording) "Preparing recorder" else "Listen again") }
                }
            }
        }
        gestureEditor?.let { g -> GestureEditor(g,vm,gestures,macros,probe,{ start -> prepareRecorder(start) },{ gestureEditor=null },{ vm.saveMapping(it) { gestureEditor=null } }) }
        macroEditor?.let { m -> MacroEditor(m,vm,macros,{ macroEditor=null },{ vm.save(it); macroEditor=null },{ vm.delete(m); macroEditor=null }) }
        accessExplanation?.let { kind ->
            val text=when(kind) {
                "access"->if(state.accessibilityKeyFilterConflicts.isNotEmpty())
                    "Android grants headset-key filtering to only one accessibility service at a time. Another enabled service requests it: ${state.accessibilityKeyFilterConflicts.joinToString()}. Temporarily turn off that service in Android Accessibility settings, then keep Earbud Gestures enabled. Some Bluetooth commands remain unavailable."
                else "Enable Earbud Gestures under Accessibility so it can filter available headset key events before other apps, including while the phone is locked. It also performs assigned controls. Screen content is read only for scrolling and focused-element actions, never stored or shared. Some Bluetooth commands remain unavailable."
                "media"->"Android requires notification access to discover media sessions. Earbud Gestures uses it only for media controls and does not read or save notification contents."
                "background"->"For screen-off routing, keep an active gesture mapping and Controller enabled, enable Headset & device controls under Accessibility, and allow Pulse to ignore battery optimization. This uses more battery while routing is active. On Xiaomi/Redmi, also set Battery to Unrestricted and turn on Autostart. Android may still prioritize another player's media session or reserve some headset commands."
                "settings"->"Allow Earbud Gestures to change brightness only when you run an assigned brightness action."
                else->"Allow Earbud Gestures to change Do Not Disturb when you run an assigned action."
            }
            AlertDialog(onDismissRequest={ accessExplanation=null },title={ Text("Enable optional access") },text={ Text(text) },
                dismissButton={ TextButton(onClick={ accessExplanation=null }) { Text("Not now") } },confirmButton={ TextButton(onClick={
                    accessExplanation=null
                    if(kind=="background") {
                        val permissions=buildList { if(Build.VERSION.SDK_INT>=31) add(Manifest.permission.BLUETOOTH_CONNECT); if(Build.VERSION.SDK_INT>=33) add(Manifest.permission.POST_NOTIFICATIONS) }
                        if(permissions.isEmpty()) context.startForegroundService(Intent(context,ControllerService::class.java).setAction("monitor")) else permission.launch(permissions.toTypedArray())
                    } else try { context.startActivity(when(kind) {
                        "access"->Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS); "media"->Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        "settings"->Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,Uri.parse("package:${context.packageName}"))
                        else->Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                    }) } catch(_: ActivityNotFoundException) { vm.runtime.report("Settings unavailable on this device.") }
                }) { Text("Continue") } })
        }
    }
}

@Composable private fun Eyebrow(text: String) { Text(text,Modifier.padding(vertical=8.dp),style=MaterialTheme.typography.labelSmall,letterSpacing=1.4.sp,color=MaterialTheme.colorScheme.primary) }
@Composable private fun EmptyState(title: String,subtitle: String) { Column(Modifier.padding(vertical=28.dp)) { Text(title,style=MaterialTheme.typography.titleLarge); Text(subtitle,Modifier.padding(top=8.dp),color=MaterialTheme.colorScheme.onSurfaceVariant) } }
@Composable private fun SettingRow(title: String,subtitle: String,onClick: ()->Unit) { Column(Modifier.fillMaxWidth().clickable(onClick=onClick).padding(vertical=14.dp)) { Text(title,fontWeight=FontWeight.Medium); Text(subtitle,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) } }
@Composable private fun ToggleRow(title: String,value: Boolean,onChange: (Boolean)->Unit) { Row(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically) { Text(title,Modifier.weight(1f)); Switch(value,onChange) } }
private fun actionName(id: String,macros: List<Macro>)=ActionRegistry.find(id)?.name?:macros.firstOrNull { "macro.${it.id}"==id }?.name?:"Unavailable action"
private fun gestureInputName(gesture: Gesture,macros: List<Macro>)=
    if(gesture.inputId==GestureInputs.CUSTOM_ACTION) actionName(gesture.action,macros) else GestureInputs.name(gesture.inputId)
private fun preview(fp: String)=(Fingerprint.toSignal(fp)?:fp).split('|').joinToString("  ") { token -> when(token) {
    "TOGGLE"->"Toggle"; "NEXT"->"Next"; "PREVIOUS"->"Previous"; "FAST_FORWARD"->"Fast forward"; "REWIND"->"Rewind"
    "STOP"->"Stop"; "VOLUME_UP"->"Volume up"; "VOLUME_DOWN"->"Volume down"; "HOLD"->"Hold"; else->token.replace("KEY_","Key ")
} }

@Composable private fun ActionList(vm: PulseViewModel,macros: List<Macro>,includeMacros: Boolean=true,onPick: (ActionSpec)->Unit) {
    var search by remember { mutableStateOf("") }
    val state by vm.runtime.state.collectAsStateWithLifecycle()
    Column {
        OutlinedTextField(search,{ search=it },Modifier.fillMaxWidth().padding(vertical=12.dp),placeholder={ Text("Search actions") },singleLine=true,shape=RoundedCornerShape(16.dp))
        val actions=(ActionRegistry.all+if(includeMacros) macros.map { ActionSpec("macro.${it.id}",it.name,"Macros") } else emptyList()).filter { it.name.contains(search,true) || it.category.contains(search,true) }
        val sections=buildList {
            if(search.isBlank()) {
                val favorites=actions.filter { it.id in state.preferences.favorites }; if(favorites.isNotEmpty()) add("Favorites" to favorites)
                val recent=state.preferences.recent.mapNotNull { id -> actions.firstOrNull { it.id==id } }; if(recent.isNotEmpty()) add("Recently used" to recent)
            }
            addAll(actions.groupBy { it.category }.toList())
        }
        LazyColumn { sections.forEach { (category,list) ->
            item { Eyebrow(category.uppercase()) }
            items(list,key={ "$category:${it.id}" }) { action ->
                val reason=when {
                    action.unsupported.isNotEmpty()->action.unsupported
                    action.requirement=="media" && state.mediaSessions.isEmpty()->"Enable media access and open a media player."
                    action.unlocked->"Requires unlocked phone and Earbud Gestures open"
                    action.requirement.isNotEmpty()->"Requires permission or device support"
                    else->"Available when supported by device"
                }
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Icon(PulseIcons.category(action.category),null,Modifier.padding(end=12.dp).size(22.dp),tint=MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f)) { SettingRow(action.name,reason?:if(action.unlocked) "Requires unlocked phone and Earbud Gestures open" else "Available when supported by device",{ onPick(action) }) }
                    TextButton(onClick={ vm.favorite(action.id) }) { Text(if(action.id in state.preferences.favorites) "★" else "☆",fontSize=22.sp) }
                }
                HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=0.4f))
            }
        } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun ProfileEditor(original: Profile,devices: List<AudioDevice>,dismiss: ()->Unit,save: (Profile)->Unit,onDuplicate: ()->Unit,onDelete: ()->Unit) {
    var name by remember { mutableStateOf(original.name) }
    var connection by remember { mutableStateOf(original.connection) }
    var address by remember { mutableStateOf(original.address) }
    var click by remember { mutableStateOf(original.click.toString()) }
    var hold by remember { mutableStateOf(original.hold.toString()) }
    var idle by remember { mutableStateOf(original.idle.toString()) }
    var chord by remember { mutableStateOf(original.chord.toString()) }
    var sequence by remember { mutableStateOf(original.sequence.toString()) }
    var priority by remember { mutableStateOf(original.priority.toString()) }
    var advanced by remember { mutableStateOf(false) }
    var deleteConfirm by remember { mutableStateOf(false) }
    val timing=runCatching { Timing(click.toLong(),hold.toLong(),chord.toLong(),idle.toLong(),sequence.toLong()) }.getOrNull()
    ModalBottomSheet(onDismissRequest=dismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text(if(original.id==0L) "New profile" else "Edit profile",style=MaterialTheme.typography.headlineSmall)
            OutlinedTextField(name,{ name=it.take(80) },Modifier.fillMaxWidth(),label={ Text("Profile name") },singleLine=true)
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) { listOf("Automatic","Bluetooth","Wired").forEach { type -> FilterChip(connection==type,{ connection=type; address="" },{ Text(type) }) } }
            devices.filter { it.kind==connection }.forEach { d -> FilterChip(address==d.address,{ address=d.address },{ Text(d.name) }) }
            TextButton(onClick={ advanced=!advanced }) { Text(if(advanced) "Hide advanced settings" else "Timing & priority") }
            if(advanced) {
                OutlinedTextField(click,{ click=it },label={ Text("Multi-click interval · default 650 ms · range 100–1500 ms") })
                Text("Larger values allow slower double and triple clicks. When a multi-click gesture is configured, a single click waits for this interval before firing.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(hold,{ hold=it },label={ Text("Long press · 200–3000 ms") })
                OutlinedTextField(idle,{ idle=it },label={ Text("Recording inactivity · 150–3000 ms") })
                OutlinedTextField(chord,{ chord=it },label={ Text("Simultaneous tolerance · 20–250 ms") })
                OutlinedTextField(sequence,{ sequence=it },label={ Text("Sequence interval · 150–3000 ms") })
                OutlinedTextField(priority,{ priority=it },label={ Text("Priority · higher comes first") })
            }
            Button(onClick={ save(original.copy(name=name.trim(),connection=connection,address=address,click=timing!!.click,hold=timing.hold,idle=timing.idle,chord=timing.chord,sequence=timing.sequence,priority=priority.toInt())) },enabled=name.isNotBlank() && timing!=null && priority.toIntOrNull()!=null,modifier=Modifier.fillMaxWidth()) { Text("Save profile") }
            if(original.id!=0L) Row { TextButton(onClick=onDuplicate) { Text("Duplicate") }; TextButton(onClick={ deleteConfirm=true }) { Text("Delete",color=MaterialTheme.colorScheme.error) } }
        }
    }
    if(deleteConfirm) AlertDialog(onDismissRequest={ deleteConfirm=false },title={ Text("Delete ${original.name}?") },text={ Text("This also removes its gesture mappings.") },confirmButton={ TextButton(onClick=onDelete) { Text("Delete") } },dismissButton={ TextButton(onClick={ deleteConfirm=false }) { Text("Keep") } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun GestureEditor(original: Gesture,vm: PulseViewModel,gestures: List<Gesture>,macros: List<Macro>,probe: MediaProbe,
    prepareRecorder: (suspend ()->Unit)->Unit,dismiss: ()->Unit,save: (Gesture)->Unit) {
    var name by remember { mutableStateOf(original.name) }
    var fingerprint by remember { mutableStateOf(original.fingerprint) }
    var inputId by remember { mutableStateOf(original.inputId) }
    var action by remember { mutableStateOf(original.action) }
    var parameter by remember { mutableStateOf(original.parameter) }
    var app by remember { mutableStateOf(original.appPackage) }
    var picker by remember { mutableStateOf(false) }
    var actionPicker by remember { mutableStateOf(original.id==0L && original.profileId>=0 && original.action.isBlank()) }
    var capturing by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf("") }
    var captureBaseline by remember { mutableStateOf<Observation?>(null) }
    var apps by remember { mutableStateOf<List<Pair<String,String>>?>(null) }
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val state by vm.runtime.state.collectAsStateWithLifecycle()
    var saving by remember { mutableStateOf(false) }
    val cameraAccess=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        vm.runtime.report(if(it) "Flashlight permission granted." else "Flashlight permission not granted.")
    }
    val customInput=inputId==GestureInputs.CUSTOM_ACTION
    val spec=if(customInput) ActionRegistry.find(action) else null
    val duplicate=gestures.firstOrNull { it.profileId==original.profileId && it.id!=original.id && Fingerprint.conflict(it.fingerprint,fingerprint) && it.appPackage==app }
    val normalized=Fingerprint.toSignal(fingerprint).orEmpty()
    val prefix=gestures.any { it.profileId==original.profileId && it.id!=original.id && Fingerprint.toSignal(it.fingerprint)?.let { saved -> saved.startsWith("$normalized|") || normalized.startsWith("$saved|") }==true }
    DisposableEffect(Unit) { onDispose { vm.runtime.stopRecording(); probe.stop() } }
    LaunchedEffect(state.captured,state.recording,capturing,testing) {
        val captured=state.captured
        if(!state.recording && (capturing || testing)) probe.stop()
        if(captured!=null && captured!==captureBaseline && !state.recording && (capturing || testing)) {
            if(testing) testResult=if(captured.fingerprint==fingerprint) "Gesture matches" else "Different events received"
            else fingerprint=captured.fingerprint
            capturing=false; testing=false
        }
    }
    LaunchedEffect(state.message) { if(state.message.startsWith("Could not save")) saving=false }
    ModalBottomSheet(onDismissRequest=dismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text(if(original.profileId<0) "Try action" else "Gesture editor",style=MaterialTheme.typography.headlineSmall)
            if(original.profileId>=0) {
                OutlinedTextField(name,{ name=it.take(80) },label={ Text("Gesture name (optional)") },modifier=Modifier.fillMaxWidth())
                if(capturing || testing) Text("Earbud Gestures plays silence briefly so Android can route headset media commands here.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                Text(if(capturing || testing) if(state.recording) "Perform a gesture…" else "No input captured yet. Record again to retry." else preview(fingerprint),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick={ captureBaseline=state.captured; capturing=true; prepareRecorder { vm.runtime.startRecording() } }) { Text("Record again") }
                    TextButton(onClick={ captureBaseline=state.captured; testing=true; prepareRecorder { vm.runtime.startRecording() } }) { Text("Test recognition") }
                }
                if(testResult.isNotEmpty()) Text(testResult,color=MaterialTheme.colorScheme.primary)
                if(prefix) Text("Shares a prefix. Earbud Gestures waits for the longer gesture before acting.",style=MaterialTheme.typography.bodySmall)
            }
            if(original.profileId>=0) {
                SettingRow("Assigned input",GestureInputs.name(inputId),{ picker=true })
                if(!customInput) GestureInputs.choices.firstOrNull { it.id==inputId }?.let {
                    Text(it.description,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if(customInput) SettingRow(if(original.profileId<0) "Action" else "Selected action",actionName(action,macros),{ actionPicker=true })
            spec?.let { s ->
                if(s.parameter.isNotEmpty()) OutlinedTextField(parameter,{ parameter=it.take(2000) },Modifier.fillMaxWidth(),label={ Text(s.parameter) })
                if(s.id=="internal.activate") Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    profiles.filter { it.enabled }.forEach { p -> FilterChip(parameter==p.id.toString(),{ parameter=p.id.toString() },{ Text(p.name) }) }
                }
                if(s.id=="app.launch") TextButton(onClick={ scope.launch {
                    apps=withContext(Dispatchers.IO) { context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
                        .map { it.loadLabel(context.packageManager).toString() to it.activityInfo.packageName }.distinctBy { it.second }.sortedBy { it.first.lowercase() } }
                } }) { Text("Choose installed application") }
                val unavailable=if(s.requirement=="media" && state.mediaSessions.isEmpty()) "Enable media access and open a media player." else vm.runtime.actions.availability(s)
                unavailable?.let { Text(it,color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall) }
                if(unavailable!=null && s.requirement.isNotEmpty()) TextButton(onClick={
                    if(s.requirement=="camera") cameraAccess.launch(Manifest.permission.CAMERA)
                    else try { context.startActivity(when(s.requirement) {
                        "access" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        "media" -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        "settings" -> Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,Uri.parse("package:${context.packageName}"))
                        else -> Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                    }) } catch(_: ActivityNotFoundException) { vm.runtime.report("Settings unavailable on this device.") }
                }) { Text("Enable access") }

            }
            if(original.profileId>=0) OutlinedTextField(app,{ app=it.trim() },Modifier.fillMaxWidth(),label={ Text("Media app override (optional package)") })
            OutlinedButton(onClick={ vm.runtime.runInput(inputId,action,parameter) },enabled=if(customInput) spec?.let { ActionRegistry.validate(it,parameter) }?:action.startsWith("macro.") else GestureInputs.isValid(inputId)) { Text(if(original.profileId<0) "Test action" else "Test input") }
            if(duplicate!=null) {
                Text("Gesture already assigned to ${duplicate.name}. Identical device events cannot be distinguished.",color=MaterialTheme.colorScheme.error)
                TextButton(onClick={ save(duplicate.copy(name=name.ifBlank { duplicate.name },inputId=inputId,action=action,parameter=parameter)) },enabled=if(customInput) spec?.let { ActionRegistry.validate(it,parameter) }?:action.startsWith("macro.") else GestureInputs.isValid(inputId)) { Text("Replace mapping") }
            }
            if(original.profileId>=0) Button(onClick={ saving=true; save(original.copy(name=name.trim().ifBlank { gestureInputName(original.copy(inputId=inputId,action=action),macros) },fingerprint=fingerprint,inputId=inputId,
                action=if(customInput) action else "",parameter=if(customInput) parameter else "",appPackage=app)) },
                enabled=!saving && Fingerprint.valid(fingerprint) && duplicate==null && !capturing && !testing && GestureInputs.isValid(inputId) &&
                    (!customInput || (spec?.let { ActionRegistry.validate(it,parameter) }?:action.startsWith("macro."))),modifier=Modifier.fillMaxWidth()) { Text(if(saving) "Saving..." else if(original.id==0L) "Save and enable" else "Save changes") }
        }
    }
    if(picker) ModalBottomSheet(onDismissRequest={ picker=false }) {
        LazyColumn(Modifier.fillMaxHeight(0.9f).padding(24.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            item { Text("Choose an input",style=MaterialTheme.typography.headlineSmall); Spacer(Modifier.height(8.dp)) }
            items(GestureInputs.choices,key={ it.id }) { choice ->
                SettingRow(choice.name,choice.description) {
                    inputId=choice.id; picker=false
                    if(choice.id==GestureInputs.CUSTOM_ACTION) actionPicker=true else { action=""; parameter="" }
                }
            }
        }
    }
    if(actionPicker) ModalBottomSheet(onDismissRequest={ actionPicker=false }) {
        Column(Modifier.fillMaxHeight(0.9f).padding(24.dp)) {
            Text("Choose an action",style=MaterialTheme.typography.headlineSmall)
            ActionList(vm,macros) { chosen ->
                if(!saving) {
                    action=chosen.id; parameter=""; inputId=GestureInputs.CUSTOM_ACTION; actionPicker=false
                    if(original.id==0L && original.profileId>=0 && duplicate==null && chosen.parameter.isEmpty() && chosen.unsupported.isEmpty() && vm.runtime.actions.availability(chosen)==null) {
                        saving=true
                        save(original.copy(name=name.trim().ifBlank { chosen.name },fingerprint=fingerprint,
                            inputId=GestureInputs.CUSTOM_ACTION,action=chosen.id,parameter="",appPackage=app))
                    }
                }
            }
        }
    }
    apps?.let { installed -> ModalBottomSheet(onDismissRequest={ apps=null }) {
        var search by remember { mutableStateOf("") }
        Column(Modifier.fillMaxHeight(0.8f).padding(24.dp)) {
            Text("Choose an application",style=MaterialTheme.typography.headlineSmall)
            OutlinedTextField(search,{ search=it },label={ Text("Search applications") },modifier=Modifier.fillMaxWidth())
            LazyColumn { items(installed.filter { it.first.contains(search,true) },key={ it.second }) { (name,pkg) -> SettingRow(name,pkg,{ parameter=pkg; apps=null }) } }
        }
    } }
}

@Composable private fun Lab(state: RuntimeState,vm: PulseViewModel,probe: MediaProbe,prepareRecorder: (suspend ()->Unit)->Unit) {
    val context=LocalContext.current
    var step by rememberSaveable { mutableIntStateOf(0) }
    val tests=listOf("Single press","Double press","Triple press","Long press","Overlapping buttons","Another player playing","Screen locked")
    LazyColumn(verticalArrangement=Arrangement.spacedBy(12.dp)) {
        item { Text(state.devices.joinToString { it.name }.ifBlank { "No external audio device detected" },style=MaterialTheme.typography.titleMedium) }
        item { Text("${if(state.accessConnected) "Accessibility connected" else "Activity capture only"} · ${state.duplicates} duplicate events",style=MaterialTheme.typography.bodySmall) }
        item {
            if(state.routing) Text("Background gesture routing is active. Earbud Gestures recognizes configured signals and forwards unmatched controls to the active player.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            else ToggleRow("Media-session probe",state.mediaProbe) { if(it) probe.start() else probe.stop() }
            Text("Earbud Gestures keeps a silent media session active during this test so headset controls can reach its recognizer first.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item { Eyebrow("COMPATIBILITY TEST ${step+1} / ${tests.size}"); Text(tests[step],style=MaterialTheme.typography.titleLarge)
            Row { Button(onClick={ prepareRecorder { vm.runtime.startRecording() } }) { Text("Listen") }; TextButton(onClick={ vm.runtime.stopRecording(); step=(step+1)%tests.size }) { Text("Next test") } }
            Text(if(state.recording) "Listening…" else state.captured?.let { preview(it.fingerprint) }?:"No result recorded",style=MaterialTheme.typography.bodySmall)
        }
        item { Eyebrow("MEDIA SESSIONS"); Text(state.mediaSessions.joinToString("\n") { "${it.packageName} · capabilities ${it.actions}" }.ifBlank { "None available. Enable media access in Settings." },style=MaterialTheme.typography.bodySmall) }
        item { Row { Eyebrow("LIVE EVENTS"); Spacer(Modifier.weight(1f)); TextButton(onClick={
            val clipboard=context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Earbud Gestures diagnostics",state.logs.joinToString("\n"))); vm.runtime.report("Diagnostic log copied.")
        }) { Text("Copy log") } } }
        items(state.logs.asReversed()) { line -> Text(line,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    DisposableEffect(Unit) { onDispose { vm.runtime.stopRecording(); probe.stop() } }
}

data class MacroStep(val action: String,val parameter: String="",val delay: Long=0,val condition: String="Always")
@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun MacroEditor(original: Macro,vm: PulseViewModel,macros: List<Macro>,dismiss: ()->Unit,save: (Macro)->Unit,delete: ()->Unit) {
    var name by remember { mutableStateOf(original.name) }
    var stop by remember { mutableStateOf(original.stopOnFailure) }
    var steps by remember { mutableStateOf(runCatching { val array=JSONArray(original.steps); (0 until array.length()).map { val s=array.getJSONObject(it); MacroStep(s.getString("action"),s.optString("parameter"),s.optLong("delay"),s.optString("condition","Always")) } }.getOrDefault(emptyList())) }
    var picker by remember { mutableStateOf(false) }
    val valid=steps.isNotEmpty() && steps.all { s -> ActionRegistry.find(s.action)?.let { ActionRegistry.validate(it,s.parameter) }==true }
    ModalBottomSheet(onDismissRequest=dismiss) {
        LazyColumn(Modifier.fillMaxHeight(0.9f).padding(24.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            item { Text("Macro editor",style=MaterialTheme.typography.headlineSmall); OutlinedTextField(name,{ name=it.take(80) },label={ Text("Macro name") },modifier=Modifier.fillMaxWidth()); ToggleRow("Stop on failure",stop) { stop=it } }
            items(steps.size) { i -> val s=steps[i]
                Surface(shape=RoundedCornerShape(16.dp),color=MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text("${i+1}. ${actionName(s.action,macros)}",fontWeight=FontWeight.Medium)
                        ActionRegistry.find(s.action)?.takeIf { it.parameter.isNotEmpty() }?.let { spec -> OutlinedTextField(s.parameter,{ value -> steps=steps.toMutableList().apply { set(i,s.copy(parameter=value)) } },label={ Text(spec.parameter) }) }
                        OutlinedTextField(s.delay.toString(),{ value -> value.toLongOrNull()?.takeIf { it in 0..30000 }?.let { delay -> steps=steps.toMutableList().apply { set(i,s.copy(delay=delay)) } } },label={ Text("Delay before step · ms") })
                        TextButton(onClick={ val options=listOf("Always","Unlocked","Locked","Media playing","Device connected"); steps=steps.toMutableList().apply { set(i,s.copy(condition=options[(options.indexOf(s.condition)+1)%options.size])) } }) { Text("When: ${s.condition}") }
                        Row { if(i>0) TextButton(onClick={ steps=steps.toMutableList().apply { java.util.Collections.swap(this,i,i-1) } }) { Text("Move up") }; TextButton(onClick={ steps=steps.filterIndexed { index,_ -> index!=i } }) { Text("Remove") } }
                    }
                }
            }
            item { TextButton(onClick={ picker=true },enabled=steps.size<32) { Text("+ Add action") }
                Button(onClick={ val array=JSONArray(); steps.forEach { array.put(JSONObject().put("action",it.action).put("parameter",it.parameter).put("delay",it.delay).put("condition",it.condition)) }; save(original.copy(name=name.trim(),steps=array.toString(),stopOnFailure=stop)) },enabled=valid && name.isNotBlank(),modifier=Modifier.fillMaxWidth()) { Text("Save macro") }
                if(original.id!=0L) Row { TextButton(onClick={ vm.runtime.run("macro.${original.id}") }) { Text("Test saved macro") }; TextButton(onClick=delete) { Text("Delete") } }
            }
        }
    }
    if(picker) ModalBottomSheet(onDismissRequest={ picker=false }) { Column(Modifier.fillMaxHeight(0.9f).padding(24.dp)) { ActionList(vm,emptyList(),false) { if(it.id!="internal.repeat" && it.id!="internal.pass") { steps=steps+MacroStep(it.id); picker=false } else vm.runtime.report("This action requires a direct gesture.") } } }
}
