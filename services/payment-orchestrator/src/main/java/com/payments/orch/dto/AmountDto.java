package com.payments.orch.dto;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;

public record AmountDto(
  @NotNull @Digits(integer=16, fraction=2) @DecimalMin(value="0.01") BigDecimal value,
  @NotBlank @Pattern(regexp="^[A-Z]{3}$") String currency
) {}
