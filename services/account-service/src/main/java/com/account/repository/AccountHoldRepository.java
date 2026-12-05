package com.account.repository;

import com.account.dto.HoldStatus;
import com.account.model.AccountHold;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;



public interface AccountHoldRepository extends JpaRepository<AccountHold, UUID> {
    List<AccountHold> findByAccountIdAndStatus(UUID accountId, HoldStatus status);
    Optional<AccountHold> findByRequestFingerprint(String fingerprint);
    Optional<AccountHold> findByAccountIdAndId(UUID accountId, UUID holdId);
    
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from AccountHold h where h.accountId = ?1 and h.id = ?2")
    Optional<AccountHold> lockForPosting(UUID accountId, UUID holdId);

    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.transaction.annotation.Transactional
    @Query("update AccountHold h set h.status = :expired, h.updatedAt = :cutoff where h.status = :active and h.protectedForSettlement = false and h.releaseAt <= :cutoff")
    int expireDue(HoldStatus active, HoldStatus expired, LocalDateTime cutoff);

}