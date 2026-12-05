package com.payments.orch.client;

import java.util.UUID;

import com.account.dto.AccountResponse;
import com.account.dto.CreateHoldRequest;
import com.account.dto.HoldResponse;
import com.account.dto.PostingRequest;
import com.commons.security.FeignTokenRelayConfig;

import jakarta.validation.Valid;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

@FeignClient(
        name = "account-servicem2m",
        url = "${account.service.url}",         
        configuration = com.payments.orch.security.FeignM2MOAuth2Config.class
)
public interface AccountM2MClient {
      @PostMapping("/api/v1/accounts/{id}/payment-holds")
      HoldResponse reserve(@PathVariable("id") UUID accountId,
                           @RequestHeader("Idempotency-Key") String key,
                           @RequestBody CreateHoldRequest request);


   
      @PostMapping("/api/v1/accounts/{id}/holds/{holdId}/protect-for-settlement")
      boolean protectHoldForSettlement(@PathVariable("id") UUID accountId, @PathVariable("holdId") UUID holdId);

	  @PostMapping("/api/v1/accounts/{accountId}/holds/{holdId}/release")
	  HoldResponse releaseHold(
	      @PathVariable("accountId") UUID accountId,
	      @PathVariable("holdId") UUID holdId
	  );
    
    
	  @PostMapping("/api/v1/accounts/{id}/holds/{holdId}/capture")
      void capture(@PathVariable("id") UUID id, @PathVariable("holdId") UUID holdId);
}
