package com.example.net_switch.priv

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.util.Base64
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

enum class PrivilegeMode { USB, NONE }

private const val PORT = 38479
private const val PING = 0
private const val GET = 1
private const val SET = 2
private val loopback = InetAddress.getByName("127.0.0.1")
private fun nonce() = ByteArray(32).also { SecureRandom().nextBytes(it) }
private fun ByteArray.sign(vararg parts: ByteArray): ByteArray {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(this, "HmacSHA256"))
    parts.forEach { mac.update(it) }
    return mac.doFinal()
}

private fun DataInputStream.block(size: Int = 32) = ByteArray(size).also { readFully(it) }

// Only the Android shell can establish a session. Never expose the key in an intent or log.
class SessionProvider : ContentProvider() {
    override fun onCreate() = true
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        check(Binder.getCallingUid() == 2000 && method == "start")
        val key = Base64.encodeToString(nonce(), Base64.NO_WRAP)
        check(requireNotNull(context).getSharedPreferences("usb", 0).edit().putString("key", key).commit())
        return Bundle().apply { putString("session", key) }
    }
    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = null
    override fun getType(u: Uri) = null
    override fun insert(u: Uri, v: ContentValues?) = null
    override fun delete(u: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}

/** Started from the installed APK by the owner via USB debugging. */
object NetworkHelper {
    @JvmStatic fun main(args: Array<String>) {
        check(android.os.Process.myUid() == 2000)
        val apk = File(requireNotNull(System.getenv("CLASSPATH")))
        ServerSocket(PORT, 8, loopback).use { server ->
            val reply = ShellRunner.run(listOf("content", "call", "--user", "0", "--uri",
                "content://com.example.net_switch.usb", "--method", "start"))
            val encoded = Regex("session=([A-Za-z0-9+/]{43}=)").find(reply.stdout)?.groupValues?.get(1)
                ?: error("Could not initialize USB session")
            val key = Base64.decode(encoded, Base64.NO_WRAP)
            while (apk.exists()) {
                server.accept().use { client ->
                    if (!apk.exists()) return
                    runCatching {
                        client.soTimeout = 2000
                        val input = DataInputStream(client.getInputStream())
                        val output = DataOutputStream(client.getOutputStream())
                        val challenge = nonce()
                        output.write(challenge)
                        val request = input.block(42)
                        val proof = key.sign(challenge, request)
                        check(MessageDigest.isEqual(proof, input.block()))
                        val data = ByteBuffer.wrap(request)
                        val operation = data.get().toInt()
                        val slot = data.get().toInt()
                        require(slot in 0..3)
                        val result = when (operation) {
                            PING -> ShellRunner.Output(0, "ready", "")
                            GET -> ShellRunner.run(NetworkModeLogic.getCommand(slot))
                            SET -> {
                                val mask = data.long
                                require(mask in 1L..0x1fffffL && (mask and NetworkBits.LTE) != 0L)
                                ShellRunner.run(NetworkModeLogic.setCommand(slot, mask))
                            }
                            else -> error("Unknown operation")
                        }.encode()
                        output.writeUTF(result)
                        output.write(key.sign(proof, result.toByteArray()))
                    }
                }
            }
        }
    }
}

class PrivilegeBridge(context: Context) {
    private val prefs = context.getSharedPreferences("usb", 0)
    private fun request(operation: Int, slot: Int = 0, mask: Long = 0): ShellRunner.Output = try {
        require(slot in 0..3)
        val key = Base64.decode(requireNotNull(prefs.getString("key", null)), Base64.NO_WRAP)
        Socket().use { socket ->
            socket.connect(InetSocketAddress(loopback, PORT), 1000)
            socket.soTimeout = 10000
            val input = DataInputStream(socket.getInputStream())
            val request = ByteBuffer.allocate(42).put(operation.toByte()).put(slot.toByte())
                .putLong(mask).put(nonce()).array()
            val proof = key.sign(input.block(), request)
            socket.getOutputStream().write(request + proof)
            val response = input.readUTF()
            check(MessageDigest.isEqual(key.sign(proof, response.toByteArray()), input.block()))
            ShellRunner.decode(response)
        }
    } catch (e: Exception) {
        ShellRunner.Output(-1, "", "USB helper unavailable. ${e.message}")
    }
    fun activePrivilegeMode() =
        if (Build.VERSION.SDK_INT >= 31 && request(PING).stdout == "ready") PrivilegeMode.USB
        else PrivilegeMode.NONE
    /** Reads the REASON_USER allowed-network-types mask for [slotIndex]. */
    fun readAllowedMask(slotIndex: Int, mode: PrivilegeMode = activePrivilegeMode()): Result<Long> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return Result.failure(UnsupportedOperationException("Requires Android 12 (API 31) or newer."))
        }
        if (mode == PrivilegeMode.NONE) {
            return Result.failure(SecurityException("The USB helper is required to read the network mode."))
        }
        val out = request(GET, slotIndex)
        return NetworkModeLogic.interpretGetResult(out.exitCode, out.stdout, out.stderr)
    }

    /** Writes [mask] and verifies it by reading it back from Telephony. */
    fun writeAllowedMask(slotIndex: Int, mask: Long, mode: PrivilegeMode = activePrivilegeMode()): Result<Long> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return Result.failure(UnsupportedOperationException("Requires Android 12 (API 31) or newer."))
        }
        if (mode == PrivilegeMode.NONE) {
            return Result.failure(SecurityException("The USB helper is required to change the network mode."))
        }
        val out = request(SET, slotIndex, mask)
        NetworkModeLogic.interpretSetResult(out.exitCode, out.stdout, out.stderr)
            .onFailure { return Result.failure(it) }

        val readBack = readAllowedMask(slotIndex, mode).getOrElse { return Result.failure(it) }
        // Some OEM builds normalise the stored mask; accept it if the mode matches.
        return if (readBack == mask || NetworkModeLogic.classify(readBack) == NetworkModeLogic.classify(mask)) {
            Result.success(readBack)
        } else {
            Result.failure(
                IllegalStateException(
                    "Telephony reported success but now allows " +
                        "${NetworkModeLogic.classify(readBack).label} (mask ${java.lang.Long.toBinaryString(readBack)})."
                )
            )
        }
    }
}
