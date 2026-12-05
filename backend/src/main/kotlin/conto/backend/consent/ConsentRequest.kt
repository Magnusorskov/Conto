package conto.backend.consent

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant

@Entity
@Table(name = "consent_request")
class ConsentRequest(
    @Column(nullable = false, unique = true)
    var state: String,

    @Column(name = "valid_until", nullable = false)
    var validUntil: Instant,

    @Column(name = "created_at", nullable = false)
    var createdAt: Instant,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Column(name = "completed_at")
    var completedAt: Instant? = null
}

interface ConsentRequestRepository : JpaRepository<ConsentRequest, Long> {
    fun findByState(state: String): ConsentRequest?
}
