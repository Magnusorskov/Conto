package conto.backend.enablebanking

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyPairGenerator
import java.util.Base64
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EnableBankingConfigurationTest {

    private val runner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(RestClientAutoConfiguration::class.java))
        .withUserConfiguration(EnableBankingConfiguration::class.java)

    @Test
    fun `no client without an application id`() {
        runner.run { context -> assertFalse(context.containsBean("enableBankingClient")) }
    }

    @Test
    fun `client is created from application id and key file`(@TempDir dir: Path) {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().private
        val pem = dir.resolve("app.pem")
        Files.writeString(
            pem,
            "-----BEGIN PRIVATE KEY-----\n${Base64.getMimeEncoder().encodeToString(key.encoded)}\n-----END PRIVATE KEY-----\n",
        )

        runner
            .withPropertyValues(
                "conto.enable-banking.application-id=app-123",
                "conto.enable-banking.private-key-path=$pem",
            )
            .run { context -> assertTrue(context.containsBean("enableBankingClient")) }
    }
}
