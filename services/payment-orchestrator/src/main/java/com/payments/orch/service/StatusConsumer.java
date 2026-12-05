package com.payments.orch.service;

import com.events.billpay.BillpayStatusEvent;
import com.payments.orch.repo.PaymentRepo;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
public class StatusConsumer {
  private final PaymentRepo payments;
  private final SettlementStatusService statuses;
  private final ObjectMapper mapper;

  @KafkaListener(topics = "billpay.status", groupId = "${spring.kafka.consumer.group-id}")
  @Transactional
  public void onMessage(String message) {
    var event = mapper.readValue(message, BillpayStatusEvent.class);
    var payment = payments.lockById(event.paymentId()).orElseThrow();
    statuses.receive(payment, event, message);
  }
}
