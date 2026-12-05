package conto.backend.bankdata

import conto.bank.FetchedTransaction
import conto.bank.TransactionStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet

@Repository
class AccountTransactionRepository(private val jdbc: JdbcClient) {

    /**
     * Saves bank transactions that have a bank reference. A reference already stored for this account is
     * updated in place (e.g. pending became booked), so syncing the same period twice never duplicates.
     * The user's own fields (note, and later splits) are never touched.
     */
    @Transactional
    fun upsertByReference(accountId: Long, transactions: List<FetchedTransaction>): UpsertResult {
        require(transactions.all { it.externalId != null }) { "Use replaceUnreferencedPending for rows without a reference" }
        var inserted = 0
        for (tx in transactions) {
            val wasInserted = jdbc.sql(
                """
                insert into account_transaction
                    (account_id, source, external_id, amount, currency, counterparty_name, description,
                     booking_date, value_date, status, raw)
                values (:accountId, 'BANK', :externalId, :amount, :currency, :counterpartyName, :description,
                        :bookingDate, :valueDate, :status, cast(:raw as jsonb))
                on conflict (account_id, external_id) where external_id is not null do update
                    set amount = excluded.amount,
                        currency = excluded.currency,
                        counterparty_name = excluded.counterparty_name,
                        description = excluded.description,
                        booking_date = excluded.booking_date,
                        value_date = excluded.value_date,
                        status = excluded.status,
                        raw = excluded.raw,
                        updated_at = now()
                returning (xmax = 0) as inserted
                """
            )
                .bindBankTransaction(accountId, tx)
                .query(Boolean::class.java)
                .single()
            if (wasInserted) inserted++
        }
        return UpsertResult(inserted = inserted, updated = transactions.size - inserted)
    }

    /**
     * Pending transactions without a bank reference can't be matched between syncs, so the account's
     * current set of them is replaced wholesale. Once booked they arrive with a reference.
     */
    @Transactional
    fun replaceUnreferencedPending(accountId: Long, transactions: List<FetchedTransaction>) {
        require(transactions.all { it.externalId == null && it.status == TransactionStatus.PENDING })
        jdbc.sql(
            "delete from account_transaction where account_id = :accountId and source = 'BANK' and external_id is null"
        ).param("accountId", accountId).update()
        for (tx in transactions) {
            jdbc.sql(
                """
                insert into account_transaction
                    (account_id, source, external_id, amount, currency, counterparty_name, description,
                     booking_date, value_date, status, raw)
                values (:accountId, 'BANK', :externalId, :amount, :currency, :counterpartyName, :description,
                        :bookingDate, :valueDate, :status, cast(:raw as jsonb))
                """
            ).bindBankTransaction(accountId, tx).update()
        }
    }

    fun findByAccount(accountId: Long): List<AccountTransaction> =
        jdbc.sql(
            """
            select * from account_transaction
            where account_id = :accountId
            order by booking_date desc nulls first, id desc
            """
        )
            .param("accountId", accountId)
            .query { rs, _ -> rs.toAccountTransaction() }
            .list()

    private fun JdbcClient.StatementSpec.bindBankTransaction(accountId: Long, tx: FetchedTransaction) =
        param("accountId", accountId)
            .param("externalId", tx.externalId)
            .param("amount", tx.amount)
            .param("currency", tx.currency)
            .param("counterpartyName", tx.counterpartyName)
            .param("description", tx.description)
            .param("bookingDate", tx.bookingDate)
            .param("valueDate", tx.valueDate)
            .param("status", tx.status.name)
            .param("raw", tx.rawJson)

    private fun ResultSet.toAccountTransaction() = AccountTransaction(
        id = getLong("id"),
        accountId = getLong("account_id"),
        source = TransactionSource.valueOf(getString("source")),
        externalId = getString("external_id"),
        amount = getBigDecimal("amount"),
        currency = getString("currency"),
        counterpartyName = getString("counterparty_name"),
        description = getString("description"),
        bookingDate = getObject("booking_date", java.time.LocalDate::class.java),
        valueDate = getObject("value_date", java.time.LocalDate::class.java),
        status = TransactionStatus.valueOf(getString("status")),
        note = getString("note"),
    )
}
