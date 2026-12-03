package com.nihar.banking.customer.service;

import static com.nihar.banking.commons.dto.KycStatus.PENDING;
import static com.nihar.banking.commons.dto.KycStatus.REJECTED;
import static com.nihar.banking.commons.dto.KycStatus.VERIFIED;

import com.nihar.banking.commons.dto.CustomerResponse;
import com.nihar.banking.commons.exception.ConflictException;
import com.nihar.banking.commons.exception.CustomerNotFoundException;
import com.nihar.banking.commons.exception.PreconditionRequiredException;
import com.nihar.banking.commons.exception.VersionMismatchException;
import com.nihar.banking.customer.client.AuthServiceClient;
import com.nihar.banking.customer.client.CustomerRegistrationRequest;
import com.nihar.banking.customer.dto.CustomerCreatedResponse;
import com.nihar.banking.customer.dto.CustomerRequest;
import com.nihar.banking.customer.dto.UpdateCustomerRequest;
import com.nihar.banking.customer.mapper.CustomerMapper;
import com.nihar.banking.customer.model.Customer;
import com.nihar.banking.customer.repository.CustomerRepository;
import com.nihar.banking.customer.util.Fingerprints;
import com.nihar.banking.customer.util.TemporaryPasswords;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class CustomerService {

  /**
   * KYC onboarding only ever provisions customers. Staff accounts are created out of band, so this
   * path must never be able to hand out ROLE_ADMIN.
   */
  private static final String CUSTOMER_ROLE = "ROLE_CUSTOMER";

  private final AuthServiceClient authServiceClient;
  private final CustomerRepository repository;
  private final CustomerMapper mapper;

  public CustomerCreatedResponse create(CustomerRequest request) {

    String externalId = request.getExternalId();
    String email = request.getEmail();

    String fingerprint =
        Fingerprints.customerCreate(
            request.getFirstName(),
            request.getLastName(),
            request.getEmail(),
            request.getPhone(),
            request.getAddress());

    Optional<Customer> existing = repository.findByExternalId(externalId);
    if (existing.isPresent()) {
      return replay(existing.get(), fingerprint);
    }

    Customer entity = mapper.toEntity(request);
    entity.setActive(false);
    entity.setKycStatus(PENDING);
    entity.setRequestFingerprint(fingerprint);
    try {
      return mapper.toCreateResponse(repository.saveAndFlush(entity));
    } catch (DataIntegrityViolationException exception) {
      // The repository insert transaction has rolled back. Read the winning registration.
      Optional<Customer> winner = repository.findByExternalId(externalId);
      if (winner.isPresent()) {
        return replay(winner.get(), fingerprint);
      }
      if (repository.existsByEmail(email)) {
        throw new ConflictException("Email already registered", exception);
      }
      throw exception;
    }
  }

  private CustomerCreatedResponse replay(Customer existing, String fingerprint) {
    String stored = existing.getRequestFingerprint();
    // An unchanged legacy row still contains the original request fields.
    if (fingerprint.startsWith("v2:") && !stored.startsWith("v2:") && existing.getVersion() == 0) {
      stored =
          Fingerprints.customerCreate(
              existing.getFirstName(),
              existing.getLastName(),
              existing.getEmail(),
              existing.getPhone(),
              existing.getAddress());
    }
    if (!fingerprint.equals(stored)) {
      throw new ConflictException("Same externalId used with different data");
    }
    return mapper.toCreateResponse(existing);
  }

  private Customer findCustomer(String externalId) {
    return repository
        .findByExternalId(externalId)
        .orElseThrow(() -> new CustomerNotFoundException("Customer not found: " + externalId));
  }

  public CustomerResponse getByExternalId(String externalId) {
    return mapper.toResponse(findCustomer(externalId));
  }

  public boolean exists(String externalId) {
    return repository.existsByExternalId(externalId);
  }

  public boolean existsByEmail(String email) {
    return repository.existsByEmail(email);
  }

  public Integer updateCustomer(String id, UpdateCustomerRequest request, Integer expected) {
    Customer c = findCustomer(id);

    if (expected == null) throw new PreconditionRequiredException("If-Match header required");
    if (!expected.equals(c.getVersion())) {
      throw new VersionMismatchException(
          "Stale version. Current=" + c.getVersion() + ", If-Match=" + expected);
    }

    if (request.getFullName() != null) {
      String[] parts = request.getFullName().strip().split("\\s+", 2);
      c.setFirstName(parts[0]);
      c.setLastName(parts[1]);
    }
    mapper.updateCustomerFromRequest(request, c);
    return saveVersion(c);
  }

  @org.springframework.transaction.annotation.Transactional
  public Integer updateKycStatus(String id, String kycStatus) {
    Customer c =
        repository
            .lockForKyc(id)
            .orElseThrow(() -> new CustomerNotFoundException("Customer not found: " + id));
    if (REJECTED.name().equalsIgnoreCase(kycStatus)) {
      if (c.getKycStatus() == VERIFIED) {
        throw new ConflictException("A verified identity cannot be rejected through onboarding");
      }
      if (c.getKycStatus() != REJECTED) {
        c.setKycStatus(REJECTED);
        c.setActive(false);
        return saveVersion(c);
      }
      return c.getVersion();
    }

    if (VERIFIED.name().equalsIgnoreCase(kycStatus) && c.getKycStatus() != VERIFIED) {
      // One-time password: the customer sets their own via a reset link, and no
      // two customers share a credential.
      CustomerRegistrationRequest request =
          new CustomerRegistrationRequest(
              c.getEmail(), TemporaryPasswords.generate(), c.getExternalId(), CUSTOMER_ROLE);
      try {
        authServiceClient.registerCustomer(request);
      } catch (feign.FeignException.Conflict conflict) {
        throw new ConflictException("Identity already registered", conflict);
      } catch (feign.FeignException failure) {
        throw new org.springframework.web.server.ResponseStatusException(
            org.springframework.http.HttpStatus.BAD_GATEWAY, "Identity provisioning failed");
      }
      c.setKycStatus(VERIFIED);
      c.setActive(true);
      return saveVersion(c);
    }
    return c.getVersion();
  }

  private Integer saveVersion(Customer customer) {
    try {
      return repository.saveAndFlush(customer).getVersion();
    } catch (OptimisticLockingFailureException exception) {
      throw new VersionMismatchException("Customer was updated concurrently", exception);
    }
  }
}
