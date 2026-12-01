
package com.example.cardiagdashboard

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.widget.*
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private val adapter: BluetoothAdapter? =
        BluetoothAdapter.getDefaultAdapter()

    private var socket: BluetoothSocket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    @Volatile
    private var connected = false

    private lateinit var status: TextView
    private lateinit var rpm: TextView
    private lateinit var speed: TextView
    private lateinit var temp: TextView
    private lateinit var throttle: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUI()
    }

    private fun buildUI() {

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(30, 30, 30, 30)
            setBackgroundColor(Color.rgb(12, 18, 28))
        }

        status = text("CarDiag Dashboard", 26)
        rpm = text("RPM\n---", 30)
        speed = text("SPEED\n--- km/h", 30)
        temp = text("ENGINE TEMP\n--- °C", 22)
        throttle = text("THROTTLE\n--- %", 22)

        val connectButton = Button(this).apply {
            text = "CONNECT OBD2"
            textSize = 20f
        }

        val disconnectButton = Button(this).apply {
            text = "DISCONNECT"
        }

        layout.addView(status)
        layout.addView(rpm)
        layout.addView(speed)
        layout.addView(temp)
        layout.addView(throttle)
        layout.addView(connectButton)
        layout.addView(disconnectButton)

        setContentView(layout)

        connectButton.setOnClickListener {
            requestBluetoothPermission()
        }

        disconnectButton.setOnClickListener {
            disconnect()
        }
    }

    private fun text(value: String, size: Int): TextView {
        return TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(10, 20, 10, 20)
        }
    }

    private fun requestBluetoothPermission() {

        if (Build.VERSION.SDK_INT >= 31) {

            if (checkSelfPermission(
                    Manifest.permission.BLUETOOTH_CONNECT
                ) != PackageManager.PERMISSION_GRANTED
            ) {

                requestPermissions(
                    arrayOf(
                        Manifest.permission.BLUETOOTH_CONNECT
                    ),
                    100
                )

                return
            }
        }

        chooseDevice()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {

        super.onRequestPermissionsResult(
            requestCode,
            permissions,
            grantResults
        )

        if (requestCode == 100 &&
            grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        ) {
            chooseDevice()
        } else {
            status.text = "Bluetooth permission denied"
        }
    }

    private fun chooseDevice() {

        if (adapter == null) {
            status.text = "Bluetooth not supported"
            return
        }

        if (!adapter.isEnabled) {
            status.text = "Enable Bluetooth first"
            return
        }

        val devices: List<BluetoothDevice>

        try {
            devices = adapter.bondedDevices.toList()
        } catch (e: SecurityException) {
            status.text = "Bluetooth permission error"
            return
        }

        if (devices.isEmpty()) {
            status.text = "Pair OBD2 in Bluetooth settings"
            return
        }

        val names = devices.map {
            "${it.name ?: "Unknown"} (${it.address})"
        }

        AlertDialog.Builder(this)
            .setTitle("Select OBD2")
            .setItems(names.toTypedArray()) { _, index ->
                connectDevice(devices[index])
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun connectDevice(device: BluetoothDevice) {

        status.text = "Connecting..."

        thread {

            try {

                val uuid = UUID.fromString(
                    "00001101-0000-1000-8000-00805F9B34FB"
                )

                val s = device.createRfcommSocketToServiceRecord(uuid)

                s.connect()

                socket = s
                input = s.inputStream
                output = s.outputStream

                connected = true

                runOnUiThread {
                    status.text = "OBD2 Connected"
                }

                initializeOBD()
                startReading()

            } catch (e: Exception) {

                connected = false

                runOnUiThread {
                    status.text = "Connection failed"
                }
            }
        }
    }

    private fun sendCommand(command: String): String {

        try {

            output?.write((command + "\r").toByteArray())
            output?.flush()

            val result = StringBuilder()
            val deadline = System.currentTimeMillis() + 2000

            while (System.currentTimeMillis() < deadline) {

                if (input?.available() ?: 0 > 0) {

                    val char = input!!.read().toChar()

                    if (char == '>') break

                    result.append(char)
                }
            }

            return result.toString()
                .replace("\r", "")
                .replace("\n", "")
                .replace(" ", "")
                .uppercase()

        } catch (e: Exception) {
            return ""
        }
    }

    private fun initializeOBD() {

        sendCommand("ATZ")
        sendCommand("ATE0")
        sendCommand("ATL0")
        sendCommand("ATS0")
        sendCommand("ATSP0")
    }

    private fun startReading() {

        thread {

            while (connected) {

                val r = sendCommand("010C")
                val s = sendCommand("010D")
                val t = sendCommand("0105")
                val g = sendCommand("0111")

                val rpmValue = parseRPM(r)
                val speedValue = parseSpeed(s)
                val tempValue = parseTemp(t)
                val throttleValue = parseThrottle(g)

                runOnUiThread {

                    rpm.text = "RPM\n${rpmValue ?: "---"}"

                    speed.text =
                        "SPEED\n${speedValue ?: "---"} km/h"

                    temp.text =
                        "ENGINE TEMP\n${tempValue ?: "---"} °C"

                    throttle.text =
                        "THROTTLE\n${throttleValue ?: "---"} %"
                }

                Thread.sleep(1000)
            }
        }
    }

    private fun findPID(data: String, pid: String): List<Int> {

        val cleaned = data.uppercase()
            .replace(" ", "")
            .replace("\r", "")
            .replace("\n", "")

        val index = cleaned.indexOf(pid)

        if (index < 0) return emptyList()

        val payload = cleaned.substring(index + pid.length)

        val result = mutableListOf<Int>()

        var i = 0

        while (i + 2 <= payload.length) {

            val hex = payload.substring(i, i + 2)

            val value = hex.toIntOrNull(16) ?: break

            result.add(value)

            i += 2
        }

        return result
    }

    private fun parseRPM(data: String): Int? {

        val bytes = findPID(data, "410C")

        if (bytes.size < 2) return null

        return (bytes[0] * 256 + bytes[1]) / 4
    }

    private fun parseSpeed(data: String): Int? {

        val bytes = findPID(data, "410D")

        if (bytes.isEmpty()) return null

        return bytes[0]
    }

    private fun parseTemp(data: String): Int? {

        val bytes = findPID(data, "4105")

        if (bytes.isEmpty()) return null

        return bytes[0] - 40
    }

    private fun parseThrottle(data: String): Int? {

        val bytes = findPID(data, "4111")

        if (bytes.isEmpty()) return null

        return bytes[0] * 100 / 255
    }

    private fun disconnect() {

        connected = false

        try {
            socket?.close()
        } catch (_: Exception) {
        }

        socket = null
        input = null
        output = null

        status.text = "Disconnected"
    }

    override fun onDestroy() {

        disconnect()

        super.onDestroy()
    }
}
