package conto.backend.enablebanking

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyFactory
import java.security.interfaces.RSAPrivateKey
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Clock
import java.time.Duration
import java.util.Base64
import java.util.Date

/**
 * Creates the JWT that authenticates every Enable Banking request:
 * RS256-signed, `kid` = application id, fixed `iss`/`aud`, lifetime at most 24 hours.
 */
class EnableBankingJwt(
    private val applicationId: String,
    private val privateKey: RSAPrivateKey,
    private val clock: Clock = Clock.systemUTC(),
    private val lifetime: Duration = Duration.ofHours(1),
) {
    init {
        require(lifetime <= Duration.ofHours(24)) { "Enable Banking rejects JWTs living longer than 24 hours" }
    }

    fun create(): String {
        val now = clock.instant()
        return JWT.create()
            .withKeyId(applicationId)
            .withIssuer("enablebanking.com")
            .withAudience("api.enablebanking.com")
            .withIssuedAt(Date.from(now))
            .withExpiresAt(Date.from(now.plus(lifetime)))
            .sign(Algorithm.RSA256(null, privateKey))
    }

    companion object {
        fun readPrivateKey(path: Path): RSAPrivateKey = parsePrivateKey(Files.readString(path))

        fun parsePrivateKey(pem: String): RSAPrivateKey {
            require("BEGIN PRIVATE KEY" in pem) {
                "Expected a PKCS#8 key ('-----BEGIN PRIVATE KEY-----'). Convert an RSA key with " +
                    "'openssl pkcs8 -topk8 -nocrypt -in old.pem -out new.pem'."
            }
            val base64 = pem.substringAfter("-----BEGIN PRIVATE KEY-----").substringBefore("-----END PRIVATE KEY-----")
            val der = Base64.getMimeDecoder().decode(base64)
            return KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(der)) as RSAPrivateKey
        }
    }
}
