package com.chmouel.liseur.drive

import com.chmouel.liseur.data.CanonicalJson
import java.security.MessageDigest
import java.util.UUID
import org.json.JSONObject

/**
 * Deterministic canonical JSON serializer and SHA-256 fingerprint helpers
 * matching `docs/DRIVE_SYNC.md` §1.2–1.3.
 */
internal object DriveCanonicalJson {

    private const val HEX_CHARS = "0123456789abcdef"

    fun encode(value: Any?): String = CanonicalJson.encode(value)
    fun formatDouble(value: Double): String = CanonicalJson.formatDouble(value)
    fun canonicalizeJsonString(raw: String): String = CanonicalJson.canonicalizeJsonString(raw)

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return buildString(digest.size * 2) {
            for (byte in digest) {
                val unsigned = byte.toInt() and 0xff
                append(HEX_CHARS[unsigned ushr 4])
                append(HEX_CHARS[unsigned and 0x0f])
            }
        }
    }

    fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))

    /** `sha256Hex(canonicalJson({"op":"put","body":<bodyObject>}))` */
    fun contentFp(bodyObject: Map<String, Any?>): String = sha256Hex(
        encode(
            mapOf(
                "op" to DriveRecordState.OP_PUT,
                "body" to bodyObject,
            ),
        ),
    )

    /** `sha256Hex(canonicalJson({"op":"put","body":<jsonObject>}))` */
    fun contentFp(bodyJson: JSONObject): String = sha256Hex(
        encode(
            mapOf(
                "op" to DriveRecordState.OP_PUT,
                "body" to bodyJson,
            ),
        ),
    )

    fun putFp(body: Any, hlc: String): String = sha256Hex(
        encode(mapOf("op" to DriveRecordState.OP_PUT, "body" to body, "hlc" to hlc)),
    )

    fun reviveFp(deleteFp: String, restoreFp: String): String = sha256Hex(
        encode(mapOf("op" to "revive", "delFp" to deleteFp, "restoreFp" to restoreFp)),
    )

    /** `sha256Hex(canonicalJson({"op":"del","d":<domain>,"k":<key>,"hlc":<hlc>}))` */
    fun delFp(domain: String, key: String, hlc: String): String = sha256Hex(
        encode(
            mapOf(
                "op" to DriveRecordState.OP_DEL,
                "d" to domain,
                "k" to key,
                "hlc" to hlc,
            ),
        ),
    )

    /** `sha256Hex(canonicalJson({"op":"resolve","outcome":<outcome>,"resolvedFps":<sorted>,"hlc":<hlc>,"body":<bodyOrNull>}))` */
    fun resolveFp(
        outcome: String,
        resolvedFps: Collection<String>,
        hlc: String,
        body: Any?,
    ): String = sha256Hex(
        encode(
            mapOf(
                "op" to DriveRecordState.OP_RESOLVE,
                "outcome" to outcome,
                "resolvedFps" to resolvedFps.distinct().sorted(),
                "hlc" to hlc,
                "body" to body,
            ),
        ),
    )

    /** `sha256Hex("$domain|$recordKey|${minOf(fpA, fpB)}|${maxOf(fpA, fpB)}")` */
    fun conflictId(domain: String, recordKey: String, fpA: String, fpB: String): String {
        val low = minOf(fpA, fpB)
        val high = maxOf(fpA, fpB)
        return sha256Hex("$domain|$recordKey|$low|$high")
    }

    /** Deterministic `batchId` per `(deviceId, seq)` for `appProperties.batchId` deduplication. */
    fun batchId(deviceId: String, seq: Long): String =
        UUID.nameUUIDFromBytes("batch|$deviceId|$seq".toByteArray(Charsets.UTF_8)).toString()

}
