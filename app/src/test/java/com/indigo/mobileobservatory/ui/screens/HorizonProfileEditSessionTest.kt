package com.indigo.mobileobservatory.ui.screens

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HorizonProfileEditSessionTest {

    @Test
    fun manualCreationKeepsEditingOnlyForItsFirstActivation() {
        val session = HorizonProfileEditSession()
        assertFalse(session.onActiveProfileChanged("existing"))

        session.beginManualProfileCreation("manual-created")
        assertTrue(session.onActiveProfileChanged("manual-created"))
        assertFalse(session.onActiveProfileChanged("manual-created"))
    }

    @Test
    fun externalActivationCancelsPendingManualEditIntent() {
        val session = HorizonProfileEditSession()
        session.beginManualProfileCreation("manual-pending")

        assertFalse(session.onActiveProfileChanged("selected-external"))
        assertFalse(session.onActiveProfileChanged("manual-pending"))
    }

    @Test
    fun cancelledOrNullActivationCannotKeepEditing() {
        val session = HorizonProfileEditSession()
        session.beginManualProfileCreation("manual-cancelled")
        session.cancelPendingManualCreation()
        assertFalse(session.onActiveProfileChanged("manual-cancelled"))

        session.beginManualProfileCreation("manual-with-null-result")
        assertFalse(session.onActiveProfileChanged(null))
        assertFalse(session.onActiveProfileChanged("manual-with-null-result"))
    }
}
