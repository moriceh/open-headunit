package com.andrerinas.openheadunit.connection.wifi.scan

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Looper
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
            val activityThreadClass = Class.forName("android.app.ActivityThread")
            val activityThread = activityThreadClass.getMethod("systemMain").invoke(null)
            val systemContext = activityThreadClass
                .getMethod("getSystemContext")
                .invoke(activityThread) as Context
            val shellContext = runCatching {
                systemContext.createPackageContext("com.android.shell", 0)
            }.getOrDefault(systemContext)
            val wifi = shellContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

            when {
                Build.VERSION.SDK_INT >= 30 -> {
                    val method = WifiManager::class.java.getMethod(
                        "allowAutojoinGlobal",
                        Boolean::class.javaPrimitiveType,
                    )
                    method.invoke(wifi, allow)
                    println("allowAutojoinGlobal($allow) ok")
                }
                Build.VERSION.SDK_INT in 26..29 -> {
                    val method = WifiManager::class.java.getMethod(
                        "enableWifiConnectivityManager",
                        Boolean::class.javaPrimitiveType,
                    )
                    method.invoke(wifi, allow)
                    println("enableWifiConnectivityManager($allow) ok")
                }
                else -> {
                    println("unsupported sdk ${Build.VERSION.SDK_INT}")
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

