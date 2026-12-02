package com.attoai.app.car

import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher

/**
 * Pure-JVM RSA-2048 keypair and Android ADB authentication encoder/signer.
 *
 * Uses Android's official ADB RSA key exchange (no permission bypass): the user must still
 * enable ADB debugging and tap "Allow" on the system prompt on the vehicle screen.
 */
class AdbCrypto(val keyPair: KeyPair) {

    /**
     * Signs the 20-byte random AUTH_TOKEN sent by `adbd`.
     *
     * `adbd` verifies with `RSA_verify(NID_sha1, token, 20, sig, ...)`, so the client signs
     * the DER-encoded SHA-1 DigestInfo prefix + 20-byte token with raw PKCS#1 v1.5 padding.
     */
    fun signToken(token: ByteArray): ByteArray {
        require(token.size == 20) { "ADB auth token must be 20 bytes, got ${token.size}" }
        val payload = ByteArray(SHA1_ASN1_PREFIX.size + token.size)
        System.arraycopy(SHA1_ASN1_PREFIX, 0, payload, 0, SHA1_ASN1_PREFIX.size)
        System.arraycopy(token, 0, payload, SHA1_ASN1_PREFIX.size, token.size)
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, keyPair.private)
        return cipher.doFinal(payload)
    }

    /**
     * Encodes the RSA-2048 public key into Android `adbd`'s 524-byte `RSAPublicKey` binary struct,
     * Base64-encoded with a NUL-terminated label (`"<base64> attoai@local\0"`).
     */
    fun encodeAdbPublicKeyPayload(label: String = "attoai@local"): ByteArray {
        val raw = encodeAdbPublicKeyStruct(keyPair.public as RSAPublicKey)
        val b64 = Base64.getEncoder().encodeToString(raw)
        return "$b64 $label\u0000".toByteArray(Charsets.UTF_8)
    }

    /** Short colon-separated SHA-256 fingerprint for display in UI/diagnostics. */
    fun fingerprint(): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(keyPair.public.encoded)
        return digest.take(8).joinToString(":") { "%02X".format(it) }
    }

    companion object {
        private const val PRIVATE_KEY_FILE = "adb_key.pkcs8"
        private const val PUBLIC_KEY_FILE = "adb_key.pub.x509"
        private const val RSA_KEY_BITS = 2048
        private const val RSA_KEY_BYTES = RSA_KEY_BITS / 8
        private const val RSA_KEY_WORDS = RSA_KEY_BYTES / 4
        const val ADB_PUBKEY_STRUCT_BYTES = 4 + 4 + RSA_KEY_BYTES + RSA_KEY_BYTES + 4 // 524 bytes

        // ASN.1 DER DigestInfo prefix for SHA-1 (15 bytes)
        private val SHA1_ASN1_PREFIX = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
            0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
        )

        fun generate(): AdbCrypto {
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(RSA_KEY_BITS)
            return AdbCrypto(kpg.generateKeyPair())
        }

        /**
         * Loads an existing RSA-2048 keypair from [keyDir], or generates and persists a new one.
         * Persisting the keypair lets "Always allow from this computer" work across app restarts.
         */
        fun loadOrCreate(keyDir: File): AdbCrypto {
            val privFile = File(keyDir, PRIVATE_KEY_FILE)
            val pubFile = File(keyDir, PUBLIC_KEY_FILE)
            if (privFile.isFile && pubFile.isFile) {
                val loaded = runCatching {
                    val kf = KeyFactory.getInstance("RSA")
                    val priv = kf.generatePrivate(PKCS8EncodedKeySpec(privFile.readBytes()))
                    val pub = kf.generatePublic(X509EncodedKeySpec(pubFile.readBytes()))
                    AdbCrypto(KeyPair(pub, priv))
                }.getOrNull()
                if (loaded != null) return loaded
            }

            if (!keyDir.isDirectory) keyDir.mkdirs()
            val fresh = generate()
            privFile.writeBytes(fresh.keyPair.private.encoded)
            pubFile.writeBytes(fresh.keyPair.public.encoded)
            privFile.setReadable(false, false)
            privFile.setReadable(true, true)
            privFile.setWritable(false, false)
            privFile.setWritable(true, true)
            return fresh
        }

        fun encodeAdbPublicKeyStruct(pubKey: RSAPublicKey): ByteArray {
            val modulus = pubKey.modulus
            require(modulus.bitLength() == RSA_KEY_BITS) {
                "Expected $RSA_KEY_BITS-bit RSA modulus, got ${modulus.bitLength()}"
            }
            val r32 = BigInteger.ONE.shiftLeft(32)
            val n0inv = r32.subtract(modulus.modInverse(r32)).mod(r32).toInt()
            val r = BigInteger.ONE.shiftLeft(RSA_KEY_BITS)
            val rr = r.multiply(r).mod(modulus)

            val buf = ByteBuffer.allocate(ADB_PUBKEY_STRUCT_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(RSA_KEY_WORDS)
            buf.putInt(n0inv)
            buf.put(toLittleEndianUnsigned(modulus, RSA_KEY_BYTES))
            buf.put(toLittleEndianUnsigned(rr, RSA_KEY_BYTES))
            buf.putInt(pubKey.publicExponent.toInt())
            return buf.array()
        }

        private fun toLittleEndianUnsigned(value: BigInteger, size: Int): ByteArray {
            val bigEndian = value.toByteArray()
            val out = ByteArray(size)
            // Copy from LSB (end of bigEndian) to index 0..size-1 of out
            var src = bigEndian.size - 1
            var dst = 0
            while (src >= 0 && dst < size) {
                out[dst] = bigEndian[src]
                src--
                dst++
            }
            return out
        }
    }
}
