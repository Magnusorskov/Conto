package conto.backend.bankdata

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant

@Repository
class BankConnectionRepository(private val jdbc: JdbcClient) {

    fun insert(provider: String, externalId: String, validUntil: Instant): Long =
        jdbc.sql(
            """
            insert into bank_connection (provider, external_id, valid_until)
            values (:provider, :externalId, :validUntil)
            returning id
            """
        )
            .param("provider", provider)
            .param("externalId", externalId)
            .param("validUntil", Timestamp.from(validUntil))
            .query(Long::class.java)
            .single()
}
