package com.nihar.banking.customer.repository;

import com.nihar.banking.customer.model.Customer;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface CustomerRepository extends JpaRepository<Customer, Long> {
  boolean existsByExternalId(String externalId);

  boolean existsByEmailAndExternalIdNot(String email, String externalId);

  Optional<Customer> findByExternalId(String externalId);

  boolean existsByEmail(String email);
}
