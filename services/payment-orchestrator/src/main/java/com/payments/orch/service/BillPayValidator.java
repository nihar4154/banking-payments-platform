package com.payments.orch.service;

import com.payments.orch.dto.BillPayRequest;
import com.payments.orch.client.BillerRegistryClient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

@Component
@RequiredArgsConstructor
public class BillPayValidator {
  private final BillerRegistryClient registry;

  public void validate(BillPayRequest r) {
    if (!registry.isActive(r.billerReferenceNumber())) {
      throw new com.commons.exception.ValidationException("BILLER_INACTIVE");
    }
    LocalDate exec;
    try {
      exec = LocalDate.parse(r.executionDate());
    } catch (java.time.format.DateTimeParseException invalidDate) {
      throw new com.commons.exception.ValidationException("Invalid execution date");
    }
    if (exec.isBefore(LocalDate.now(java.time.ZoneOffset.UTC))) {
      throw new com.commons.exception.ValidationException("EXECUTION_DATE_PAST");
    }
    if (!"CAD".equals(r.amount().currency())) {
      throw new com.commons.exception.ValidationException("CURRENCY_NOT_ALLOWED");
    }
  }
}
