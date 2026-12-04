package com.payments.orch.service;

import com.account.dto.CreateHoldRequest;
import com.account.dto.HoldStatus;
import com.events.billpay.BillPayRequested;
import com.payments.orch.client.AccountM2MClient;
import com.payments.orch.domain.*;
import com.payments.orch.repo.*;
import feign.FeignException;
import java.time.*;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentReservation {
  private final PaymentRepo payments;
  private final OutboxRepo outboxRepo;
  private final AccountM2MClient accounts;
  private final ObjectMapper om;

  @Transactional
  public Payment reserveIfDue(UUID id) {
    Payment payment = payments.lockById(id).orElseThrow();
    if (payment.getState() != PaymentState.PENDING_HOLD
        || payment.getExecutionDate().isAfter(LocalDate.now(ZoneOffset.UTC))) return payment;

    var now = OffsetDateTime.now();
    payment.setUpdatedAt(now);
    String key = "billpay:" + id;
    try {
      var hold = accounts.reserve(payment.getDebtorAccountId(), key,
          new CreateHoldRequest(payment.getAmountValue(), "BILLPAY", null, key, payment.getAmountCcy()));
      payment.setHoldId(hold.holdId());
      if (hold.status() != HoldStatus.ACTIVE) {
        payment.setState(PaymentState.FAILED);
        payment.setReason("Reservation is no longer active");
        return payment;
      }
    } catch (FeignException failure) {
      switch (failure.status()) {
        case 400, 404, 409, 422 -> {
          payment.setState(PaymentState.FAILED);
          payment.setReason("Account rejected reservation (HTTP " + failure.status() + ")");
        }
        default -> log.warn("Will retry reservation for payment {} after account response {}", id, failure.status());
      }
      return payment;
    }
    payment.setState(PaymentState.FUNDS_HELD);
    var evt = BillPayRequested.builder()
        .eventId(UUID.randomUUID().toString())
        .paymentId(payment.getPaymentId())
        .debtorAccountId(payment.getDebtorAccountId())
        .billerRefNumber(payment.getBillerRefNumber())
        .invoiceReference(payment.getInvoiceReference())
        .executionDate(payment.getExecutionDate().toString())
        .amountValue(payment.getAmountValue())
        .amountCcy(payment.getAmountCcy())
        .occurredAt(now.toString())
        .schemaVersion("1")
        .channel("billpay")
        .build();

    outboxRepo.save(Outbox.builder()
        .topic("billpay.requested")
        .key(payment.getPaymentId())
        .payloadJson(om.writeValueAsString(evt))
        .state("PENDING")
        .createdAt(now)
        .updatedAt(now)
        .build());

    return payment;
  }
}
