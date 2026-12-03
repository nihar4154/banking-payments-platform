package com.nihar.banking.customer.repository;

import com.nihar.banking.customer.model.Customer;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface CustomerRepository extends JpaRepository<Customer, Long> {
  boolean existsByExternalId(String externalId);

  @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
  @org.springframework.data.jpa.repository.Query(
      "select c from Customer c where c.externalId = :id")
  Optional<Customer> lockForKyc(@org.springframework.data.repository.query.Param("id") String id);

  Optional<Customer> findByExternalId(String externalId);

  boolean existsByEmail(String email);
}
