package conto.backend.bankdata

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet

@Repository
class AccountRepository(private val jdbc: JdbcClient) {

    /**
     * Creates the account the first time its IBAN is seen. Later consents only refresh the link to the
     * provider (new connection and provider account id); name, kind and ownership are the user's to edit.
     */
    fun upsertBankAccount(
        iban: String,
        name: String,
        kind: AccountKind,
        ownership: Ownership,
        currency: String,
        connectionId: Long,
        providerAccountId: String,
    ): Long =
        jdbc.sql(
            """
            insert into account (name, kind, ownership, currency, iban, connection_id, provider_account_id)
            values (:name, :kind, :ownership, :currency, :iban, :connectionId, :providerAccountId)
            on conflict (iban) do update
                set connection_id = excluded.connection_id,
                    provider_account_id = excluded.provider_account_id
            returning id
            """
        )
            .param("name", name)
            .param("kind", kind.name)
            .param("ownership", ownership.name)
            .param("currency", currency)
            .param("iban", iban)
            .param("connectionId", connectionId)
            .param("providerAccountId", providerAccountId)
            .query(Long::class.java)
            .single()

    fun findAll(): List<Account> =
        jdbc.sql("select * from account order by id").query { rs, _ -> rs.toAccount() }.list()

    private fun ResultSet.toAccount() = Account(
        id = getLong("id"),
        name = getString("name"),
        kind = AccountKind.valueOf(getString("kind")),
        ownership = Ownership.valueOf(getString("ownership")),
        currency = getString("currency"),
        iban = getString("iban"),
        providerAccountId = getString("provider_account_id"),
    )
}
