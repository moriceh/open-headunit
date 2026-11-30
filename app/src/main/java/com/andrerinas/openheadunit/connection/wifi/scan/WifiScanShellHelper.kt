package com.andrerinas.openheadunit.connection.wifi.scan

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Standalone entry point invoked via `app_process` over Self-ADB so the head unit can pause
 * periodic `WifiConnectivityManager` station scans (`allowAutojoinGlobal(false)`) during
 * wireless sessions without requiring Shizuku.
 */
object WifiScanShellHelper {
    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    @JvmStatic
    fun main(args: Array<String>) {
        val action = args.firstOrNull()?.lowercase()
        if (action != "enable" && action != "disable") {
            System.err.println("Usage: WifiScanShellHelper <enable|disable>")
            exitProcess(2)
        }
        val allow = action == "enable"
        try {
            if (Looper.getMainLooper() == null) {
                Looper.prepareMainLooper()
            }
            val uid = Process.myUid()
            val activityThreadClass = Class.forName("android.app.ActivityThread")
            val activityThread = activityThreadClass.getMethod("systemMain").invoke(null)
            val systemContext = activityThreadClass
                .getMethod("getSystemContext")
                .invoke(activityThread) as Context
            // When adbd runs as root (UID 0, common on ZXW units), creating a package context for
            // com.android.shell (UID 2000) causes AppOps/WifiServiceImpl to reject calls with
            // SecurityException due to UID/package mismatch. Only use com.android.shell for UID 2000.
            val callerContext = if (uid == 2000) {
                runCatching {
                    systemContext.createPackageContext("com.android.shell", 0)
                }.getOrDefault(systemContext)
            } else {
                systemContext
            }
            val wifi = callerContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

            when {
                Build.VERSION.SDK_INT >= 30 -> {
                    val method = WifiManager::class.java.getMethod(
                        "allowAutojoinGlobal",
                        Boolean::class.javaPrimitiveType,
                    )
                    method.invoke(wifi, allow)
                    if (Build.VERSION.SDK_INT >= 33) {
                        val deadline = SystemClock.elapsedRealtime() + 2_000L
                        var confirmed = false
                        while (SystemClock.elapsedRealtime() < deadline) {
                            val result = CompletableFuture<Boolean>()
                            wifi.queryAutojoinGlobal({ it.run() }) { result.complete(it) }
                            if (result.get(1, TimeUnit.SECONDS) == allow) {
                                confirmed = true
                                break
                            }
                            Thread.sleep(50)
                        }
                        check(confirmed) { "queryAutojoinGlobal did not confirm $allow within 2s" }
                    }
                    println("WIFI_SCAN_HELPER_OK uid=$uid sdk=${Build.VERSION.SDK_INT} allow=$allow")
                }
                Build.VERSION.SDK_INT in 26..29 -> {
                    val method = WifiManager::class.java.getMethod(
                        "enableWifiConnectivityManager",
                        Boolean::class.javaPrimitiveType,
                    )
                    method.invoke(wifi, allow)
                    println("WIFI_SCAN_HELPER_OK uid=$uid sdk=${Build.VERSION.SDK_INT} allow=$allow")
                }
                else -> {
                    println("WIFI_SCAN_HELPER_OK uid=$uid sdk=${Build.VERSION.SDK_INT} allow=$allow (unsupported)")
                }
            }
            exitProcess(0)
        } catch (t: Throwable) {
            val root = t.cause ?: t
            System.err.println("WifiScanShellHelper failed: ${root.javaClass.simpleName}: ${root.message}")
            exitProcess(1)
        }
    }
}

