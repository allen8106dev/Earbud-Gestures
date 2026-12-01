package com.allen.pulse.data

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.allen.pulse.engine.Fingerprint
import com.allen.pulse.engine.GestureInputs
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

@Entity(tableName="profiles")
data class Profile(@PrimaryKey(autoGenerate=true) val id: Long=0, val name: String,
    val connection: String="Automatic", val address: String="", val enabled: Boolean=true,
    val priority: Int=0, val click: Long=650, val hold: Long=650, val chord: Long=80,
    val idle: Long=450, @field:ColumnInfo(defaultValue="450") val sequence: Long=450)
@Entity(tableName="gestures", foreignKeys=[ForeignKey(entity=Profile::class,parentColumns=["id"],childColumns=["profileId"],onDelete=ForeignKey.CASCADE)],
    indices=[Index("profileId"),Index(value=["profileId","fingerprint","appPackage"],unique=true)])
data class Gesture(@PrimaryKey(autoGenerate=true) val id: Long=0, val profileId: Long,
    val name: String, val fingerprint: String, val action: String="media.toggle", val parameter: String="",
    val enabled: Boolean=true, val position: Int=0, val appPackage: String="",
    @field:ColumnInfo(defaultValue="'CUSTOM_ACTION'") val inputId: String=GestureInputs.CUSTOM_ACTION)
@Entity(tableName="macros")
data class Macro(@PrimaryKey(autoGenerate=true) val id: Long=0,val name: String,val steps: String,val stopOnFailure: Boolean=true)

@Dao interface PulseDao {
    @Query("SELECT * FROM profiles ORDER BY priority DESC, id") fun profiles(): Flow<List<Profile>>
    @Query("SELECT * FROM gestures ORDER BY position, id") fun gestures(): Flow<List<Gesture>>
    @Query("SELECT * FROM macros ORDER BY id") fun macros(): Flow<List<Macro>>
    @Insert suspend fun insert(profile: Profile): Long
    @Update suspend fun update(profile: Profile)
    @Delete suspend fun delete(profile: Profile)
    @Insert suspend fun insert(gesture: Gesture): Long
    @Update suspend fun update(gesture: Gesture)
    @Delete suspend fun delete(gesture: Gesture)
    @Insert suspend fun insert(macro: Macro): Long
    @Update suspend fun update(macro: Macro)
    @Delete suspend fun delete(macro: Macro)
    @Query("DELETE FROM gestures WHERE action = :action") suspend fun deleteGestureReferences(action: String)
}
@Database(entities=[Profile::class,Gesture::class,Macro::class],version=4,exportSchema=true)
abstract class PulseDatabase: RoomDatabase() {
    abstract fun dao(): PulseDao
    companion object {
        val MIGRATION_1_2 = object : Migration(1,2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE profiles ADD COLUMN sequence INTEGER NOT NULL DEFAULT 450")
            }
        }
        val MIGRATION_2_3 = object : Migration(2,3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE gestures ADD COLUMN inputId TEXT NOT NULL DEFAULT 'CUSTOM_ACTION'")
                db.execSQL("""UPDATE gestures SET inputId = CASE action
                    WHEN 'media.toggle' THEN 'SELECT'
                    WHEN 'media.next' THEN 'NEXT_TRACK'
                    WHEN 'media.previous' THEN 'PREVIOUS_TRACK'
                    WHEN 'media.play' THEN 'PLAY'
                    WHEN 'media.pause' THEN 'PAUSE'
                    WHEN 'media.stop' THEN 'STOP'
                    WHEN 'volume.up' THEN 'VOLUME_UP'
                    WHEN 'volume.down' THEN 'VOLUME_DOWN'
                    ELSE 'CUSTOM_ACTION' END""")
                db.execSQL("UPDATE gestures SET action = '', parameter = '' WHERE inputId != 'CUSTOM_ACTION'")
            }
        }
        val MIGRATION_3_4 = object : Migration(3,4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Raise profiles still using the old default, preserving other chosen intervals.
                db.execSQL("UPDATE profiles SET click = 650 WHERE click = 300")
            }
        }
    }
}
val Context.preferences by preferencesDataStore("pulse_preferences")
data class Preferences(val enabled: Boolean=false,val active: Long=0,val automatic: Boolean=true,
    val reboot: Boolean=false,val theme: String="System",val haptic: Boolean=false,val voice: Boolean=false,
    val accent: String="Violet",val favorites: Set<String> = emptySet(),val recent: List<String> = emptyList())
@Singleton class PreferencesStore @Inject constructor(@param:ApplicationContext private val context: Context) {
    val state = context.preferences.data.map { p -> Preferences(p[booleanPreferencesKey("enabled")]?:false,
        p[longPreferencesKey("active")]?:0,p[booleanPreferencesKey("automatic")]?:true,
        p[booleanPreferencesKey("reboot")]?:false,p[stringPreferencesKey("theme")]?:"System",
        p[booleanPreferencesKey("haptic")]?:false,p[booleanPreferencesKey("voice")]?:false,
        p[stringPreferencesKey("accent")]?:"Violet",p[stringSetPreferencesKey("favorites")]?:emptySet(),
        p[stringPreferencesKey("recent")]?.split('|')?.filter { it.isNotEmpty() }?:emptyList()) }
    suspend fun bool(key: String,value: Boolean) { context.preferences.edit { it[booleanPreferencesKey(key)]=value } }
    suspend fun active(id: Long) { context.preferences.edit { it[longPreferencesKey("active")]=id } }
    suspend fun theme(value: String) { context.preferences.edit { it[stringPreferencesKey("theme")]=value } }
    suspend fun accent(value: String) { context.preferences.edit { it[stringPreferencesKey("accent")]=value } }
    suspend fun favorite(id: String) { context.preferences.edit { p -> val key=stringSetPreferencesKey("favorites"); val current=p[key]?:emptySet(); p[key]=if(id in current) current-id else current+id } }
    suspend fun recent(id: String) { context.preferences.edit { p -> val key=stringPreferencesKey("recent"); p[key]=(listOf(id)+(p[key]?.split('|')?:emptyList())).distinct().take(8).joinToString("|") } }
}
@Module @InstallIn(SingletonComponent::class) object PersistenceModule {
    @Provides @Singleton fun database(@ApplicationContext c: Context): PulseDatabase = Room.databaseBuilder(c,PulseDatabase::class.java,"pulse.db")
        .addMigrations(PulseDatabase.MIGRATION_1_2,PulseDatabase.MIGRATION_2_3,PulseDatabase.MIGRATION_3_4).build()
    @Provides fun dao(db: PulseDatabase): PulseDao = db.dao()
}

/** Strict, bounded import. Device addresses are deliberately omitted. */
object ProfileTransfer {
    fun encode(profiles: List<Profile>, gestures: List<Gesture>,macros: List<Macro> = emptyList()): String = JSONObject().put("version",2)
        .put("macros",JSONArray().apply { macros.forEach { put(JSONObject().put("id",it.id).put("name",it.name).put("steps",JSONArray(it.steps)).put("stopOnFailure",it.stopOnFailure)) } })
        .put("profiles",JSONArray().apply {
        profiles.forEach { p -> put(JSONObject().put("id",p.id).put("name",p.name).put("connection",p.connection)
            .put("click",p.click).put("hold",p.hold).put("idle",p.idle).put("chord",p.chord).put("sequence",p.sequence)
            .put("gestures",JSONArray().apply { gestures.filter { it.profileId==p.id }.forEach { g ->
                put(JSONObject().put("name",g.name).put("fingerprint",g.fingerprint).put("input",g.inputId)
                    .put("action",g.action).put("parameter",g.parameter).put("appPackage",g.appPackage))
            } })) }
    }).toString(2)
    fun decode(text: String): List<Pair<Profile,List<Gesture>>> {
        require(text.length <= 1_000_000) { "File is too large." }
        val root=JSONObject(text); val version=root.getInt("version"); require(version in 1..2) { "Unsupported file version." }
        val items=root.getJSONArray("profiles"); require(items.length()<=200)
        return (0 until items.length()).map { index ->
            val p=items.getJSONObject(index); val name=p.getString("name").trim(); require(name.length in 1..80)
            val connection=p.getString("connection"); require(connection in listOf("Automatic","Bluetooth","Wired"))
            val profile=Profile(id=p.optLong("id",index.toLong()+1),name=name,connection=connection,click=p.optLong("click",650),hold=p.optLong("hold",650),idle=p.optLong("idle",450),chord=p.optLong("chord",80),sequence=p.optLong("sequence",450))
            com.allen.pulse.engine.Timing(profile.click,profile.hold,profile.chord,profile.idle,profile.sequence)
            val list=p.getJSONArray("gestures"); require(list.length()<=500)
            val gestures=(0 until list.length()).map { i ->
                val g=list.getJSONObject(i); val fp=g.getString("fingerprint"); require(Fingerprint.valid(fp))
                val gn=g.getString("name"); require(gn.length in 1..80)
                val action=g.optString("action")
                require(action.length<=80 && (version>=2 || action.isNotEmpty()))
                val parameter=g.optString("parameter"); require(parameter.length<=2000)
                val app=g.optString("appPackage"); require(app.length<=200 && (app.isEmpty() || app.matches(Regex("[a-zA-Z0-9_.]+"))))
                val input=if(version>=2) g.getString("input") else GestureInputs.fromLegacyAction(action)
                require(GestureInputs.isValid(input))
                val custom=input==GestureInputs.CUSTOM_ACTION
                require(!custom || action.length in 1..80)
                require(custom || if(version>=2) action.isEmpty() && parameter.isEmpty() else parameter.isEmpty())
                Gesture(profileId=0,name=gn,fingerprint=fp,action=if(custom) action else "",parameter=if(custom) parameter else "",
                    enabled=false,position=i,appPackage=app,inputId=input)
            }
            require(gestures.map { Fingerprint.toSignal(it.fingerprint) to it.appPackage }.distinct().size==gestures.size) { "Conflicting gestures in file." }
            profile to gestures
        }
    }
    fun decodeMacros(text: String): List<Macro> {
        require(text.length<=1_000_000)
        val list=JSONObject(text).optJSONArray("macros")?:return emptyList()
        require(list.length()<=200)
        val result=(0 until list.length()).map { i ->
            val m=list.getJSONObject(i); val name=m.getString("name"); require(name.length in 1..80)
            val steps=m.getJSONArray("steps"); require(steps.length() in 1..32)
            for(j in 0 until steps.length()) {
                val s=steps.getJSONObject(j); val action=s.getString("action")
                require(!action.startsWith("macro.") && action!="internal.repeat")
                val spec=com.allen.pulse.platform.ActionRegistry.find(action)?:error("Unknown action")
                require(com.allen.pulse.platform.ActionRegistry.validate(spec,s.optString("parameter")))
                require(s.optLong("delay") in 0..30000)
                require(s.optString("condition","Always") in listOf("Always","Unlocked","Locked","Media playing","Device connected"))
            }
            Macro(m.getLong("id"),name,steps.toString(),m.optBoolean("stopOnFailure",true))
        }
        require(result.map { it.id }.distinct().size==result.size)
        return result
    }
}
