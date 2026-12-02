package com.attoai.app.core

/**
 * Pure policy for resolving the active Gemini API key with strict debug-only fallback.
 * Release builds (isDebugBuild = false) NEVER use a build-time embedded key.
 */
object ApiKeyResolutionPolicy {

    data class ResolvedKey(
        val key: String?,
        val isFromDebugBuild: Boolean
    )

    fun resolve(
        storedUserKey: String?,
        userExplicitlyCleared: Boolean,
        isDebugBuild: Boolean,
        debugBuildKey: String
    ): ResolvedKey {
        val userKey = storedUserKey?.trim().orEmpty()
        if (userKey.isNotEmpty()) {
            return ResolvedKey(key = userKey, isFromDebugBuild = false)
        }
        if (isDebugBuild && !userExplicitlyCleared) {
            val dbg = debugBuildKey.trim()
            if (dbg.isNotEmpty()) {
                return ResolvedKey(key = dbg, isFromDebugBuild = true)
            }
        }
        return ResolvedKey(key = null, isFromDebugBuild = false)
    }

    fun maskedHint(resolved: ResolvedKey): String {
        val k = resolved.key ?: return "ยังไม่ได้ใส่คีย์"
        val masked = if (k.length <= 8) "••••••••" else "${k.take(4)}••••${k.takeLast(4)}"
        return if (resolved.isFromDebugBuild) "$masked (ฝังใน Debug)" else masked
    }
}
