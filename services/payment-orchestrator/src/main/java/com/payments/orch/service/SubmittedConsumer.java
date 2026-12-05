package com.payments.orch.service;

import tools.jackson.databind.ObjectMapper;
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
import java.util.UUID;

@Component
@RequiredArgsConstructor
@Slf4j
public class SubmittedConsumer {
  private final BatchSubmissionRepo batches;
  private final PaymentRepo paymentRepo;
  private final ProcessedEventRepo processed;
  private final ObjectMapper om;

  @KafkaListener(topics="bill.batch.submitted", groupId="${spring.kafka.consumer.group-id}")
  @Transactional
  public void onMessage(String message) throws Exception {
    var evt = om.readValue(message, BillBatchSubmitted.class);

    UUID batchId = UUID.fromString(evt.getBatchId());
    String eventId = evt.getEventId() == null || evt.getEventId().isBlank()
        ? evt.getBatchId() : evt.getEventId();
    batches.record(batchId, true);
    if (processed.existsByHandlerAndEventId("submitted", eventId)) return;

    paymentRepo.markBatchSubmitted(batchId);
    processed.save(ProcessedEvent.builder().handler("submitted").eventId(eventId)
        .processedAt(OffsetDateTime.now()).build());
  }
}
