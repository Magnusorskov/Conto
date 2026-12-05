package conto.backend.enablebanking

import org.springframework.boot.context.properties.ConfigurationProperties
import java.nio.file.Path

/**
 * Settings for the Enable Banking API, under `conto.enable-banking.*`.
 *
 * Put real values in an untracked `application-local.yml` or in environment variables
 * (CONTO_ENABLEBANKING_APPLICATIONID, CONTO_ENABLEBANKING_PRIVATEKEYPATH).
 */
@ConfigurationProperties("conto.enable-banking")
data class EnableBankingProperties(
    /** Application id from the Enable Banking Control Panel. Also the JWT `kid`. */
    val applicationId: String = "",
    /** Path to the PKCS#8 private key (.pem) downloaded when the application was registered. */
    val privateKeyPath: Path? = null,
    val baseUrl: String = "https://api.enablebanking.com",
)
