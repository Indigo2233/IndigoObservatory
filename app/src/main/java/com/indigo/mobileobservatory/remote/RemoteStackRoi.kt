package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.camera.CameraBinningOptions
import com.indigo.mobileobservatory.remote.shared.panelJson
import com.indigo.mobileobservatory.remote.shared.planJson
import com.indigo.mobileobservatory.stacking.*
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import java.lang.ref.WeakReference
import org.json.JSONObject

/** A layout revision names a particular camera instance, not its serial number or capture path. */
internal class RemoteStackRoi {
    private var camera = WeakReference<Any>(null)
    private var layout: String? = null
    private var sequence = 0L

    @Synchronized
    internal fun revision(owner: Any?, identity: String?): Long {
        if (owner !== camera.get() || identity != layout) {
            camera = WeakReference<Any>(owner)
            layout = identity
            sequence++
        }
        return sequence
    }

    fun snapshot(vm: CameraViewModel): JSONObject? {
        val owner = vm.cameraManager.activeCamera
        val context = vm.stackRoiContext()
        val version = revision(owner, context?.layoutIdentity)
        if (owner == null || context == null || owner !== vm.cameraManager.activeCamera ||
            context.sensorWidth < 1 || context.sensorHeight < 1) return null
        return JSONObject(context.panel(version, vm.stackRoiApplyState.value).panelJson().toString())
    }

    fun execute(vm: CameraViewModel, edit: LiveStackEdit): JSONObject? {
        val stack = vm.stacking
        stack.editLive(edit.generation, edit.target) {
            if (edit.operation != StackOperation.ROI_PLAN) {
                check(!stack.task.value.busy && !stack.calibration.state.value.busy &&
                    stack.calibration.state.value.pendingChoices.isEmpty() && vm.canEditCaptureSelection()) { "settings_busy" }
            }
        }
        val owner = checkNotNull(vm.cameraManager.activeCamera) { "camera_disconnected" }
        val context = checkNotNull(vm.stackRoiContext()) { "settings_changed" }
        check(owner === vm.cameraManager.activeCamera && revision(owner, context.layoutIdentity) == edit.layoutRevision) {
            "settings_changed"
        }
        edit.choice?.let {
            require(it.centerX in 0.0..context.sensorWidth.toDouble() && it.centerY in 0.0..context.sensorHeight.toDouble())
        }
        if (edit.operation == StackOperation.ROI_PLAN) {
            // Only requested while the panel is visible. Do not search the ROI grid on every status poll.
            val plan = context.plan(requireNotNull(edit.choice))
            return JSONObject(plan.planJson().toString())
        }
        context.blockedReason?.let { error(it) }
        check(vm.stackRoiApplyState.value.phase != StackRoiApplyPhase.APPLYING) { "settings_busy" }
        when (edit.operation) {
            StackOperation.ROI_BIN -> {
                val bin = requireNotNull(edit.recommendedBin)
                check(bin in CameraBinningOptions)
                vm.setStackPlanningBin(bin)
            }
            StackOperation.ROI_APPLY -> {
                val expected = requireNotNull(edit.recommendedRoi)
                val plan = context.plan(requireNotNull(edit.choice))
                check(plan.maximum == expected && owner === vm.cameraManager.activeCamera &&
                    vm.applyStackRoi(context, expected)) { "settings_changed" }
            }
            else -> error("unsupported ROI operation")
        }
        return null
    }
}
