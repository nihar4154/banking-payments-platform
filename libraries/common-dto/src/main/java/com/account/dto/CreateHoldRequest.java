package com.account.dto;


import java.math.BigDecimal;
import java.time.LocalDateTime;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;


public record CreateHoldRequest(
        @NotNull @Positive @jakarta.validation.constraints.Digits(integer = 17, fraction = 2) BigDecimal amount,
        String reason,
        LocalDateTime releaseAt,
        String idempotencyKey,
        String currency
) {
    public CreateHoldRequest withIdempotencyKey(String k) {
        return new CreateHoldRequest(this.amount(), this.reason(), this.releaseAt(), k, currency);
    }
}