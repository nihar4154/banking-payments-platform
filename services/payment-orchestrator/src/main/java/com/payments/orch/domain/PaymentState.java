package com.payments.orch.domain;

public enum PaymentState {
  PENDING_HOLD, FUNDS_HELD, BATCHED, SUBMITTED, POSTED, FAILED, RECONCILE
}
