package conto.bank.enablebanking

import conto.bank.BankDataProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.web.client.RestClient

/**
 * Spring Boot auto-configuration that wires Enable Banking in as the app's [BankDataProvider].
 * It is listed in META-INF/spring/...AutoConfiguration.imports, so it activates just by being on the
 * classpath. Only the interface is a bean, so nothing outside this module sees Enable Banking types.
 * Skipped when no application id is configured, so the app still starts without bank access.
 */
@AutoConfiguration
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
