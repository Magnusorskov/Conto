package conto.backend.bankdata

import conto.bank.FetchedTransaction
import conto.bank.TransactionStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

data class UpsertResult(val inserted: Int, val updated: Int)

/**
 * Writes bank data into the database without duplicating it.
 * The sync job (next PR) calls this after fetching from the BankDataProvider.
 */
@Service
class BankDataStore(
    private val accounts: AccountRepository,
    private val transactions: AccountTransactionRepository,
) {

    /**
     * Creates the account the first time its IBAN is seen. Later consents only refresh the link to the
     * provider (new connection and provider account id); name, kind and ownership are the user's to edit.
     */
    @Transactional
    fun upsertBankAccount(
        iban: String,
        name: String,
        kind: AccountKind,
        ownership: Ownership,
        currency: String,
        connection: BankConnection,
        providerAccountId: String,
    ): Account {
        val existing = accounts.findByIban(iban)
        if (existing != null) {
            existing.connection = connection
            existing.providerAccountId = providerAccountId
            return existing // managed entity: changes are flushed at commit
        }
        return accounts.save(Account(name, kind, ownership, currency, iban, connection, providerAccountId))
    }

    /**
     * Saves bank transactions that have a bank reference. A reference already stored for this account is
     * updated in place (e.g. pending became booked), so syncing the same period twice never duplicates.
     * The user's own fields (note, and later splits) are never touched.
     */
    @Transactional
    fun upsertByReference(account: Account, fetched: List<FetchedTransaction>): UpsertResult {
        require(fetched.all { it.externalId != null }) { "Use replaceUnreferencedPending for rows without a reference" }
        val accountId = requireNotNull(account.id)
        // One query for all existing rows instead of one per transaction.
        val existing = transactions.findByAccountIdAndExternalIdIn(accountId, fetched.map { it.externalId!! })
            .associateBy { it.externalId }

        var inserted = 0
        for (tx in fetched) {
            val row = existing[tx.externalId]
            if (row == null) {
                transactions.save(tx.toEntity(account))
                inserted++
            } else {
                row.updateFrom(tx)
            }
        }
        return UpsertResult(inserted = inserted, updated = fetched.size - inserted)
    }

    /**
     * Pending transactions without a bank reference can't be matched between syncs, so the account's
     * current set of them is replaced wholesale. Once booked they arrive with a reference.
     */
    @Transactional
    fun replaceUnreferencedPending(account: Account, fetched: List<FetchedTransaction>) {
        require(fetched.all { it.externalId == null && it.status == TransactionStatus.PENDING })
        transactions.deleteUnreferencedBankRows(requireNotNull(account.id))
        transactions.saveAll(fetched.map { it.toEntity(account) })
    }

    private fun FetchedTransaction.toEntity(account: Account) = AccountTransaction(
        account = account,
        source = TransactionSource.BANK,
        externalId = externalId,
        amount = amount,
        currency = currency,
        counterpartyName = counterpartyName,
        counterpartyAccount = counterpartyAccount,
        description = description,
        bookingDate = bookingDate,
        valueDate = valueDate,
        status = status,
        raw = rawJson,
    )

    private fun AccountTransaction.updateFrom(tx: FetchedTransaction) {
        amount = tx.amount
        currency = tx.currency
        counterpartyName = tx.counterpartyName
        counterpartyAccount = tx.counterpartyAccount
        description = tx.description
        bookingDate = tx.bookingDate
        valueDate = tx.valueDate
        status = tx.status
        raw = tx.rawJson
    }
}
