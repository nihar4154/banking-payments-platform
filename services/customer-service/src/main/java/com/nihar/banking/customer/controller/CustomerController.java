package com.nihar.banking.customer.controller;

import com.nihar.banking.commons.dto.CustomerResponse;
import com.nihar.banking.customer.dto.CustomerCreatedResponse;
import com.nihar.banking.customer.dto.CustomerRequest;
import com.nihar.banking.customer.dto.UpdateCustomerRequest;
import com.nihar.banking.customer.dto.UpdateKycStatusRequest;
import com.nihar.banking.customer.service.CustomerService;
import jakarta.validation.Valid;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class CustomerController {

  private final CustomerService service;

  @PostMapping("/customers")
  public ResponseEntity<CustomerCreatedResponse> createCustomer(
      @Valid @RequestBody CustomerRequest request) {
    CustomerCreatedResponse body = service.create(request);
    URI loc =
        UriComponentsBuilder.fromPath("/api/v1/customers")
            .pathSegment(body.getExternalId())
            .build()
            .encode()
            .toUri();
    return ResponseEntity.created(loc).body(body);
  }

  @GetMapping("/customers/{externalId}")
  @PreAuthorize("hasAuthority('SCOPE_fdx:customers.read')")
  public ResponseEntity<CustomerResponse> getCustomerByExternalId(@PathVariable String externalId) {
    CustomerResponse dto = service.getByExternalId(externalId);
    return ResponseEntity.ok()
        .eTag("\"" + dto.getVersion() + "\"") // RFC: ETag is a quoted string
        .body(dto);
  }

  @GetMapping("/customers/health")
  public ResponseEntity<String> health() {
    return ResponseEntity.ok("Customer Service is up");
  }

  @GetMapping("/customers/exists")
  @PreAuthorize("hasAuthority('SCOPE_fdx:customers.read')")
  public ResponseEntity<Boolean> existsByEmail(@RequestParam String email) {
    return ResponseEntity.ok(service.existsByEmail(email));
  }

  @GetMapping("/customers/{externalId}/exists")
  @PreAuthorize("hasAuthority('SCOPE_fdx:customers.read')")
  public boolean exists(@PathVariable String externalId) {
    return service.exists(externalId);
  }

  @PreAuthorize("hasAuthority('SCOPE_fdx:customers.write')")
  @PatchMapping("/customers/{id}")
  public ResponseEntity<Void> updateCustomer(
      @PathVariable String id,
      @RequestHeader(name = "If-Match", required = false) String ifMatch,
      @Valid @RequestBody UpdateCustomerRequest request) {

    Integer expected = parseIfMatch(ifMatch);
    Integer newVersion = service.updateCustomer(id, request, expected);

    return ResponseEntity.ok().eTag("\"" + newVersion + "\"").build();
  }

  @PreAuthorize("hasAuthority('SCOPE_admin:users.write')")
  @PatchMapping("/customers/{id}/kyc-status")
  public ResponseEntity<Void> updateKycStatus(
      @PathVariable String id, @Valid @RequestBody UpdateKycStatusRequest request) {

    Integer newVersion = service.updateKycStatus(id, request.getKycStatus());

    return ResponseEntity.noContent().eTag("\"" + newVersion + "\"").build();
  }

  private Integer parseIfMatch(String ifMatch) {
    if (ifMatch == null || ifMatch.isBlank()) {
      return null;
    }
    String value = ifMatch.trim();
    if (value.length() > 1 && value.startsWith("\"") && value.endsWith("\"")) {
      value = value.substring(1, value.length() - 1);
    }
    try {
      return Integer.parseUnsignedInt(value);
    } catch (NumberFormatException exception) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Invalid If-Match version", exception);
    }
  }
}
