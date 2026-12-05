package conto.backend.sync

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * Runs the bank sync on a schedule. Default: 06:00, 13:00 and 20:00 Copenhagen time, which stays under
 * the banks' limit of 4 unattended fetches per account per day.
 * Turn off with `conto.sync.scheduled=false` (tests do).
 */
@Component
@ConditionalOnProperty("conto.sync.scheduled", havingValue = "true", matchIfMissing = true)
class SyncScheduler(private val syncService: BankSyncService) {

    @Scheduled(cron = "\${conto.sync.cron:0 0 6,13,20 * * *}", zone = "Europe/Copenhagen")
    fun scheduledSync() {
        syncService.syncAll()
    }
}

@Configuration
@EnableScheduling
class SchedulingConfiguration {

    /** Injectable clock, so tests can control "now". */
    @Bean
    fun clock(): Clock = Clock.systemUTC()
}
