package com.pcconnect.android.network

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.io.IOException
import java.util.UUID

data class BluetoothBondedPc(
    val name: String,
    val address: String,
)

sealed interface BluetoothQueryResult {
    data class Ready(val devices: List<BluetoothBondedPc>) : BluetoothQueryResult
    data object PermissionRequired : BluetoothQueryResult
    data class Unavailable(val reason: String) : BluetoothQueryResult
}

object BluetoothTransportHelper {
    val SERVICE_UUID: UUID = UUID.fromString("7A4C8E12-4F9B-4C7A-9E3A-1F2D8B6C5A01")

    fun requiredRuntimePermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        } else {
            emptyArray()
        }

    fun hasBluetoothPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT,
        ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun loadBondedDevices(context: Context): BluetoothQueryResult {
        if (!hasBluetoothPermission(context)) {
            return BluetoothQueryResult.PermissionRequired
        }
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter = manager?.adapter
            ?: return BluetoothQueryResult.Unavailable("Bluetooth hardware is not available on this device.")
        if (!adapter.isEnabled) {
            return BluetoothQueryResult.Unavailable("Bluetooth is turned off. Turn on Bluetooth and try again.")
        }

        val bonded = adapter.bondedDevices
            .orEmpty()
            .filter { it.type != BluetoothDevice.DEVICE_TYPE_LE }
            .map { device ->
                BluetoothBondedPc(
                    name = device.name?.takeIf(String::isNotBlank) ?: device.address,
                    address = device.address,
                )
            }
            .sortedBy { it.name.lowercase() }

        return BluetoothQueryResult.Ready(bonded)
    }

    @SuppressLint("MissingPermission")
    fun connectRfcommSocket(context: Context, address: String): BluetoothSocket {
        if (!hasBluetoothPermission(context)) {
            throw IOException("Bluetooth permission is required.")
        }
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = manager?.adapter ?: throw IOException("Bluetooth adapter unavailable.")
        if (!adapter.isEnabled) {
            throw IOException("Bluetooth is turned off.")
        }

        val device = adapter.getRemoteDevice(address)
        val socket = device.createRfcommSocketToServiceRecord(SERVICE_UUID)
        try {
            if (adapter.isDiscovering) {
                adapter.cancelDiscovery()
            }
        } catch (_: SecurityException) {
            // Ignore if BLUETOOTH_SCAN wasn't granted separately.
        }
        socket.connect()
        return socket
    }
}
