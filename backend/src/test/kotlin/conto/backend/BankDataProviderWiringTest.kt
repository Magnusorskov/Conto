package conto.backend

import conto.bank.BankDataProvider
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.util.Base64
import kotlin.test.assertEquals

/**
 * The backend only compiles against the BankDataProvider interface. This checks that the
 * Enable Banking adapter, which is runtime-only, still gets injected when configured.
 */
@SpringBootTest
@Import(TestcontainersConfiguration::class)
class BankDataProviderWiringTest {

    @Autowired
    lateinit var bankDataProvider: BankDataProvider

    @Test
    fun `Enable Banking adapter is injected through the interface`() {
        assertEquals("EnableBankingProvider", bankDataProvider::class.simpleName)
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().private
            val pem = Files.createTempFile("test-key", ".pem")
            Files.writeString(
                pem,
                "-----BEGIN PRIVATE KEY-----\n${Base64.getMimeEncoder().encodeToString(key.encoded)}\n-----END PRIVATE KEY-----\n",
            )
            registry.add("conto.enable-banking.application-id") { "app-123" }
            registry.add("conto.enable-banking.private-key-path") { pem.toString() }
        }
    }
}
