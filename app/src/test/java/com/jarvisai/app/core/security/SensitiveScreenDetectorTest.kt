package com.jarvisai.app.core.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveScreenDetectorTest {

    private val detector = SensitiveScreenDetector()

    @Test
    fun `jarvis own screens are never sensitive`() {
        val result = detector.detect(
            "com.jarvisai.app",
            listOf(ScreenSignal(text = "Enter your password"))
        )
        assertFalse(result.isSensitive)
    }

    @Test
    fun `banking and payment packages are sensitive`() {
        assertTrue(detector.detect("com.paypal", emptyList()).isSensitive)
        assertTrue(detector.detect("com.paypal.android", emptyList()).isSensitive)
        assertTrue(detector.detect("com.google.android.apps.nbu.paisa.user", emptyList()).isSensitive)
    }

    @Test
    fun `password managers are sensitive`() {
        assertTrue(detector.detect("com.bitwarden", emptyList()).isSensitive)
        assertTrue(detector.detect("com.onepassword", emptyList()).isSensitive)
    }

    @Test
    fun `password fields are sensitive`() {
        val result = detector.detect(
            "com.android.settings",
            listOf(ScreenSignal(text = "", isPassword = true))
        )
        assertTrue(result.isSensitive)
    }

    @Test
    fun `one-time code screens are sensitive`() {
        val result = detector.detect(
            "com.whatsapp",
            listOf(ScreenSignal(text = "Your verification code is 123456"))
        )
        assertTrue(result.isSensitive)
    }

    @Test
    fun `card entry screens are sensitive`() {
        val result = detector.detect(
            "com.android.chrome",
            listOf(ScreenSignal(text = "Card number"), ScreenSignal(text = "CVV"))
        )
        assertTrue(result.isSensitive)
    }

    @Test
    fun `ordinary chat text is not sensitive`() {
        val result = detector.detect(
            "com.whatsapp",
            listOf(
                ScreenSignal(text = "Alex"),
                ScreenSignal(text = "See you at 8"),
                ScreenSignal(text = "Type a message")
            )
        )
        assertFalse(result.isSensitive)
    }

    @Test
    fun `short words are matched as whole words only`() {
        val result = detector.detect(
            "com.spotify.music",
            listOf(ScreenSignal(text = "Spotify"))
        )
        assertFalse(result.isSensitive)
    }

    @Test
    fun `pin prompt is sensitive`() {
        val result = detector.detect(
            "com.android.settings",
            listOf(ScreenSignal(text = "Enter your PIN"))
        )
        assertTrue(result.isSensitive)
    }
}
