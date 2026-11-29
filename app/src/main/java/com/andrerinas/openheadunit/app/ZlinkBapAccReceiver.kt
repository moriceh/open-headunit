package com.andrerinas.openheadunit.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.ToastUtils

/**
 * Manifest-registered listener for ZLinkToBAP's vehicle ignition (ACC) broadcasts. It exists
 * because the service that would otherwise react to them may not be running when the ignition
 * moves — on a hard power-off cut there is no running process at all, and on a hibernate wake
 * there may be seconds between the ACC transition and the service being woken.
 *
 * It answers two questions at process scope: it records the state in [ZlinkBapAccPolicy] so that
 * the very first connection attempt this process ever makes knows whether the ignition was on, and
 * it stops the auto-starts that would start the service itself with the ignition off —
 * [BootCompleteReceiver] for boot, [AutoStartReceiver] for Bluetooth, [WifiAutoStartReceiver]
 * for WiFi. ZLinkToBAP sends with FLAG_INCLUDE_STOPPED_PACKAGES, so this receiver is also reached
 * for a cold process.
 *
 * The service registers the same actions dynamically (see AapService's wake receiver) and takes
 * the live actions on top — closing a session, re-checking the auto-starts — which a manifest
 * receiver cannot.
 */
class ZlinkBapAccReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val wasOn = ZlinkBapAccPolicy.accOn
        ZlinkBapAccPolicy.applyState(intent)
        val nowOn = ZlinkBapAccPolicy.accOn
        AppLog.i("ZlinkBapAcc: manifest receiver saw ${intent.action}, ignition now $nowOn")

        val settings = try {
            com.andrerinas.openheadunit.App.provide(context).settings
        } catch (e: Exception) {
            // Locked boot: no credential storage, no decision to gate anyway.
            return
        }

        if (!settings.gateOnZlinkBapAcc || !ZlinkBapAccPolicy.isBapInstalled(context)) return

        if (!nowOn && wasOn) {
            ToastUtils.showToast(context, com.andrerinas.openheadunit.R.string.zxw_acc_gate_toast_off)
        } else if (nowOn && !wasOn) {
            ToastUtils.showToast(context, com.andrerinas.openheadunit.R.string.zxw_acc_gate_toast_on)
            // The ignition is back: run the auto-start checks that a cut ignition would have
            // frozen. Each is individually gated (enabled + target present), so this is safe on
            // any unit; ZlinkBapAccPolicy.ignitionOn() is true here, so none of them will
            // second-guess the gate.
            WifiAutoStartReceiver.checkAndStart(context)
            if (settings.autoStartOnUsb) {
                AppLog.i("ZlinkBapAcc: ignition back, starting service to check USB")
                val serviceIntent = Intent(context, com.andrerinas.openheadunit.aap.AapService::class.java).apply {
                    this.action = com.andrerinas.openheadunit.aap.AapService.ACTION_CHECK_USB
                }
                androidx.core.content.ContextCompat.startForegroundService(context, serviceIntent)
            }
        }
    }
}
