package conto.backend.enablebanking

import conto.backend.bank.BankDataProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.client.RestClient

/**
 * Wires Enable Banking in as the app's [BankDataProvider]. Only the interface is a bean, so
 * nothing outside this package can depend on Enable Banking types.
 * Skipped when no application id is configured, so the app still starts without bank access.
 */
@Configuration
@EnableConfigurationProperties(EnableBankingProperties::class)
class EnableBankingConfiguration {

    @Bean
    @ConditionalOnProperty("conto.enable-banking.application-id")
    fun bankDataProvider(properties: EnableBankingProperties, builder: RestClient.Builder): BankDataProvider {
        val keyPath = requireNotNull(properties.privateKeyPath) { "conto.enable-banking.private-key-path is not set" }
        val jwt = EnableBankingJwt(properties.applicationId, EnableBankingJwt.readPrivateKey(keyPath))
        return EnableBankingProvider(EnableBankingClient(builder, properties.baseUrl, jwt))
    }
}
