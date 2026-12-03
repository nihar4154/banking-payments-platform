package com.payments.orch.client;

import java.util.UUID;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

@FeignClient(name="registry", configuration = com.commons.security.FeignTokenRelayConfig.class, url="${biller.service.url}")
public interface BillerRegistryClient {
  @GetMapping("/api/v1/billers/{billerId}/active")
  boolean isActive(@PathVariable("billerId") String referenceNumber);
}
