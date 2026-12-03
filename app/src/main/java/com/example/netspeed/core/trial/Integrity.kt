package com.example.netspeed.core.trial

import android.content.Context
import android.provider.Settings
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Signatures for the locally stored trial counter (device bound) and for the record kept in Bazaar's cloud. */
object Integrity {
    private const val SALT = "dn|x4#Qe!9m|Tz7&Lw2-k8"

    private fun hex(b: ByteArray): String {
        val sb = StringBuilder()
        for (x in b) sb.append(String.format("%02x", x))
        return sb.toString()
    }

    private fun hmac(key: String, data: String): String {
        val keyBytes = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(keyBytes, "HmacSHA256"))
        return hex(m.doFinal(data.toByteArray(Charsets.UTF_8)))
    }

    /** Account-bound signature (no device id): used for the record stored in Bazaar's cloud storage. */
    fun macPlain(data: String): String = hmac("$SALT|cloud", data)

    /** Device-bound signature: used for the local copy of the counter. */
    fun mac(ctx: Context, data: String): String {
        val id = try {
            Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID) ?: "x"
        } catch (e: Exception) {
            "x"
        }
        return hmac("$id|${ctx.packageName}|$SALT", data)
    }
}
