package com.account.dto;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;

public record CreditRequest(
        @NotNull @Positive @Digits(integer = 17, fraction = 2) BigDecimal amount,
        @Size(max = 256) String reason,
        @NotBlank @Size(max = 100) String fundingReference
) {}
