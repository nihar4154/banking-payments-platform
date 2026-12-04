package com.payments.orch.service;

import com.events.billpay.*;
import com.payments.orch.domain.*;
import com.payments.orch.repo.*;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EventDeliveryTest {
  @Test void retriesTheSameEventAfterBrokerFailure() {
    OutboxRepo repo = mock();
    KafkaTemplate<String,String> kafka = mock();
    var row = Outbox.builder().key(UUID.randomUUID()).topic("billpay.requested")
        .payloadJson("same-event").state("PENDING").build();
    when(repo.lockDue()).thenReturn(List.of(row));
    when(kafka.send(row.getTopic(), row.getKey().toString(), row.getPayloadJson()))
        .thenReturn(CompletableFuture.failedFuture(new RuntimeException("offline")))
        .thenReturn(CompletableFuture.completedFuture(null));
    var publisher = new OutboxPublisher(repo, kafka);
    publisher.publish();
    assertEquals("PENDING", row.getState());
    assertTrue(row.getNextAttemptAt().isAfter(OffsetDateTime.now()));
    publisher.publish();
    assertEquals("PUBLISHED", row.getState());
    verify(kafka, times(2)).send(row.getTopic(), row.getKey().toString(), "same-event");
  }

  @Test void lateEnqueuePreservesFinalStateAndReconcilesEarlySubmission() throws Exception {
    BatchSubmissionRepo batches = mock();
    PaymentRepo payments = mock();
    ProcessedEventRepo processed = mock();
    var mapper = new ObjectMapper();
    var batch = UUID.randomUUID();
    var id = UUID.randomUUID();
    var listener = new EnqueuedConsumer(batches, payments, processed, mapper);
    var payment = Payment.builder().paymentId(id).state(PaymentState.FUNDS_HELD).build();
    when(payments.lockById(id)).thenReturn(Optional.of(payment));
    when(batches.record(batch, false)).thenReturn(true);
    var event = BillPayEnqueued.builder().paymentId(id).batchId(batch).eventId("enqueued").build();
    listener.onMessage(mapper.writeValueAsString(event));
    assertEquals(PaymentState.SUBMITTED, payment.getState());
    payment.setState(PaymentState.POSTED);
    listener.onMessage(mapper.writeValueAsString(event));
    assertEquals(PaymentState.POSTED, payment.getState());
    assertEquals(batch, payment.getBatchId());
  }
}
