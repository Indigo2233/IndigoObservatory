package com.indigo.mobileobservatory.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

class EquipmentSettingsWiringTest {
    @Test
    fun accessoriesDestinationKeysMapOntoSharedEquipmentKeys() {
        assertEquals("main_camera", sharedEquipmentKey("camera"))
        assertEquals("main_camera", sharedEquipmentKey("cooler"))
        assertEquals("filter_wheel", sharedEquipmentKey("filter"))
        assertEquals("power_box", sharedEquipmentKey("power"))
    }

    @Test
    fun sharedEquipmentKeysRemainStableAcrossEntryPoints() {
        assertEquals("focuser", sharedEquipmentKey("focuser"))
        assertEquals("cover", sharedEquipmentKey("cover"))
        assertEquals("rotator", sharedEquipmentKey("rotator"))
        assertEquals("main_camera", sharedEquipmentKey("main_camera"))
        assertEquals("filter_wheel", sharedEquipmentKey("filter_wheel"))
        assertEquals("power_box", sharedEquipmentKey("power_box"))
    }
}
