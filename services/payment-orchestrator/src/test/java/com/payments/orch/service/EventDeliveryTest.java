package com.payments.orch.service;

import com.account.dto.HoldResponse;
import com.account.dto.HoldStatus;
import com.events.billpay.*;
import com.payments.orch.client.AccountM2MClient;
import feign.FeignException;
import com.payments.orch.domain.*;
import com.payments.orch.repo.*;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EventDeliveryTest {
  private final OutboxRepo outbox = mock();
  private final KafkaTemplate<String, String> kafka = mock();
  private final PaymentRepo payments = mock();
  private final AccountM2MClient accounts = mock();
  private final OutboxPublisher publisher = new OutboxPublisher(outbox, kafka, payments, accounts);

  private Outbox pendingRequest() {
    return Outbox.builder().key(UUID.randomUUID()).topic("billpay.requested")
        .payloadJson("same-event").state("PENDING").build();
  }

  private Payment reservedPayment(UUID paymentId) {
    return Payment.builder().paymentId(paymentId).holdId(UUID.randomUUID())
        .debtorAccountId(UUID.randomUUID()).state(PaymentState.FUNDS_HELD).build();
  }

  @Test void retriesTheSameEventAfterBrokerFailure() {
    var row = pendingRequest();
    var payment = reservedPayment(row.getKey());
    when(outbox.lockDue()).thenReturn(List.of(row));
    when(payments.findById(row.getKey())).thenReturn(Optional.of(payment));
    when(accounts.protectHoldForSettlement(payment.getDebtorAccountId(), payment.reservationId())).thenReturn(true);
    when(kafka.send(row.getTopic(), row.getKey().toString(), row.getPayloadJson()))
        .thenReturn(CompletableFuture.failedFuture(new RuntimeException("offline")))
        .thenReturn(CompletableFuture.completedFuture(null));
    publisher.publish();
    assertEquals("PENDING", row.getState());
    assertTrue(row.getNextAttemptAt().isAfter(OffsetDateTime.now()));
    publisher.publish();
    assertEquals("PUBLISHED", row.getState());
    verify(kafka, times(2)).send(row.getTopic(), row.getKey().toString(), "same-event");
    verify(accounts, times(2)).protectHoldForSettlement(payment.getDebtorAccountId(), payment.reservationId());
  }

  @Test void quarantinesAnUncapturableHoldWithoutPublishing() {
    var row = pendingRequest();
    var payment = reservedPayment(row.getKey());
    when(outbox.lockDue()).thenReturn(List.of(row));
    when(payments.findById(row.getKey())).thenReturn(Optional.of(payment));

    publisher.publish();

    assertEquals("RECONCILE", row.getState());
    verify(payments).markReconciliationRequired(eq(payment.getPaymentId()), contains("reconciliation"));
    verify(accounts).protectHoldForSettlement(payment.getDebtorAccountId(), payment.reservationId());
    verifyNoInteractions(kafka);
  }

  @Test void defersPublicationWhenTheLedgerCannotBeReached() {
    var row = pendingRequest();
    var payment = reservedPayment(row.getKey());
    when(outbox.lockDue()).thenReturn(List.of(row));
    when(payments.findById(row.getKey())).thenReturn(Optional.of(payment));
    when(accounts.protectHoldForSettlement(payment.getDebtorAccountId(), payment.reservationId()))
        .thenThrow(mock(FeignException.class));

    publisher.publish();

    assertEquals("PENDING", row.getState());
    assertTrue(row.getNextAttemptAt().isAfter(OffsetDateTime.now()));
    verifyNoInteractions(kafka);
  }

  @Test void closesTheRequestWithoutResendingWhenThePaymentIsAlreadyBatched() {
    var row = pendingRequest();
    var payment = reservedPayment(row.getKey());
    payment.setState(PaymentState.BATCHED);
    when(outbox.lockDue()).thenReturn(List.of(row));
    when(payments.findById(row.getKey())).thenReturn(Optional.of(payment));

    publisher.publish();

    assertEquals("PUBLISHED", row.getState());
    verifyNoInteractions(kafka, accounts);
  }

  private SettlementStatusService statuses(DeferredPaymentStatusRepo deferred, ProcessedEventRepo processed,
                                           ObjectMapper mapper) {
    return new SettlementStatusService(deferred, processed, payments, accounts, mapper,
        TransactionOperations.withoutTransaction());
  }

  private void due(DeferredPaymentStatusRepo deferred, UUID paymentId, String payload) {
    when(deferred.findDue()).thenReturn(List.of(new DeferredPaymentStatusRepo.DueStatus(1, paymentId)));
    when(deferred.findDuePayload(1)).thenReturn(Optional.of(payload));
  }

  @Test void clearsTheRejectionReasonWhenTheLedgerConfirmsCapture() {
    var payment = reservedPayment(UUID.randomUUID());
    var deferred = mock(DeferredPaymentStatusRepo.class);
    var processed = mock(ProcessedEventRepo.class);
    var mapper = new ObjectMapper();
    var outcomes = statuses(deferred, processed, mapper);
    var status = new StatusConsumer(payments, outcomes, mapper);
    payment.setBatchId(UUID.randomUUID());
    var failure = new BillpayStatusEvent(UUID.randomUUID(), payment.getPaymentId(), payment.getBatchId(),
        "FAILED", "Rejected by settlement", OffsetDateTime.now());
    when(payments.lockById(payment.getPaymentId())).thenReturn(Optional.of(payment));
    when(accounts.releaseHold(payment.getDebtorAccountId(), payment.reservationId()))
        .thenReturn(new HoldResponse(payment.reservationId(), null, HoldStatus.CAPTURED, null, null));
    String payload = mapper.writeValueAsString(failure);

    status.onMessage(payload);
    due(deferred, payment.getPaymentId(), payload);
    outcomes.processDue();

    assertEquals(PaymentState.POSTED, payment.getState());
    assertNull(payment.getReason());
    verify(processed).save(argThat(event -> failure.eventId().toString().equals(event.getEventId())));
  }

  @Test void ignoresARejectionFromAnotherBatchThenCapturesTheAssignedBatch() {
    var mapper = new ObjectMapper();
    var deferred = mock(DeferredPaymentStatusRepo.class);
    var processed = mock(ProcessedEventRepo.class);
    var outcomes = statuses(deferred, processed, mapper);
    var status = new StatusConsumer(payments, outcomes, mapper);
    var payment = reservedPayment(UUID.randomUUID());
    payment.setState(PaymentState.BATCHED);
    payment.setBatchId(UUID.randomUUID());
    when(payments.lockById(payment.getPaymentId())).thenReturn(Optional.of(payment));

    var unrelatedFailure = new BillpayStatusEvent(UUID.randomUUID(), payment.getPaymentId(), UUID.randomUUID(),
        "FAILED", "Another batch failed", OffsetDateTime.now());
    status.onMessage(mapper.writeValueAsString(unrelatedFailure));
    assertEquals(PaymentState.BATCHED, payment.getState());
    verifyNoInteractions(accounts, deferred);

    var posted = new BillpayStatusEvent(UUID.randomUUID(), payment.getPaymentId(), payment.getBatchId(),
        "POSTED", null, OffsetDateTime.now());
    String payload = mapper.writeValueAsString(posted);
    status.onMessage(payload);
    due(deferred, payment.getPaymentId(), payload);
    outcomes.processDue();

    assertEquals(PaymentState.POSTED, payment.getState());
    verify(accounts).capture(payment.getDebtorAccountId(), payment.reservationId());
  }

  @Test void retriesAnEarlyOutcomeAfterTheMatchingAssignmentCommits() throws Exception {
    var mapper = new ObjectMapper();
    var deferred = mock(DeferredPaymentStatusRepo.class);
    var processed = mock(ProcessedEventRepo.class);
    var outcomes = statuses(deferred, processed, mapper);
    var status = new StatusConsumer(payments, outcomes, mapper);
    var enqueued = new EnqueuedConsumer(mock(), payments, processed, mapper, outcomes);
    var payment = reservedPayment(UUID.randomUUID());
    payment.setState(PaymentState.RECONCILE);
    payment.setReason("Reconciliation is required");
    var batch = UUID.randomUUID();
    var posted = new BillpayStatusEvent(UUID.randomUUID(), payment.getPaymentId(), batch,
        "POSTED", null, OffsetDateTime.now());
    String payload = mapper.writeValueAsString(posted);
    when(payments.lockById(payment.getPaymentId())).thenReturn(Optional.of(payment));
    doThrow(new IllegalStateException("ledger unavailable")).doNothing()
        .when(accounts).capture(payment.getDebtorAccountId(), payment.reservationId());

    status.onMessage(payload);
    outcomes.processDue();
    assertEquals(PaymentState.RECONCILE, payment.getState());
    verify(deferred).record(argThat(event -> posted.eventId().equals(event.eventId())), eq(payload));
    verifyNoInteractions(accounts);

    var assignment = BillPayEnqueued.builder().paymentId(payment.getPaymentId()).batchId(batch)
        .eventId("assignment").build();
    enqueued.onMessage(mapper.writeValueAsString(assignment));
    assertEquals(PaymentState.BATCHED, payment.getState());
    verify(deferred).discardOtherBatches(payment.getPaymentId(), batch);
    verifyNoInteractions(accounts);

    due(deferred, payment.getPaymentId(), payload);
    outcomes.processDue();
    verify(deferred).reschedule(1);
    verify(deferred, never()).deleteByPayment(payment.getPaymentId());
    assertEquals(PaymentState.BATCHED, payment.getState());

    outcomes.processDue();
    assertEquals(PaymentState.POSTED, payment.getState());
    assertNull(payment.getReason());
    verify(accounts, times(2)).capture(payment.getDebtorAccountId(), payment.reservationId());
    verify(deferred).deleteByPayment(payment.getPaymentId());
  }

  @Test void lateEnqueuePreservesFinalStateAndReconcilesEarlySubmission() throws Exception {
    BatchSubmissionRepo batches = mock();
    PaymentRepo payments = mock();
    ProcessedEventRepo processed = mock();
    var mapper = new ObjectMapper();
    var batch = UUID.randomUUID();
    var id = UUID.randomUUID();
    var listener = new EnqueuedConsumer(batches, payments, processed, mapper, mock());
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
