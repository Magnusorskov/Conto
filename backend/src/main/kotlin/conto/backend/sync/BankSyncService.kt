package conto.backend.sync

import conto.backend.bankdata.Account
import conto.backend.bankdata.AccountRepository
import conto.backend.bankdata.AccountTransactionRepository
import conto.backend.bankdata.BankDataStore
import conto.backend.transfers.TransferDetector
import conto.bank.BankDataProvider
import conto.bank.FetchedTransaction
import conto.bank.TransactionStatus
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.ObjectProvider
import org.springframework.stereotype.Service
import java.security.MessageDigest
import java.time.Clock
import java.time.LocalDate

/**
 * Pulls new transactions for every linked account and stores them without duplicates.
 *
 * Depends only on [BankDataProvider]; which provider is behind it is decided by configuration.
 * If none is configured (no bank access set up yet), syncing is a no-op.
 */
@Service
class BankSyncService(
    private val providers: ObjectProvider<BankDataProvider>,
    private val accounts: AccountRepository,
    private val transactions: AccountTransactionRepository,
    private val store: BankDataStore,
    private val transfers: TransferDetector,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun syncAll(): List<AccountSyncResult> = sync(accounts.findLinkedWithConnection())

    /** Syncs only these accounts, e.g. right after they were linked. */
    fun syncAccounts(accountIds: Collection<Long>): List<AccountSyncResult> =
        sync(accounts.findLinkedWithConnection().filter { it.id in accountIds })

    private fun sync(linked: List<Account>): List<AccountSyncResult> {
        val provider = providers.ifAvailable ?: run {
            log.info("No bank data provider configured; skipping sync")
            return emptyList()
        }
        val results = linked.map { account ->
            // One failing account (bank down, consent revoked) must not stop the others.
            runCatching { syncAccount(provider, account) }
                .getOrElse { e ->
                    log.warn("Sync failed for account {}: {}", account.id, e.message)
                    AccountSyncResult.Failed(account.id!!, e.message ?: e.javaClass.simpleName)
                }
        }.onEach { log.info("Sync result: {}", it) }

        // Transfers need both halves, so detection runs once after all accounts are synced.
        results.filterIsInstance<AccountSyncResult.Synced>().minOfOrNull { it.since }?.let { since ->
            runCatching { transfers.detect(since) }.onFailure { log.warn("Transfer detection failed", it) }
        }
        return results
    }

    private fun syncAccount(provider: BankDataProvider, account: Account): AccountSyncResult {
        val accountId = account.id!!
        val connection = account.connection
        if (connection == null || connection.validUntil.isBefore(clock.instant())) {
            return AccountSyncResult.ConsentExpired(accountId)
        }

        val since = transactions.findLatestBookedDate(accountId)?.minusDays(OVERLAP_DAYS)
            ?: LocalDate.now(clock).minusDays(FIRST_SYNC_DAYS) // the provider shortens this to what the bank allows
        val fetched = provider.fetchTransactions(account.providerAccountId!!, since)

        val (unreferencedPending, others) =
            fetched.partition { it.externalId == null && it.status == TransactionStatus.PENDING }
        val referenced = withFallbackReferences(others)

        val upsert = store.upsertByReference(account, referenced)
        store.replaceUnreferencedPending(account, unreferencedPending)
        return AccountSyncResult.Synced(accountId, since, upsert.inserted, upsert.updated, unreferencedPending.size)
    }

    companion object {
        /** Re-fetch this many days before the newest booked transaction, to catch late bookings and corrections. */
        const val OVERLAP_DAYS = 10L

        /** First sync asks for two years; Nordea DK allows 540 days and the provider adjusts. */
        const val FIRST_SYNC_DAYS = 730L

        /**
         * A booked transaction without a bank reference gets a stable stand-in: a hash of its date, amount,
         * currency and text, plus its position among identical transactions that day. Two identical coffees
         * on the same day stay two rows, and re-syncing the same day produces the same keys.
         */
        internal fun withFallbackReferences(fetched: List<FetchedTransaction>): List<FetchedTransaction> {
            val seen = mutableMapOf<String, Int>()
            return fetched.map { tx ->
                if (tx.externalId != null) return@map tx
                val identity = listOf(tx.bookingDate, tx.amount.toPlainString(), tx.currency, tx.description).joinToString("|")
                val occurrence = seen.merge(identity, 1, Int::plus)!!
                tx.copy(externalId = "conto:" + sha256("$identity|$occurrence").take(32))
            }
        }

        private fun sha256(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

sealed interface AccountSyncResult {
    val accountId: Long

    data class Synced(
        override val accountId: Long,
        val since: LocalDate,
        val inserted: Int,
        val updated: Int,
        val pending: Int,
    ) : AccountSyncResult

    data class ConsentExpired(override val accountId: Long) : AccountSyncResult

    data class Failed(override val accountId: Long, val reason: String) : AccountSyncResult
}
