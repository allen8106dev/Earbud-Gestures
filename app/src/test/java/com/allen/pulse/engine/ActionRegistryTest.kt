package com.allen.pulse.engine

import com.allen.pulse.platform.ActionRegistry
import org.junit.Assert.*
import org.junit.Test

class ActionRegistryTest {
    @Test fun identifiersUnique() { assertEquals(ActionRegistry.all.size,ActionRegistry.all.map { it.id }.distinct().size) }
    @Test fun boundedVolume() { val spec=ActionRegistry.find("volume.set")!!; assertTrue(ActionRegistry.validate(spec,"50")); assertFalse(ActionRegistry.validate(spec,"101")); assertFalse(ActionRegistry.validate(spec,"-1")) }
    @Test fun speedAndSeekValidation() {
        assertFalse(ActionRegistry.validate(ActionRegistry.find("media.speed")!!,"NaN"))
        assertTrue(ActionRegistry.validate(ActionRegistry.find("media.seek")!!,"-30"))
        assertFalse(ActionRegistry.validate(ActionRegistry.find("media.timestamp")!!,"-30"))
    }
    @Test fun unavailableIntegrationsHaveReasons() { assertTrue(ActionRegistry.all.filter { it.id.startsWith("unavailable.") }.all { it.unsupported.isNotEmpty() }) }
}
