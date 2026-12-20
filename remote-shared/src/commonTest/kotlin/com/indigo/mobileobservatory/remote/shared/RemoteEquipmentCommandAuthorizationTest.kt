package com.indigo.mobileobservatory.remote.shared

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RemoteEquipmentCommandAuthorizationTest {
    private val connection = Any()
    private val credential = "control-credential-1"
    private val authorization = RemoteEquipmentCommandAuthorization(
        connection = connection,
        credential = credential,
        controlEpoch = 7L
    )
    private val authorizedState = RemoteUiState(
        phase = RemoteConnectionPhase.CONNECTED,
        role = RemoteWorkspaceRole.CONTROL,
        isController = true,
        snapshot = RemoteSnapshot(
            role = RemoteWorkspaceRole.CONTROL,
            control = RemoteControlInfo(held = true, isController = true, epoch = 7L)
        )
    )

    @Test
    fun originalConnectionCredentialAndEpochAuthorizeTheSave() {
        assertTrue(
            authorization.isStillAuthorized(
                currentConnection = connection,
                currentCredential = credential,
                current = authorizedState
            )
        )
    }

    @Test
    fun otherCommandFeedbackAndBusyStateDoNotInvalidateTheSave() {
        val withUnrelatedFeedback = authorizedState.copy(
            busyCommand = "camera.snapshot",
            feedback = RemoteFeedback(ok = false, message = "another command failed", atMs = 99L)
        )

        assertTrue(
            authorization.isStillAuthorized(
                currentConnection = connection,
                currentCredential = credential,
                current = withUnrelatedFeedback
            )
        )
    }

    @Test
    fun credentialRotationOrEpochAdvanceStopsRemainingSteps() {
        val snapshot = authorizedState.snapshot!!
        val newCredential = authorizedState.copy(
            snapshot = snapshot.copy(
                control = snapshot.control.copy(epoch = 8L)
            )
        )

        assertFalse(
            authorization.isStillAuthorized(
                currentConnection = connection,
                currentCredential = "control-credential-2",
                current = authorizedState
            )
        )
        assertFalse(
            authorization.isStillAuthorized(
                currentConnection = connection,
                currentCredential = credential,
                current = newCredential
            )
        )
    }

    @Test
    fun connectionOrControlLossRejectsTheOriginalSave() {
        assertFalse(
            authorization.isStillAuthorized(
                currentConnection = Any(),
                currentCredential = credential,
                current = authorizedState
            )
        )
        assertFalse(
            authorization.isStillAuthorized(
                currentConnection = connection,
                currentCredential = credential,
                current = authorizedState.copy(isController = false)
            )
        )
        assertFalse(
            authorization.isStillAuthorized(
                currentConnection = connection,
                currentCredential = credential,
                current = authorizedState.copy(phase = RemoteConnectionPhase.RECONNECTING)
            )
        )
    }
}
