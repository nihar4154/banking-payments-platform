package com.payments.orch.service;

import com.payments.orch.domain.PaymentState;
import com.payments.orch.repo.PaymentRepo;
import java.time.LocalDate;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class ReservationRecovery {
  private final PaymentRepo payments;
  private final PaymentReservation reservations;

  @Scheduled(fixedDelayString = "${payments.reservation.delay-ms:5000}")
  public void resumeDuePayments() {
    var due = payments.findTop100ByStateAndExecutionDateLessThanEqualOrderByUpdatedAtAsc(
        PaymentState.PENDING_HOLD, LocalDate.now(ZoneOffset.UTC));
    for (var payment : due) {
      try {
        reservations.reserveIfDue(payment.getPaymentId());
      } catch (RuntimeException failure) {
        log.error("Failed to resume payment {}", payment.getPaymentId(), failure);
      }
    }
  }
}
