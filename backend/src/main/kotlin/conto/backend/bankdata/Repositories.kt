package conto.backend.bankdata

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.LocalDate

interface BankConnectionRepository : JpaRepository<BankConnection, Long>

interface AccountRepository : JpaRepository<Account, Long> {
    fun findByIban(iban: String): Account?

    /**
     * Accounts currently linked to a bank through a provider, with their connection loaded in the same
     * query (the relation is lazy, and the sync reads it outside a transaction).
     */
    @Query("select a from Account a join fetch a.connection where a.providerAccountId is not null order by a.id")
    fun findLinkedWithConnection(): List<Account>
}

interface AccountTransactionRepository : JpaRepository<AccountTransaction, Long> {

    fun findByAccountIdAndExternalIdIn(accountId: Long, externalIds: Collection<String>): List<AccountTransaction>

    fun findByAccountIdOrderByBookingDateDescIdDesc(accountId: Long): List<AccountTransaction>

    @Query(
        """
        select max(t.bookingDate) from AccountTransaction t
        where t.account.id = :accountId and t.status = conto.bank.TransactionStatus.BOOKED
        """
    )
    fun findLatestBookedDate(accountId: Long): LocalDate?

    @Modifying
    @Query(
        """
        delete from AccountTransaction t
        where t.account.id = :accountId and t.source = conto.backend.bankdata.TransactionSource.BANK
          and t.externalId is null
        """
    )
    fun deleteUnreferencedBankRows(accountId: Long): Int

    /** Booked rows not yet paired as a transfer, with their account, for transfer detection. */
    @Query(
        """
        select t from AccountTransaction t join fetch t.account
        where t.status = conto.bank.TransactionStatus.BOOKED and t.transferCounterpart is null
          and t.bookingDate >= :since
        """
    )
    fun findUnpairedBooked(since: LocalDate): List<AccountTransaction>
}
