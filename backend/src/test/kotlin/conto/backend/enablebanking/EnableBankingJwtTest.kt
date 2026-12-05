package conto.backend.enablebanking

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import kotlin.test.assertEquals

class EnableBankingJwtTest {

    private val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val clock = Clock.fixed(Instant.parse("2026-12-05T12:00:00Z"), ZoneOffset.UTC)

    @Test
    fun `token has the header and claims Enable Banking expects and verifies with the public key`() {
        val token = EnableBankingJwt("app-123", keyPair.private as RSAPrivateKey, clock).create()

        val decoded = JWT.require(Algorithm.RSA256(keyPair.public as RSAPublicKey, null))
            .withIssuer("enablebanking.com")
            .withAudience("api.enablebanking.com")
            .acceptExpiresAt(Long.MAX_VALUE / 1000) // clock is fixed in the past
            .build()
            .verify(token)

        assertEquals("RS256", decoded.algorithm)
        assertEquals("app-123", decoded.keyId)
        assertEquals(clock.instant(), decoded.issuedAtAsInstant)
        assertEquals(clock.instant().plusSeconds(3600), decoded.expiresAtAsInstant)
    }

    @Test
    fun `lifetime above 24 hours is rejected`() {
        assertThrows<IllegalArgumentException> {
            EnableBankingJwt("app-123", keyPair.private as RSAPrivateKey, clock, Duration.ofHours(25))
        }
    }

    @Test
    fun `reads a PKCS8 PEM key`() {
        val pem = "-----BEGIN PRIVATE KEY-----\n" +
            Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(keyPair.private.encoded) +
            "\n-----END PRIVATE KEY-----\n"

        assertEquals(keyPair.private, EnableBankingJwt.parsePrivateKey(pem))
    }

    @Test
    fun `explains how to convert an old RSA PEM key`() {
        val error = assertThrows<IllegalArgumentException> {
            EnableBankingJwt.parsePrivateKey("-----BEGIN RSA PRIVATE KEY-----\nabc\n-----END RSA PRIVATE KEY-----")
        }
        assert("openssl pkcs8" in error.message!!)
    }
}
