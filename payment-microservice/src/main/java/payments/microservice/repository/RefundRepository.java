package payments.microservice.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import payments.microservice.entity.Refund;
import payments.microservice.enums.RefundStatus;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RefundRepository extends JpaRepository<Refund, UUID> {
    List<Refund> findAllByPaymentIdOrderByCreatedAtAsc(UUID paymentId);
    Optional<Refund> findByPaymentIdAndIdempotencyKey(UUID paymentId, String idempotencyKey);
    boolean existsByPaymentIdAndStatus(UUID paymentId, RefundStatus status);
}
