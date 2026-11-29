package com.andrerinas.openheadunit.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.andrerinas.openheadunit.utils.AppLog

/**
 * Ignition (ACC) gating for the connection stack, driven by the public broadcasts ZLinkToBAP
 * publishes when it sees the vehicle's 12V-after-ignition line move: `com.zlinktobap.ACC_ON`,
 * `com.zlinktobap.ACC_OFF` and `com.zlinktobap.ACC_STATE_CHANGED` (extras `isAccOn` / `state` /
 * `timestamp` — see ACC_BROADCAST_API.md).
 *
 * While the ignition is off, Open Headunit must not try to reconnect the phone: no Bluetooth
 * re-arming, no hotspot bring-up, no 10-second ZXW pokes, no auto-start. While it is on, the stack
 * behaves exactly as before.
 *
 * The state is process-static on purpose: every connection path — manifest receivers that run
 * with no service instance, the service itself, settings writes — must answer the same question,
 * and a setting the process started with is exactly what a fresh process can trust after the
 * ignition has just come back.
 *
 * The default when unknown is "on" (gate open). That is the only non-regressing answer: a unit
 * without ZLinkToBAP installed, a BAP that was not able to say, or a state read that happened
 * before the broadcast listener was registered must all look like today's always-on behavior.
 */
object ZlinkBapAccPolicy {

    const val ACTION_ACC_ON = "com.zlinktobap.ACC_ON"
    const val ACTION_ACC_OFF = "com.zlinktobap.ACC_OFF"
    const val ACTION_STATE_CHANGED = "com.zlinktobap.ACC_STATE_CHANGED"
    const val ACTION_GET_STATE = "com.zlinktobap.GET_ACC_STATE"

    const val EXTRA_IS_ACC_ON = "isAccOn"
    const val EXTRA_STATE = "state"

    const val BAP_PACKAGE = "com.hugo.zlinktobap"

    @Volatile
    var accOn: Boolean = true
        private set

    /**
     * True from the moment a BAP broadcast has been seen in this process until the ignition turns
     * off. Callers use it to tell "the gate says off" (log the decision, show the toast) from
     * "nobody has ever told us" (stay silent, behave as before).
     */
    @Volatile
    var stateKnown: Boolean = false
        private set

    @Volatile
    var lastStateSeen: Long = 0L
        private set

    @Volatile
    var lastChangeReason: String? = null
        private set

    /**
     * The single entry point for every source of a BAP broadcast: the manifest receiver
     * ([ZlinkBapAccReceiver]), the service's dynamic receiver, and the answer to a
     * [ACTION_GET_STATE] query.
     */
    fun applyState(intent: Intent) {
        val accOn = when (intent.action) {
            ACTION_ACC_ON -> true
            ACTION_ACC_OFF -> false
            else -> intent.getBooleanExtra(EXTRA_IS_ACC_ON, false)
        }
        setState(accOn, intent.action ?: "unknown")
    }

    /** [reason] is only for the log and the toast; it tells where the state came from. */
    fun setState(accOn: Boolean, reason: String) {
        lastChangeReason = reason
        lastStateSeen = System.currentTimeMillis()
        if (this.accOn == accOn && stateKnown) {
            AppLog.d("ZlinkBapAcc: state confirmed $accOn ($reason)")
            return
        }
        this.accOn = accOn
        stateKnown = true
        AppLog.i("ZlinkBapAcc: ignition ${if (accOn) "ON" else "OFF"} (reason: $reason)")
    }

    /**
     * Ask ZLinkToBAP for the current state: it answers immediately by broadcasting
     * [ACTION_STATE_CHANGED]. Used on a cold start, when this process has not yet seen a
     * transition and would otherwise decide on the "on" default.
     */
    fun requestState(context: Context) {
        try {
            context.sendBroadcast(Intent(ACTION_GET_STATE))
        } catch (e: Exception) {
            AppLog.w("ZlinkBapAcc: could not query BAP for the ignition state: ${e.message}")
        }
    }

    /**
     * Whether the gate is in play at all: the user enabled it AND ZLinkToBAP is installed, so the
     * broadcasts this policy waits for can actually arrive.
     */
    fun gateActive(context: Context): Boolean =
        com.andrerinas.openheadunit.App.provide(context).settings.gateOnZlinkBapAcc && isBapInstalled(context)

    /**
     * The one question every connection path asks: when the gate is active, is the ignition on?
     * Outside a gate it is always yes, so callers never need their own BAP check.
     */
    fun ignitionOn(context: Context): Boolean = if (gateActive(context)) accOn else true

    fun isBapInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(BAP_PACKAGE, 0) != null
    } catch (e: Exception) {
        false
    }
}
