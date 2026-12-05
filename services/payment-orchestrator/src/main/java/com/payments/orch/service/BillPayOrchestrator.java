package com.payments.orch.service;

import com.commons.exception.ConflictException;
import com.payments.orch.client.AccountClient;
import com.payments.orch.domain.Payment;
import com.payments.orch.domain.PaymentState;
import com.payments.orch.dto.BillPayRequest;
import com.payments.orch.dto.PaymentAcceptedResponse;
import com.payments.orch.repo.PaymentRepo;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class BillPayOrchestrator {
  private final BillPayValidator validator;
  private final AccountClient accounts;
  private final PaymentRepo payments;
  private final PaymentReservation reservations;

  public PaymentAcceptedResponse acceptBillPay(BillPayRequest request, String key) {
    accounts.authorizePayment(request.debtorAccountId());
    Payment intent = payments.findByIdempotencyKey(key).orElseGet(() -> register(request, key));
    if (!intent.getDebtorAccountId().equals(request.debtorAccountId())
        || !intent.getBillerRefNumber().equals(request.billerReferenceNumber())
        || !intent.getInvoiceReference().equals(request.invoiceReference())
        || !intent.getExecutionDate().toString().equals(request.executionDate())
        || intent.getAmountValue().compareTo(request.amount().value()) != 0
        || !intent.getAmountCcy().equals(request.amount().currency())
        || (intent.isNoteRecorded() && !Objects.equals(intent.getNote(), request.note()))) {
      throw new ConflictException("Idempotency key already used for different payment instructions");
    }
    if (intent.getState() == PaymentState.PENDING_HOLD) {
      intent = reservations.reserveIfDue(intent.getPaymentId());
    }
    return new PaymentAcceptedResponse(intent.getPaymentId(), intent.getState().name(),
        "/api/v1/payments/" + intent.getPaymentId());
  }

  private Payment register(BillPayRequest request, String key) {
    validator.validate(request);
    var now = OffsetDateTime.now();
    var intent = Payment.builder()
        .paymentId(UUID.randomUUID()).state(PaymentState.PENDING_HOLD)
        .debtorAccountId(request.debtorAccountId()).billerRefNumber(request.billerReferenceNumber())
        .invoiceReference(request.invoiceReference()).executionDate(LocalDate.parse(request.executionDate()))
        .amountValue(request.amount().value()).amountCcy(request.amount().currency())
        .note(request.note()).noteRecorded(true).idempotencyKey(key).createdAt(now).updatedAt(now).build();
    try {
      // Commit the intent before the first call that can reserve money.
      return payments.saveAndFlush(intent);
    } catch (DataIntegrityViolationException concurrentInsert) {
      return payments.findByIdempotencyKey(key).orElseThrow(() -> concurrentInsert);
    }
  }

  public Payment view(UUID paymentId) {
    var payment = payments.findById(paymentId).orElseThrow();
    accounts.owner(payment.getDebtorAccountId());
    return payment;
  }
}
