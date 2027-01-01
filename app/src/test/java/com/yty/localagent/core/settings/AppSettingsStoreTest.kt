package com.yty.localagent.core.settings

import com.yty.localagent.core.llm.LlmLimits
import org.junit.Assert.assertEquals
import org.junit.Test

/** 只测纯函数，不碰 Android Context；非法 prefs 值必须回落，避免把 KV cache 拉爆。 */
class AppSettingsStoreTest {

    @Test
    fun contextTokensAcceptOnlyKnownOptions() {
        LlmLimits.CONTEXT_TOKEN_OPTIONS.forEach { option ->
            assertEquals(option, AppSettingsStore.sanitizeContextTokens(option))
        }
        assertEquals(
            LlmLimits.DEFAULT_CONTEXT_TOKENS,
            AppSettingsStore.sanitizeContextTokens(1),
        )
        assertEquals(
            LlmLimits.DEFAULT_CONTEXT_TOKENS,
            AppSettingsStore.sanitizeContextTokens(16_384),
        )
    }

    @Test
    fun themeModeRoundTripsAndFallsBack() {
        ThemeMode.entries.forEach { mode ->
            assertEquals(mode, ThemeMode.fromStorage(mode.storageValue))
        }
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStorage("garbage"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStorage(null))
    }
}
