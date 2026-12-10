package dev.placeholder.running.tracking.heartrate

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import dev.placeholder.running.core.heartrate.HeartRateMeasurement
import dev.placeholder.running.core.heartrate.HeartRateSample
import dev.placeholder.running.core.heartrate.HeartRateSource
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

enum class HeartRateConnection { OFF, CONNECTING, CONNECTED }

/** True if the app may connect to Bluetooth devices (BLUETOOTH_CONNECT on Android 12+). */
fun canConnectBluetooth(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

/**
 * A paired strap or watch with the standard Heart Rate service (no brand-specific code).
 * Collecting [samples] connects; a dropout reconnects with growing pauses (2, 4, 8 … at most 30 s)
 * for as long as it is collected. Without the permission or Bluetooth, nothing is emitted.
 */
class BleHeartRateSource(private val context: Context, private val address: String) : HeartRateSource {
    private val mutableConnection = MutableStateFlow(HeartRateConnection.OFF)
    val connection: StateFlow<HeartRateConnection> = mutableConnection.asStateFlow()

    override val samples: Flow<HeartRateSample> = flow {
        var pause = 2_000L
        while (true) {
            var gotAny = false
            connectOnce().endAfterSilence(SILENCE_MILLIS).collect {
                gotAny = true
                emit(it)
            }
            mutableConnection.value = HeartRateConnection.OFF
            if (gotAny) pause = 2_000L
            delay(pause)
            pause = (pause * 2).coerceAtMost(30_000L)
        }
    }

    /** One GATT connection: emits readings until the device disconnects. */
    @SuppressLint("MissingPermission") // checked by canConnectBluetooth
    private fun connectOnce(): Flow<HeartRateSample> = callbackFlow {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (!canConnectBluetooth(context) || adapter == null || !adapter.isEnabled) {
            close()
            return@callbackFlow
        }
        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull() ?: run { close(); return@callbackFlow }
        mutableConnection.value = HeartRateConnection.CONNECTING
        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> gatt.discoverServices()
                    BluetoothProfile.STATE_DISCONNECTED -> close()
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                val ch = gatt.getService(UUID.fromString(HeartRateMeasurement.uuid(HeartRateMeasurement.SERVICE)))
                    ?.getCharacteristic(UUID.fromString(HeartRateMeasurement.uuid(HeartRateMeasurement.MEASUREMENT)))
                if (ch == null) {
                    Log.w(TAG, "No heart-rate service on the paired device")
                    close()
                    return
                }
                gatt.setCharacteristicNotification(ch, true)
                // The spec requires this descriptor. Without it, close: the reconnect loop in samples
                // takes over (R-06: a bare return left the strap in CONNECTING forever).
                val cccd = ch.getDescriptor(UUID.fromString(HeartRateMeasurement.uuid(HeartRateMeasurement.CLIENT_CONFIG))) ?: run {
                    Log.w(TAG, "No notification descriptor on the heart-rate characteristic")
                    close()
                    return
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    gatt.writeDescriptor(cccd)
                }
                mutableConnection.value = HeartRateConnection.CONNECTED
            }

            override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
                HeartRateMeasurement.parse(value)?.let { trySend(HeartRateSample(it, System.currentTimeMillis())) }
            }

            @Deprecated("Android 12 and lower")
            override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return // the other overload runs
                @Suppress("DEPRECATION")
                val value = characteristic.value ?: return
                HeartRateMeasurement.parse(value)?.let { trySend(HeartRateSample(it, System.currentTimeMillis())) }
            }
        }
        val gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        awaitClose {
            runCatching {
                gatt.disconnect()
                gatt.close()
            }
        }
    }

    private companion object {
        const val TAG = "BleHeartRate"

        /** No reading for this long while connected: reconnect. Straps send about once a second. */
        const val SILENCE_MILLIS = 30_000L
    }
}

/**
 * Ends normally when [this] emits nothing for [millis], cancelling it (for a GATT connection:
 * disconnect and close). A strap that stays connected but stops sending (R-06 follow-up) then
 * goes through the same reconnect loop as one that disconnects. Errors still arrive.
 */
internal fun <T> Flow<T>.endAfterSilence(millis: Long): Flow<T> = flow {
    coroutineScope {
        val upstream = this@endAfterSilence.buffer(Channel.UNLIMITED).produceIn(this)
        while (true) {
            val next = withTimeoutOrNull(millis) { upstream.receiveCatching() } ?: break
            if (next.isClosed) {
                next.exceptionOrNull()?.let { throw it }
                break
            }
            emit(next.getOrThrow())
        }
        upstream.cancel()
    }
}
