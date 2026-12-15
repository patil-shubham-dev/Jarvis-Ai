package com.jarvisai.app.core.security

import javax.inject.Inject
import javax.inject.Singleton

/**
 * A small, platform-free description of one visible screen element.
 *
 * The accessibility service maps its node tree into these signals so the
 * detection rules can be unit-tested without an Android device.
 */
data class ScreenSignal(
    val text: String = "",
    val contentDescription: String? = null,
    val className: String? = null,
    val isPassword: Boolean = false
)

data class ScreenSensitivity(
    val isSensitive: Boolean,
    val reason: String? = null
) {
    companion object {
        val Safe = ScreenSensitivity(false)
    }
}

/**
 * Detects screens that Jarvis must not read, capture, or upload.
 *
 * Rules are deliberately conservative: when the package or the visible text
 * looks like banking, credentials, a password field, a card form, or a
 * one-time code, Jarvis pauses and lets the user finish the step.
 */
@Singleton
class SensitiveScreenDetector @Inject constructor() {

    fun detect(packageName: String?, signals: List<ScreenSignal>): ScreenSensitivity {
        val pkg = packageName?.trim()?.lowercase().orEmpty()
        if (pkg == OWN_PACKAGE) return ScreenSensitivity.Safe

        sensitiveApps.firstOrNull { matchesPackage(pkg, it.prefix) }?.let { app ->
            return ScreenSensitivity(
                isSensitive = true,
                reason = "This looks like ${app.label}. Jarvis does not read or capture this screen."
            )
        }

        if (signals.any { it.isPassword }) {
            return ScreenSensitivity(
                isSensitive = true,
                reason = "This screen contains a password field. Jarvis will not read, type into, or capture it."
            )
        }

        val visibleText = buildString {
            signals.forEach { signal ->
                if (signal.text.isNotBlank()) append(signal.text).append('\n')
                if (!signal.contentDescription.isNullOrBlank()) {
                    append(signal.contentDescription).append('\n')
                }
                if (!signal.className.isNullOrBlank()) append(signal.className).append('\n')
            }
        }.lowercase()

        if (visibleText.isBlank()) return ScreenSensitivity.Safe

        sensitivePhrases.firstOrNull { it.pattern.containsMatchIn(visibleText) }?.let { phrase ->
            return ScreenSensitivity(
                isSensitive = true,
                reason = phrase.reason
            )
        }

        return ScreenSensitivity.Safe
    }

    private fun matchesPackage(packageName: String, prefix: String): Boolean {
        if (packageName.isEmpty()) return false
        return packageName == prefix || packageName.startsWith("$prefix.")
    }

    private data class SensitiveApp(val prefix: String, val label: String)

    private data class SensitivePhrase(val pattern: Regex, val reason: String)

    private companion object {
        const val OWN_PACKAGE = "com.jarvisai.app"

        val sensitiveApps = listOf(
            // Banking and payments
            SensitiveApp("com.chase", "a banking app"),
            SensitiveApp("com.bankofamerica", "a banking app"),
            SensitiveApp("com.wellsfargo", "a banking app"),
            SensitiveApp("com.citi", "a banking app"),
            SensitiveApp("com.usbank", "a banking app"),
            SensitiveApp("com.capitalone", "a banking app"),
            SensitiveApp("com.americanexpress", "a banking app"),
            SensitiveApp("com.discover", "a banking app"),
            SensitiveApp("com.paypal", "a payment app"),
            SensitiveApp("com.venmo", "a payment app"),
            SensitiveApp("com.squareup.cash", "a payment app"),
            SensitiveApp("com.google.android.apps.walletnfcrel", "a wallet app"),
            SensitiveApp("com.samsung.android.spay", "a payment app"),
            SensitiveApp("com.coinbase.android", "a cryptocurrency app"),
            SensitiveApp("com.binance.dev", "a cryptocurrency app"),
            SensitiveApp("com.kraken", "a cryptocurrency app"),
            SensitiveApp("com.robinhood", "an investment app"),
            SensitiveApp("com.revolut", "a banking app"),
            SensitiveApp("com.monzo", "a banking app"),
            SensitiveApp("com.n26", "a banking app"),
            SensitiveApp("com.phonepe", "a payment app"),
            SensitiveApp("com.google.android.apps.nbu.paisa.user", "a payment app"),
            SensitiveApp("net.one97.paytm", "a payment app"),
            SensitiveApp("com.sbi", "a banking app"),
            SensitiveApp("com.icicibank", "a banking app"),
            SensitiveApp("com.hdfcbank", "a banking app"),
            SensitiveApp("com.axisbank", "a banking app"),
            SensitiveApp("com.kotak", "a banking app"),
            SensitiveApp("com.wise", "a banking app"),
            SensitiveApp("com.sofi", "a banking app"),

            // Password managers and authenticators
            SensitiveApp("com.bitwarden", "a password manager"),
            SensitiveApp("com.lastpass", "a password manager"),
            SensitiveApp("com.onepassword", "a password manager"),
            SensitiveApp("com.dashlane", "a password manager"),
            SensitiveApp("com.keepersecurity", "a password manager"),
            SensitiveApp("com.enpass", "a password manager"),
            SensitiveApp("com.nordpass", "a password manager"),
            SensitiveApp("proton.android.pass", "a password manager"),
            SensitiveApp("com.google.android.apps.authenticator2", "an authenticator app"),
            SensitiveApp("com.microsoft.authenticator", "an authenticator app"),
            SensitiveApp("com.authy", "an authenticator app"),
            SensitiveApp("com.duosecurity.duomobile", "an authenticator app"),
            SensitiveApp("com.okta.android.auth", "an authenticator app")
        )

        val sensitivePhrases = listOf(
            SensitivePhrase(
                regex("enter your password", "enter password", "current password",
                    "confirm password", "create password", "passcode"),
                "This screen asks for a password or passcode. Jarvis will not read or type it."
            ),
            SensitivePhrase(
                regex("enter your pin", "confirm your pin", "enter pin", "upi pin"),
                "This screen asks for a PIN. Jarvis will not read or type it."
            ),
            SensitivePhrase(
                regex("one-time code", "one time code", "one-time password",
                    "verification code", "authentication code", "security code",
                    "two-factor", "two factor", "2fa", "otp"),
                "This screen asks for a verification code. Jarvis will not read or type it."
            ),
            SensitivePhrase(
                regex("card number", "cvv", "cvc", "seed phrase", "recovery phrase",
                    "private key"),
                "This screen contains payment or recovery credentials. Jarvis will not read or capture it."
            )
        )

        fun regex(vararg phrases: String): Regex = Regex(
            phrases.joinToString("|") { phrase ->
                "(?<![a-z0-9])${Regex.escape(phrase)}(?![a-z0-9])"
            },
            RegexOption.IGNORE_CASE
        )
    }
}
