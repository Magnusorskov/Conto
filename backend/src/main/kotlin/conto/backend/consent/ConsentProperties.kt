package conto.backend.consent

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** Settings for linking bank accounts, under `conto.consent.*`. */
@ConfigurationProperties("conto.consent")
data class ConsentProperties(
    /** Public URL of GET /bank/callback. Must also be registered as a redirect URL at the provider. */
    val redirectUrl: String = "http://localhost:8080/bank/callback",
    val bankName: String = "Nordea",
    val country: String = "DK",
    /** Requested consent length; the provider shortens it to what the bank allows (Nordea DK: 180 days). */
    val validity: Duration = Duration.ofDays(180),
    /** How long after starting a consent its callback is still accepted. */
    val callbackTimeout: Duration = Duration.ofMinutes(30),
)
