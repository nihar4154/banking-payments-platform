package com.billpay.worker.service;

import com.billpay.worker.domain.Batch;
import com.billpay.worker.repo.BatchLineRepository;
import com.billpay.worker.repo.BatchRepository;
import com.events.billpay.BillBatchReady;
import com.events.billpay.BillPayEnqueued;
import com.events.billpay.BillPayRequested;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.mockito.Mockito.*;

class BatchAssignmentTest {
    @Test void queuesBothEventsOnlyOnceWhenAnAssignmentIsRedelivered() {
        BatchRepository batches = mock();
        BatchLineRepository lines = mock();
        BatchEventOutbox events = mock();
        var worker = new BillPayWorkerService(batches, lines, events);
        ReflectionTestUtils.setField(worker, "enqueuedTopic", "billpay.enqueued");
        ReflectionTestUtils.setField(worker, "batchReadyTopic", "bill.batch.ready");
        ReflectionTestUtils.setField(worker, "batchThreshold", 1);

        var paymentId = UUID.randomUUID();
        var batch = Batch.builder().batchId(UUID.randomUUID()).status("OPEN").build();
        when(lines.alreadyAssigned(paymentId)).thenReturn(false, true);
        when(batches.findFirstByStatusOrderByCreatedAtAsc("OPEN")).thenReturn(Optional.of(batch));

        var request = BillPayRequested.builder().paymentId(paymentId).build();
        worker.handleRequested(request);
        worker.handleRequested(request);

        var writes = inOrder(lines, events, batches);
        writes.verify(lines).save(argThat(line -> paymentId.equals(line.getPaymentId())
                && batch.getBatchId().equals(line.getBatchId())));
        writes.verify(events).enqueue(eq("billpay.enqueued"), eq(paymentId),
                argThat(event -> event instanceof BillPayEnqueued enqueued
                        && batch.getBatchId().equals(enqueued.getBatchId())));
        writes.verify(batches).save(argThat(saved -> "READY_EMITTED".equals(saved.getStatus())));
        writes.verify(events).enqueue(eq("bill.batch.ready"), eq(batch.getBatchId()),
                argThat(event -> event instanceof BillBatchReady ready
                        && batch.getBatchId().equals(ready.getBatchId())));
        verifyNoMoreInteractions(events);
    }
}
