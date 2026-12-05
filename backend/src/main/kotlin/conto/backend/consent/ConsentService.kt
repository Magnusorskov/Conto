package conto.backend.consent

import conto.backend.bankdata.AccountKind
import conto.backend.bankdata.BankConnection
import conto.backend.bankdata.BankConnectionRepository
import conto.backend.bankdata.BankDataStore
import conto.backend.bankdata.Ownership
import conto.backend.sync.AccountSyncResult
import conto.backend.sync.BankSyncService
import conto.bank.BankDataProvider
import conto.bank.ConsentRequest as ProviderConsentRequest
import conto.bank.LinkedAccount
import org.springframework.beans.factory.ObjectProvider
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.util.UUID

/**
 * Links bank accounts: starts the user's consent at the bank, and completes it when the bank redirects back.
 * Renewal every ~180 days is the same flow; accounts are matched by IBAN, so nothing is duplicated.
 */
@Service
class ConsentService(
    private val providers: ObjectProvider<BankDataProvider>,
    private val properties: ConsentProperties,
    private val consentRequests: ConsentRequestRepository,
    private val connections: BankConnectionRepository,
    private val store: BankDataStore,
    private val sync: BankSyncService,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {

    /** Returns the bank URL the user must open to approve access with MitID. */
    fun start(): String {
        val state = UUID.randomUUID().toString()
        val start = provider().startConsent(
            ProviderConsentRequest(
                bankName = properties.bankName,
                country = properties.country,
                state = state,
                redirectUrl = properties.redirectUrl,
                validUntil = clock.instant().plus(properties.validity),
            )
        )
        consentRequests.save(ConsentRequest(state, start.validUntil, clock.instant()))
        return start.url
    }

    /**
     * Called from the bank's redirect. Stores the connection and accounts, then syncs right away:
     * banks only give full history within about an hour of consent.
     */
    fun complete(state: String, code: String): ConsentResult {
        val provider = provider()
        val request = consentRequests.findByState(state)
            ?: throw InvalidConsentException("Unknown consent. Start linking again from the app.")
        if (request.completedAt != null) throw InvalidConsentException("This consent was already completed.")
        if (request.createdAt.plus(properties.callbackTimeout).isBefore(clock.instant())) {
            throw InvalidConsentException("This consent took too long. Start linking again from the app.")
        }

        val linked = provider.completeConsent(code)

        val accountIds = transactionTemplate.execute {
            request.completedAt = clock.instant()
            consentRequests.save(request)
            val connection = connections.save(BankConnection(provider.id, linked.connectionId, request.validUntil))
            linked.accounts.map { store.upsertBankAccount(it, connection).id!! }
        }!!

        return ConsentResult(linked.accounts.size, sync.syncAccounts(accountIds))
    }

    private fun BankDataStore.upsertBankAccount(account: LinkedAccount, connection: BankConnection) =
        upsertBankAccount(
            iban = account.iban,
            name = account.name ?: account.iban,
            kind = AccountKind.CHECKING, // the bank doesn't say; the user can change it in the app
            ownership = guessOwnership(account.name),
            currency = account.currency,
            connection = connection,
            providerAccountId = account.id,
        )

    private fun provider() = providers.ifAvailable
        ?: throw IllegalStateException("No bank data provider configured (conto.enable-banking.*)")

    companion object {
        /** Nordea DK names accounts after their holders; joint accounts list several, separated by ';'. */
        internal fun guessOwnership(name: String?) = if (name?.contains(';') == true) Ownership.JOINT else Ownership.PERSONAL
    }
}

data class ConsentResult(val linkedAccounts: Int, val sync: List<AccountSyncResult>)

class InvalidConsentException(message: String) : RuntimeException(message)
