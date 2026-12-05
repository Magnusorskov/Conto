package conto.backend.bankdata

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface BankConnectionRepository : JpaRepository<BankConnection, Long>

interface AccountRepository : JpaRepository<Account, Long> {
    fun findByIban(iban: String): Account?
}

interface AccountTransactionRepository : JpaRepository<AccountTransaction, Long> {

    fun findByAccountIdAndExternalIdIn(accountId: Long, externalIds: Collection<String>): List<AccountTransaction>

    fun findByAccountIdOrderByBookingDateDescIdDesc(accountId: Long): List<AccountTransaction>

    @Modifying
    @Query(
        """
        delete from AccountTransaction t
        where t.account.id = :accountId and t.source = conto.backend.bankdata.TransactionSource.BANK
          and t.externalId is null
        """
    )
    fun deleteUnreferencedBankRows(accountId: Long): Int
}
