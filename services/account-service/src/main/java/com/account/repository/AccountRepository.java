package com.account.repository;


import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.account.model.Account;

public interface AccountRepository extends JpaRepository<Account, UUID> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select a from Account a where a.id = ?1")
    Optional<Account> lockById(UUID id);

    List<Account> findByCustomerId(String customerId);
    Optional<Account> findByRequestFingerprint(String fingerprint);
    Optional<Account> findByAccountNumber(String accountNumber);
}
