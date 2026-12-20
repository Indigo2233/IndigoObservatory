package com.indigo.mobileobservatory.ui.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EquipmentSettingsParityTest {
    @Test
    fun draftRoundTripKeepsRawInputIdentityAndRevision() {
        val draft = ObservatoryEquipmentSettingsDraft(
            deviceKey = "focuser:usb-3:ZWO EAF",
            original = mapOf("_title" to "ZWO EAF", "fine" to "10", "max" to ""),
            fields = mapOf("_title" to "ZWO EAF", "fine" to "not-yet-valid", "max" to ""),
            revision = 7
        )

        val decoded = assertNotNull(ObservatoryEquipmentSettingsDraft.decode(draft.encode()))
        assertEquals(draft, decoded)
        assertEquals("not-yet-valid", decoded.fields["fine"])
        assertEquals(7, decoded.revision)
    }

    @Test
    fun saveCompletionDoesNotOverwriteARevisionEditedAfterRequest() {
        val requested = ObservatoryEquipmentSettingsDraft("camera:usb-1", mapOf("gain" to "100"))
        val edited = requested.copy(fields = mapOf("gain" to "200"), revision = requested.revision + 1)

        val saved = edited.saved(mapOf("gain" to "100"), savedRevision = requested.revision)

        assertEquals(mapOf("gain" to "100"), saved.original)
        assertEquals(mapOf("gain" to "200"), saved.fields)
        assertTrue(saved.dirty)
    }

    @Test
    fun saveCompletionClearsDirtyOnlyForTheSameRevision() {
        val requested = ObservatoryEquipmentSettingsDraft("cover:serial-1", mapOf("open" to "170"))
        val edited = requested.edit("open", "180")
        val applied = mapOf("open" to "180")

        val saved = edited.saved(applied, savedRevision = edited.revision)

        assertEquals(applied, saved.original)
        assertEquals(applied, saved.fields)
        assertFalse(saved.dirty)
    }

    @Test
    fun malformedSavedStateRestoresAsAbsentDraft() {
        assertNull(ObservatoryEquipmentSettingsDraft.decode(emptyList()))
        assertNull(ObservatoryEquipmentSettingsDraft.decode(listOf("only-key")))
        assertNull(
            ObservatoryEquipmentSettingsDraft.decode(
                listOf("device", "0", "1", "key", "value", "1", "key", "value", "extra")
            )
        )
    }

    @Test
    fun powerInterfaceKeysStayCompatibleWithTheNativeNameStore() {
        assertEquals("dc:2", ObservatoryPowerInterfaceKeys.dc(2))
        assertEquals("usb-master:3", ObservatoryPowerInterfaceKeys.usbMaster(3))
        assertEquals("usb:4", ObservatoryPowerInterfaceKeys.usb(4))
        assertEquals("dew:5", ObservatoryPowerInterfaceKeys.dew(5))
        assertEquals(40, ObservatoryPowerInterfaceKeys.MAX_LENGTH)
    }
}
