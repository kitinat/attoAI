package com.attoai.app

import com.attoai.app.core.ApiKeyResolutionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiKeyResolutionPolicyTest {

    @Test
    fun debugBuildFallsBackToDebugKeyWhenUserHasNotSavedOrCleared() {
        val res = ApiKeyResolutionPolicy.resolve(
            storedUserKey = null,
            userExplicitlyCleared = false,
            isDebugBuild = true,
            debugBuildKey = "TEST_DEBUG_KEY_12345678"
        )
        assertEquals("TEST_DEBUG_KEY_12345678", res.key)
        assertTrue(res.isFromDebugBuild)
        val hint = ApiKeyResolutionPolicy.maskedHint(res)
        assertTrue(hint.startsWith("TEST"))
        assertTrue(hint.endsWith("5678 (ฝังใน Debug)"))
        assertFalse(hint.contains("DEBUG_KEY"))
    }

    @Test
    fun userSavedKeyOverridesDebugBuildKey() {
        val res = ApiKeyResolutionPolicy.resolve(
            storedUserKey = "USER_CUSTOM_KEY_9999",
            userExplicitlyCleared = false,
            isDebugBuild = true,
            debugBuildKey = "TEST_DEBUG_KEY_12345678"
        )
        assertEquals("USER_CUSTOM_KEY_9999", res.key)
        assertFalse(res.isFromDebugBuild)
        assertFalse(ApiKeyResolutionPolicy.maskedHint(res).contains("Debug"))
    }

    @Test
    fun explicitClearDisablesDebugFallbackUntilUserSavesNewKey() {
        val res = ApiKeyResolutionPolicy.resolve(
            storedUserKey = null,
            userExplicitlyCleared = true,
            isDebugBuild = true,
            debugBuildKey = "TEST_DEBUG_KEY_12345678"
        )
        assertNull(res.key)
        assertFalse(res.isFromDebugBuild)
        assertEquals("ยังไม่ได้ใส่คีย์", ApiKeyResolutionPolicy.maskedHint(res))
    }

    @Test
    fun releaseBuildNeverUsesDebugEmbeddedKey() {
        val res = ApiKeyResolutionPolicy.resolve(
            storedUserKey = null,
            userExplicitlyCleared = false,
            isDebugBuild = false,
            debugBuildKey = "SHOULD_NEVER_BE_USED_9999"
        )
        assertNull(res.key)
        assertFalse(res.isFromDebugBuild)
    }
}
