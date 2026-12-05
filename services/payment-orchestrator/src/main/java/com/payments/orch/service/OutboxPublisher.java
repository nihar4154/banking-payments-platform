package com.payments.orch.service;

import com.payments.orch.client.AccountM2MClient;
import com.payments.orch.domain.Outbox;
import com.payments.orch.domain.Payment;
import com.payments.orch.domain.PaymentState;
import com.payments.orch.repo.OutboxRepo;
import com.payments.orch.repo.PaymentRepo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
@RequiredArgsConstructor
@Slf4j
public class OutboxPublisher {

  private final OutboxRepo outboxRepo;
  private final KafkaTemplate<String, String> kafka;
  private final PaymentRepo payments;
  private final AccountM2MClient accounts;

  @Scheduled(fixedDelayString = "${outbox.publish.fixedDelayMs:5000}")
  @Transactional
  public void publish() {
    for (var row : outboxRepo.lockDue()) {
      var payment = payments.findById(row.getKey()).orElse(null);
      try {
        publish(row, payment);
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException("Payment event publication interrupted", interrupted);
      } catch (ExecutionException | TimeoutException | RuntimeException failure) {
        log.warn("Will retry payment event id={} topic={} key={}", row.getId(), row.getTopic(), row.getKey(), failure);
        row.setNextAttemptAt(OffsetDateTime.now().plusSeconds(30));
        row.setUpdatedAt(OffsetDateTime.now());
        break;
      }
    }
  }

  private void publish(Outbox row, Payment payment) throws InterruptedException, ExecutionException, TimeoutException {
    if (payment != null) {
      var state = payment.getState();
      if (state == PaymentState.BATCHED || state == PaymentState.SUBMITTED || state == PaymentState.POSTED) {
        complete(row, "PUBLISHED");
        return;
      }
      if (state == PaymentState.FUNDS_HELD
          && accounts.protectHoldForSettlement(payment.getDebtorAccountId(), payment.reservationId())) {
        kafka.send(row.getTopic(), row.getKey().toString(), row.getPayloadJson()).get(10, TimeUnit.SECONDS);
        complete(row, "PUBLISHED");
        return;
      }
    }

    log.warn("Payment event needs reservation or settlement reconciliation id={} key={}", row.getId(), row.getKey());
    complete(row, "RECONCILE");
    if (payment != null && payment.getState() == PaymentState.FUNDS_HELD) {
      payments.markReconciliationRequired(payment.getPaymentId(),
          "The ledger could not confirm a capturable reservation. Settlement reconciliation is required.");
    }
  }

  private void complete(Outbox row, String state) {
    row.setState(state);
    row.setNextAttemptAt(null);
    row.setUpdatedAt(OffsetDateTime.now());
  }
}
