package com.allen.pulse

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.allen.pulse.data.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PersistenceTest {
    @Test fun createDuplicateCascadeAndReopen()=runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val name="persistence-test.db"; context.deleteDatabase(name)
        var db=Room.databaseBuilder(context,PulseDatabase::class.java,name).build()
        try {
            val p=Profile(name="Headset"); val id=db.dao().insert(p)
            db.dao().insert(Gesture(profileId=id,name="Tap",fingerprint="K79:D|K79:U"))
            val copy=db.dao().insert(p.copy(name="Copy")); db.dao().insert(db.dao().gestures().first().single().copy(id=0,profileId=copy))
            db.close(); db=Room.databaseBuilder(context,PulseDatabase::class.java,name).build()
            assertEquals(2,db.dao().profiles().first().size); assertEquals(2,db.dao().gestures().first().size)
            db.dao().delete(p.copy(id=id)); assertEquals(1,db.dao().gestures().first().size)
        } finally { db.close(); context.deleteDatabase(name) }
    }
    @Test fun exportImportAndInvalidInput() {
        val p=Profile(id=1,name="Headset",address="private-address")
        val g=Gesture(profileId=1,name="Tap",fingerprint="K79:D|K79:U")
        val json=ProfileTransfer.encode(listOf(p),listOf(g)); assertFalse(json.contains("private-address"))
        val decoded=ProfileTransfer.decode(json); assertEquals("Tap",decoded.single().second.single().name); assertFalse(decoded.single().second.single().enabled)
        try { ProfileTransfer.decode("{\"version\":99}"); fail() } catch(_: IllegalArgumentException) { }
    }
    @Test fun macrosAndOverridesRoundTrip() {
        val p=Profile(id=1,name="Headset",sequence=700)
        val macro=Macro(id=5,name="Focus",steps="[{\"action\":\"volume.set\",\"parameter\":\"25\",\"delay\":0,\"condition\":\"Always\"}]")
        val g=Gesture(profileId=1,name="Tap",fingerprint="K79:D|K79:U",action="macro.5",appPackage="org.videolan.vlc")
        val text=ProfileTransfer.encode(listOf(p),listOf(g),listOf(macro))
        assertEquals(700L,ProfileTransfer.decode(text).single().first.sequence)
        assertEquals(macro,ProfileTransfer.decodeMacros(text).single())
        assertEquals("org.videolan.vlc",ProfileTransfer.decode(text).single().second.single().appPackage)
        try { ProfileTransfer.decodeMacros(text.replace("volume.set","macro.5")); fail() } catch(_: IllegalArgumentException) { }
    }
    @Test fun versionOneDatabaseMigratesAndPreservesProfiles()=runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val name="migration-test.db"; context.deleteDatabase(name)
        val raw=context.openOrCreateDatabase(name,0,null)
        raw.execSQL("CREATE TABLE profiles (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, connection TEXT NOT NULL, address TEXT NOT NULL, enabled INTEGER NOT NULL, priority INTEGER NOT NULL, click INTEGER NOT NULL, hold INTEGER NOT NULL, chord INTEGER NOT NULL, idle INTEGER NOT NULL)")
        raw.execSQL("CREATE TABLE gestures (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, profileId INTEGER NOT NULL, name TEXT NOT NULL, fingerprint TEXT NOT NULL, action TEXT NOT NULL, parameter TEXT NOT NULL, enabled INTEGER NOT NULL, position INTEGER NOT NULL, appPackage TEXT NOT NULL, FOREIGN KEY(profileId) REFERENCES profiles(id) ON UPDATE NO ACTION ON DELETE CASCADE)")
        raw.execSQL("CREATE INDEX index_gestures_profileId ON gestures(profileId)")
        raw.execSQL("CREATE UNIQUE INDEX index_gestures_profileId_fingerprint_appPackage ON gestures(profileId,fingerprint,appPackage)")
        raw.execSQL("CREATE TABLE macros (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, steps TEXT NOT NULL, stopOnFailure INTEGER NOT NULL)")
        raw.execSQL("INSERT INTO profiles VALUES (1,'Legacy','Bluetooth','',1,0,300,500,80,450)")
        raw.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
        raw.execSQL("INSERT INTO room_master_table (id,identity_hash) VALUES (42,'ec14599ad70171a578a71055e989abb3')")
        raw.version=1
        raw.close()
        val db=Room.databaseBuilder(context,PulseDatabase::class.java,name).addMigrations(PulseDatabase.MIGRATION_1_2,PulseDatabase.MIGRATION_2_3).build()
        try {
            val migrated=db.dao().profiles().first().single()
            assertEquals("Legacy",migrated.name)
            assertEquals(450L,migrated.sequence)
        } finally { db.close(); context.deleteDatabase(name) }
    }
}
