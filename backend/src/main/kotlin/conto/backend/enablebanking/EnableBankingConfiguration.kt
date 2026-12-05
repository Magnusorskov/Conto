package conto.backend.enablebanking

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.client.RestClient

/** Creates the client only when an application id is configured, so the app still starts without bank access. */
@Configuration
@EnableConfigurationProperties(EnableBankingProperties::class)
class EnableBankingConfiguration {

    @Bean
    @ConditionalOnProperty("conto.enable-banking.application-id")
    fun enableBankingClient(properties: EnableBankingProperties, builder: RestClient.Builder): EnableBankingClient {
        val keyPath = requireNotNull(properties.privateKeyPath) { "conto.enable-banking.private-key-path is not set" }
        val jwt = EnableBankingJwt(properties.applicationId, EnableBankingJwt.readPrivateKey(keyPath))
        return EnableBankingClient(builder, properties.baseUrl, jwt)
    }
}
