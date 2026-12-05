package com.payments.orch.service;

import com.account.dto.*;
import com.commons.exception.ConflictException;
import com.payments.orch.client.*;
import com.payments.orch.domain.*;
import com.payments.orch.dto.*;
import com.payments.orch.repo.*;
import feign.FeignException;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PaymentAcceptanceTest {
  final PaymentRepo payments = mock();
  final OutboxRepo outbox = mock();
  final AccountM2MClient accounts = mock();
  final AccountClient userAccounts = mock();
  final PaymentReservation reservations = new PaymentReservation(payments, outbox, accounts, new ObjectMapper());
  final BillPayOrchestrator api = new BillPayOrchestrator(mock(), userAccounts, payments, reservations);
  final LocalDate today = LocalDate.now(ZoneOffset.UTC);
  final UUID account = UUID.randomUUID();
  BillPayRequest request(String invoice, LocalDate date) {
    return new BillPayRequest(account, "utility", invoice, date.toString(),
        new AmountDto(BigDecimal.TEN, "CAD"), null);
  }

  @Test void commitsIntentBeforeReserveAndRecoversUnknownOutcome() {
    var timeout = mock(FeignException.class);
    when(timeout.status()).thenReturn(503);
    var holdId = UUID.randomUUID();
    var hold = new HoldResponse(holdId, BigDecimal.TEN, HoldStatus.ACTIVE, null, null);
    when(accounts.reserve(eq(account), anyString(), any())).thenThrow(timeout).thenReturn(hold);
    when(payments.saveAndFlush(any())).thenAnswer(call -> {
      Payment intent = call.getArgument(0);
      verifyNoInteractions(accounts);
      when(payments.lockById(intent.getPaymentId())).thenReturn(Optional.of(intent));
      when(payments.findByIdempotencyKey("key")).thenReturn(Optional.of(intent));
      return intent;
    });
    var pending = api.acceptBillPay(request("invoice", today), "key");
    assertEquals("PENDING_HOLD", pending.state());
    verifyNoInteractions(outbox);
    var recovered = reservations.reserveIfDue(pending.paymentId());
    assertEquals(holdId, recovered.reservationId());
    assertEquals(PaymentState.FUNDS_HELD, recovered.getState());
    verify(accounts, times(2)).reserve(eq(account), eq("billpay:" + pending.paymentId()), any());
    assertEquals("FUNDS_HELD", api.acceptBillPay(request("invoice", today), "key").state());
    assertThrows(ConflictException.class, () -> api.acceptBillPay(request("other", today), "key"));
    verify(outbox).save(any());
  }

  @Test void replaysPreUpgradePaymentsWithAnOriginalNote() {
    var id = UUID.randomUUID();
    var legacy = Payment.builder().paymentId(id).holdId(id).debtorAccountId(account)
        .billerRefNumber("utility").invoiceReference("invoice").executionDate(today).amountValue(BigDecimal.TEN)
        .amountCcy("CAD").state(PaymentState.POSTED).build();
    when(payments.findByIdempotencyKey("legacy")).thenReturn(Optional.of(legacy));
    var request = new BillPayRequest(account, "utility", "invoice", today.toString(),
        new AmountDto(BigDecimal.TEN, "CAD"), "Original note");

    assertEquals(id, api.acceptBillPay(request, "legacy").paymentId());
    verify(userAccounts).authorizePayment(account);
    verify(userAccounts, never()).owner(account);
    verifyNoInteractions(accounts, outbox);
    assertThrows(ConflictException.class, () -> api.acceptBillPay(request("different", today), "legacy"));
  }

  @Test void rejectsANoteChangeOnAnIntentThatRecordedNoNote() {
    var id = UUID.randomUUID();
    var intent = Payment.builder().paymentId(id).debtorAccountId(account).noteRecorded(true)
        .billerRefNumber("utility").invoiceReference("invoice").executionDate(today).amountValue(BigDecimal.TEN)
        .amountCcy("CAD").state(PaymentState.FAILED).build();
    when(payments.findByIdempotencyKey("current")).thenReturn(Optional.of(intent));
    var changed = new BillPayRequest(account, "utility", "invoice", today.toString(),
        new AmountDto(BigDecimal.TEN, "CAD"), "Changed note");

    assertThrows(ConflictException.class, () -> api.acceptBillPay(changed, "current"));
    verifyNoInteractions(accounts, outbox);
  }

  @Test void scheduledPaymentWaitsUntilExecutionDate() {
    var id = UUID.randomUUID();
    var p = Payment.builder().paymentId(id).state(PaymentState.PENDING_HOLD)
        .executionDate(today.plusDays(1)).build();
    when(payments.lockById(id)).thenReturn(Optional.of(p));
    assertEquals(PaymentState.PENDING_HOLD, reservations.reserveIfDue(id).getState());
    verifyNoInteractions(accounts, outbox);
  }
}
