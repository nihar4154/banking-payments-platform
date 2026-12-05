package com.payments.orch.service;

import com.account.dto.HoldStatus;
import com.events.billpay.BillpayStatusEvent;
import com.payments.orch.client.AccountM2MClient;
import com.payments.orch.domain.Payment;
import com.payments.orch.domain.PaymentState;
import com.payments.orch.domain.ProcessedEvent;
import com.payments.orch.repo.DeferredPaymentStatusRepo;
import com.payments.orch.repo.ProcessedEventRepo;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
@Slf4j
public class SettlementStatusService {
  private final DeferredPaymentStatusRepo deferred;
  private final ProcessedEventRepo processed;
  private final AccountM2MClient accounts;
  private final ObjectMapper mapper;

  // Status and assignment consumers call these methods while holding the same payment row lock.
  void receive(Payment payment, BillpayStatusEvent event, String message) {
    if (payment.getState() == PaymentState.POSTED || payment.getState() == PaymentState.FAILED
        || processed.existsByHandlerAndEventId("status", event.eventId().toString())) {
      return;
    }
    if (payment.getState() == PaymentState.PENDING_HOLD) {
      throw new IllegalStateException("Payment has no reservation");
    }
    if (event.batchId() == null || !("POSTED".equalsIgnoreCase(event.status()) || "FAILED".equalsIgnoreCase(event.status()))) {
      throw new IllegalArgumentException("Settlement status requires a batch and a supported outcome");
    }
    if (payment.getBatchId() == null) {
      deferred.record(event, message);
    } else if (payment.getBatchId().equals(event.batchId())) {
      apply(payment, event);
    } else {
      log.warn("Ignoring settlement outcome for a different batch paymentId={} assignedBatchId={} eventBatchId={}",
          payment.getPaymentId(), payment.getBatchId(), event.batchId());
    }
  }

  void reconcileAssignedBatch(Payment payment) {
    for (String message : deferred.findForBatch(payment.getPaymentId(), payment.getBatchId())) {
      receive(payment, mapper.readValue(message, BillpayStatusEvent.class), message);
    }
    deferred.deleteByPayment(payment.getPaymentId());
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
