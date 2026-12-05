package com.payments.orch.repo;

import com.payments.orch.domain.Payment;
import com.payments.orch.domain.PaymentState;
import org.springframework.data.jpa.repository.*;
import org.springframework.stereotype.Repository;
import java.util.*;

@Repository
public interface PaymentRepo extends JpaRepository<Payment, UUID> {
  @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
  @Query("select p from Payment p where p.paymentId = ?1")
  Optional<Payment> lockById(UUID id);

  List<Payment> findTop100ByStateAndExecutionDateLessThanEqualOrderByUpdatedAtAsc(
      PaymentState state, java.time.LocalDate date);

  Optional<Payment> findByIdempotencyKey(String idemKey);
  @Modifying
  @Query("update Payment p set p.state = SUBMITTED, p.updatedAt = CURRENT_TIMESTAMP where p.batchId = ?1 and p.state = BATCHED")
  int markBatchSubmitted(UUID batchId);

  @Modifying
  @Query("""
      update Payment p set p.state = RECONCILE, p.reason = ?2, p.updatedAt = CURRENT_TIMESTAMP
      where p.paymentId = ?1 and p.state = FUNDS_HELD
      """)
  int markReconciliationRequired(UUID paymentId, String reason);

  @Modifying
  @Query("update Payment p set p.state=?2, p.updatedAt=current_timestamp where p.paymentId=?1")
  int updateState(String paymentId, PaymentState state);
}
