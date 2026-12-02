package com.attoai.app.car

import java.io.File
import java.security.MessageDigest

/**
 * Extracts the bridge dex that ships inside the APK (`assets/carbridge.dex`) into app-private
 * storage and refuses to use it unless the SHA-256 matches the build we packaged.
 *
 * Why the checksum: the asset is a binary that is later handed to `app_process`; a tampered or
 * stale copy must never be executed. A mismatch deletes nothing outside our own folder and is
 * reported to the caller instead of silently installing.
 *
 * Pure JVM (no Android imports) so it is covered by unit tests.
 */
object BridgeDexInstaller {

    const val ASSET_NAME = "carbridge.dex"
    const val DIR_NAME = "bridge"

    /**
     * SHA-256 of the dex currently packaged in app/src/main/assets/carbridge.dex
     * (snowlite-full.jar: BYD-whitelist permission wrapper + socket token auth + guardrails).
     */
    const val EXPECTED_SHA256 =
        "645edda0f7e43c03e5710a8948f427f364bdd0e88ef9501222bfe77cbb15c19f"

    sealed interface Result {
        data class Installed(val path: String, val bytes: Int, val sha256: String) : Result
        data class AlreadyPresent(val path: String, val sha256: String) : Result
        data class ChecksumMismatch(val expected: String, val actual: String) : Result
        data class Failed(val message: String) : Result
    }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun sha256(file: File): String? = runCatching { sha256(file.readBytes()) }.getOrNull()

    /**
     * Verifies [assetBytes] against [expectedSha256] first, then writes them to
     * `<filesDir>/bridge/carbridge.dex` (atomically, via a temp file) when the copy on disk is
     * missing or has a different hash.
     */
    fun install(
        assetBytes: ByteArray,
        filesDir: File,
        expectedSha256: String = EXPECTED_SHA256
    ): Result {
        val actual = sha256(assetBytes)
        if (!actual.equals(expectedSha256.trim(), ignoreCase = true)) {
            return Result.ChecksumMismatch(expectedSha256.lowercase(), actual)
        }

        val dir = File(filesDir, DIR_NAME)
        val target = File(dir, ASSET_NAME)
        if (target.isFile && sha256(target) == actual) {
            return Result.AlreadyPresent(target.absolutePath, actual)
        }

        return try {
            if (!dir.isDirectory && !dir.mkdirs()) {
                return Result.Failed("สร้างโฟลเดอร์ไม่ได้: ${dir.absolutePath}")
            }
            val temp = File(dir, "$ASSET_NAME.tmp")
            temp.writeBytes(assetBytes)
            val written = sha256(temp)
            if (written != actual) {
                temp.delete()
                return Result.Failed("เขียนไฟล์แล้วค่า SHA ไม่ตรง (ได้ $written)")
            }
            if (target.exists() && !target.delete()) {
                temp.delete()
                return Result.Failed("ลบไฟล์เดิมไม่ได้: ${target.absolutePath}")
            }
            if (!temp.renameTo(target)) {
                temp.delete()
                return Result.Failed("เปลี่ยนชื่อไฟล์ไม่ได้: ${target.absolutePath}")
            }
            Result.Installed(target.absolutePath, assetBytes.size, actual)
        } catch (e: Exception) {
            Result.Failed(e.message ?: e.javaClass.simpleName)
        }
    }
}
