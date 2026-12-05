package com.payments.orch.service;

import com.account.dto.HoldStatus;
import tools.jackson.databind.ObjectMapper;
import com.payments.orch.client.AccountM2MClient;
import com.payments.orch.domain.Payment;
import com.payments.orch.domain.PaymentState;
import com.payments.orch.domain.ProcessedEvent;
import com.events.billpay.BillpayStatusEvent;
import com.payments.orch.repo.PaymentRepo;
import com.payments.orch.repo.ProcessedEventRepo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;

@Component
@RequiredArgsConstructor
@Slf4j
public class StatusConsumer {
  private final PaymentRepo paymentRepo;
  private final ProcessedEventRepo processed;
  private final ObjectMapper om;
  private final AccountM2MClient accountM2MClient;


  @KafkaListener(topics="billpay.status", groupId="${spring.kafka.consumer.group-id}")
  @Transactional
  public void onMessage(String message) throws Exception {
    var evt = om.readValue(message, BillpayStatusEvent.class);
    Payment p = paymentRepo.lockById(evt.paymentId()).orElseThrow();
    if (processed.existsByHandlerAndEventId("status", evt.eventId().toString())) return;
    if (p.getState() == PaymentState.POSTED || p.getState() == PaymentState.FAILED) return;
    if (p.getState() == PaymentState.PENDING_HOLD) throw new IllegalStateException("Payment has no reservation");

    String reason = evt.reason();
    if ("POSTED".equalsIgnoreCase(evt.status())) {
      accountM2MClient.capture(p.getDebtorAccountId(), p.reservationId());
      p.setState(PaymentState.POSTED);
    } else if ("FAILED".equalsIgnoreCase(evt.status())) {
      var hold = accountM2MClient.releaseHold(p.getDebtorAccountId(), p.reservationId());
      if (hold.status() == HoldStatus.CAPTURED) {
        p.setState(PaymentState.POSTED);
        reason = null;
      } else {
        p.setState(PaymentState.FAILED);
      }
    } else {
      throw new IllegalArgumentException("Unknown settlement status");
    }
    p.setReason(reason);
    p.setUpdatedAt(OffsetDateTime.now());

    processed.save(ProcessedEvent.builder()
        .handler("status").eventId(evt.eventId().toString())
        .processedAt(OffsetDateTime.now()).build());
  }
}
