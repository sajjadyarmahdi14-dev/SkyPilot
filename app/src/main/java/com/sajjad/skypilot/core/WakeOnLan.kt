package com.sajjad.skypilot.core

import android.content.Context
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

data class WolPcProfile(
    val name: String = "My PC",
    val macAddress: String = "",
    val broadcastIp: String = "255.255.255.255",
    val port: Int = 9
)

/**
 * Zero-dependency Wake-on-LAN 102-byte UDP magic packet builder, MAC validator, and sender.
 */
object WakeOnLan {

    private const val PREFS_NAME = "skypilot_wol"
    private const val KEY_NAME = "pc_name"
    private const val KEY_MAC = "pc_mac"
    private const val KEY_BROADCAST = "pc_broadcast"
    private const val KEY_PORT = "pc_port"

    private val MAC_CLEAN_REGEX = Regex("""^[0-9A-Fa-f]{12}$""")

    fun normalizeMac(rawMac: String): String {
        return rawMac.trim().replace(":", "").replace("-", "").replace(".", "")
    }

    fun isValidMac(rawMac: String): Boolean {
        return MAC_CLEAN_REGEX.matches(normalizeMac(rawMac))
    }

    fun buildMagicPacket(rawMac: String): ByteArray {
        val clean = normalizeMac(rawMac)
        require(MAC_CLEAN_REGEX.matches(clean)) { "Invalid MAC address: $rawMac" }

        val macBytes = ByteArray(6) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }

        val packet = ByteArray(6 + 16 * 6) // Always 102 bytes
        for (i in 0 until 6) {
            packet[i] = 0xFF.toByte()
        }
        for (rep in 0 until 16) {
            System.arraycopy(macBytes, 0, packet, 6 + rep * 6, 6)
        }
        return packet
    }

    fun sendMagicPacket(profile: WolPcProfile): Result<String> {
        return try {
            val bytes = buildMagicPacket(profile.macAddress)
            val address = InetAddress.getByName(profile.broadcastIp.ifBlank { "255.255.255.255" })
            val port = profile.port.coerceIn(1, 65535)
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.send(DatagramPacket(bytes, bytes.size, address, port))
            }
            Result.success("Sent 102-byte Wake-on-LAN packet to ${profile.name}")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun loadProfile(context: Context): WolPcProfile {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return WolPcProfile(
            name = prefs.getString(KEY_NAME, "My PC") ?: "My PC",
            macAddress = prefs.getString(KEY_MAC, "") ?: "",
            broadcastIp = prefs.getString(KEY_BROADCAST, "255.255.255.255") ?: "255.255.255.255",
            port = prefs.getInt(KEY_PORT, 9)
        )
    }

    fun saveProfile(context: Context, profile: WolPcProfile) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_NAME, profile.name.trim().ifBlank { "My PC" })
            .putString(KEY_MAC, profile.macAddress.trim())
            .putString(KEY_BROADCAST, profile.broadcastIp.trim().ifBlank { "255.255.255.255" })
            .putInt(KEY_PORT, profile.port.coerceIn(1, 65535))
            .apply()
    }
}
