package com.payments.orch.service;

import tools.jackson.databind.ObjectMapper;
import com.payments.orch.domain.Payment;
import com.payments.orch.domain.PaymentState;
import com.payments.orch.domain.ProcessedEvent;
import com.events.billpay.*;
import com.payments.orch.repo.BatchSubmissionRepo;
import com.payments.orch.repo.PaymentRepo;
import com.payments.orch.repo.ProcessedEventRepo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;

@Component
@RequiredArgsConstructor
@Slf4j
public class EnqueuedConsumer {

  private final BatchSubmissionRepo batches;
  private final PaymentRepo paymentRepo;
  private final ProcessedEventRepo processed;
  private final ObjectMapper om;
  private final SettlementStatusService statuses;

  @KafkaListener(topics="billpay.enqueued", groupId="${spring.kafka.consumer.group-id}")
  @Transactional
  public void onMessage(String message) throws Exception {
    var evt = om.readValue(message, BillPayEnqueued.class);
    boolean submitted = batches.record(evt.getBatchId(), false);
    Payment p = paymentRepo.lockById(evt.getPaymentId()).orElseThrow();
    if (processed.existsByHandlerAndEventId("enqueued", evt.getEventId())) return;
    if (p.getBatchId() != null && !evt.getBatchId().equals(p.getBatchId())) {
      throw new IllegalStateException("Payment already belongs to another batch");
    }
    p.setBatchId(evt.getBatchId());
    if (p.getState() == PaymentState.RECONCILE) {
      p.setReason(null);
    }
    if (p.getState() == PaymentState.FUNDS_HELD || p.getState() == PaymentState.BATCHED
        || p.getState() == PaymentState.RECONCILE) {
      p.setState(submitted ? PaymentState.SUBMITTED : PaymentState.BATCHED);
    }
    p.setUpdatedAt(OffsetDateTime.now());
    statuses.reconcileAssignedBatch(p);

    processed.save(ProcessedEvent.builder()
        .handler("enqueued")
        .eventId(evt.getEventId())
        .processedAt(OffsetDateTime.now())
        .build());
  }
}
