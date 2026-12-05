package com.billpay.worker.repo;

import com.billpay.worker.domain.BatchLine;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface BatchLineRepository extends JpaRepository<BatchLine, Long> {

    // Claim and batch-line insertion share the listener transaction. A rollback releases the claim.
    @org.springframework.data.jpa.repository.Query(value = """
        with claimed as (
            insert into batched_payments (payment_id) values (:paymentId)
            on conflict do nothing returning payment_id
        ) select not exists (select 1 from claimed)
        """, nativeQuery = true)
    boolean alreadyAssigned(UUID paymentId);

    long countByBatchId(UUID batchId);
    List<BatchLine> findAllByBatchId(UUID batchId);

}