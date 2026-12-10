package dev.placeholder.running.tracking.heartrate

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import dev.placeholder.running.core.heartrate.HeartRateMeasurement
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.util.UUID

/** A device that advertises the standard Heart Rate service. */
data class FoundDevice(val address: String, val name: String?, val rssi: Int)

/** Permissions the pairing screen asks for before scanning. */
fun scanPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION) // Android 8-11 need location for BLE scans
    }

fun canScan(context: Context): Boolean = scanPermissions().all {
    ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
}

/** True if the phone has Bluetooth LE and it is switched on. */
fun bluetoothOn(context: Context): Boolean = context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true

/**
 * Scans only for devices advertising the Heart Rate service (filter on 0x180D), only while
 * collected, i.e. while the pairing screen is visible (Android 10-11 forbid it in the background
 * without background location, which the app never asks for).
 */
@SuppressLint("MissingPermission") // canScan is checked first
fun scanHeartRateDevices(context: Context): Flow<FoundDevice> = callbackFlow {
    val scanner = context.getSystemService(BluetoothManager::class.java)?.adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
    if (scanner == null || !canScan(context)) {
        close()
        return@callbackFlow
    }
    val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            trySend(FoundDevice(result.device.address, result.scanRecord?.deviceName ?: result.device.name, result.rssi))
        }

        override fun onScanFailed(errorCode: Int) {
            close(IllegalStateException("Bluetooth scan failed: $errorCode"))
        }
    }
    val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(UUID.fromString(HeartRateMeasurement.uuid(HeartRateMeasurement.SERVICE)))).build()
    scanner.startScan(listOf(filter), ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
    awaitClose { runCatching { scanner.stopScan(callback) } }
}
