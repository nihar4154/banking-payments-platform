package com.payments.orch.dto;

import jakarta.validation.constraints.*;
import java.util.Map;
import java.util.UUID;

public record BillPayRequest(
  @NotNull UUID debtorAccountId,
  @NotBlank @Size(max=64) String billerReferenceNumber,
  @NotBlank @Size(max=128) String invoiceReference,
  @NotBlank String executionDate,          // yyyy-MM-dd
  @NotNull @jakarta.validation.Valid AmountDto amount,
  String note
 
) {}
