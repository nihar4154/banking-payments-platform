package com.payments.orch.service;

import com.account.dto.HoldStatus;
import com.events.billpay.BillpayStatusEvent;
import com.payments.orch.client.AccountM2MClient;
import com.payments.orch.domain.Payment;
import com.payments.orch.domain.PaymentState;
import com.payments.orch.domain.ProcessedEvent;
import com.payments.orch.repo.DeferredPaymentStatusRepo;
import com.payments.orch.repo.PaymentRepo;
import com.payments.orch.repo.ProcessedEventRepo;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
@Slf4j
public class SettlementStatusService {
  private final DeferredPaymentStatusRepo deferred;
  private final ProcessedEventRepo processed;
  private final PaymentRepo payments;
  private final AccountM2MClient accounts;
  private final ObjectMapper mapper;
  private final TransactionOperations transactions;

  // Status ingestion, assignment, and settlement take the same payment row lock.
  void receive(Payment payment, BillpayStatusEvent event, String message) {
    if (isTerminal(payment) || processed.existsByHandlerAndEventId("status", event.eventId().toString())) {
      return;
    }
    if (payment.getState() == PaymentState.PENDING_HOLD) {
      throw new IllegalStateException("Payment has no reservation");
    }
    if (event.batchId() == null || !("POSTED".equalsIgnoreCase(event.status()) || "FAILED".equalsIgnoreCase(event.status()))) {
      throw new IllegalArgumentException("Settlement status requires a batch and a supported outcome");
    }
    if (payment.getBatchId() == null || payment.getBatchId().equals(event.batchId())) {
      deferred.record(event, message);
    } else {
      log.warn("Ignoring settlement outcome for a different batch paymentId={} assignedBatchId={} eventBatchId={}",
          payment.getPaymentId(), payment.getBatchId(), event.batchId());
    }
  }

  void discardOtherBatches(Payment payment) {
    deferred.discardOtherBatches(payment.getPaymentId(), payment.getBatchId());
  }

  @Scheduled(fixedDelayString = "${payments.settlement-status.delay-ms:5000}")
  void processDue() {
    for (var due : deferred.findDue()) {
      try {
        transactions.executeWithoutResult(transaction -> process(due));
      } catch (RuntimeException failure) {
        deferred.reschedule(due.id());
        log.warn("Will retry settlement outcome for paymentId={}", due.paymentId(), failure);
      }
    }
  }

  private void process(DeferredPaymentStatusRepo.DueStatus due) {
    var payment = payments.lockById(due.paymentId()).orElseThrow();
    if (isTerminal(payment)) {
      deferred.deleteByPayment(payment.getPaymentId());
      return;
    }
    var payload = deferred.findDuePayload(due.id());
    if (payload.isPresent()) {
      var event = mapper.readValue(payload.get(), BillpayStatusEvent.class);
      if (event.batchId().equals(payment.getBatchId())) {
        apply(payment, event);
        deferred.deleteByPayment(payment.getPaymentId());
      }
    }
  }

  private boolean isTerminal(Payment payment) {
    return payment.getState() == PaymentState.POSTED || payment.getState() == PaymentState.FAILED;
  }

  private void apply(Payment payment, BillpayStatusEvent event) {
    String reason = event.reason();
    if ("POSTED".equalsIgnoreCase(event.status())) {
      accounts.capture(payment.getDebtorAccountId(), payment.reservationId());
      payment.setState(PaymentState.POSTED);
    } else {
      var hold = accounts.releaseHold(payment.getDebtorAccountId(), payment.reservationId());
      if (hold.status() == HoldStatus.CAPTURED) {
        payment.setState(PaymentState.POSTED);
        reason = null;
      } else {
        payment.setState(PaymentState.FAILED);
      }
    }

    var now = OffsetDateTime.now();
    payment.setReason(reason);
    payment.setUpdatedAt(now);
    processed.save(ProcessedEvent.builder()
        .handler("status").eventId(event.eventId().toString()).processedAt(now).build());
  }
}
