package com.account.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.account.dto.*;
import com.account.mapper.AccountMapper;
import com.account.model.*;
import com.account.repository.AccountHoldRepository;
import com.account.repository.AccountRepository;
import com.commons.exception.OwnerAccessDeniedException;
import com.commons.exception.VersionMismatchException;
import com.commons.exception.ConflictException;
import com.commons.exception.ValidationException;
import com.commons.security.CurrentUser;
import com.account.dto.TransactionRequest;
import com.account.model.Transaction;
import com.account.mapper.TransactionMapper;
import org.apache.commons.codec.digest.DigestUtils;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AccountService {

	private final AccountRepository accountRepo;
	private final AccountHoldRepository holdRepo;
	private final AccountMapper mapper;
	private final TransactionService transactionService;
	private final TransactionMapper transactionMapper;

	private final CurrentUser currentUser;
    private final TransactionTemplate transactions;

	/* ---------------- Utility ---------------- */

	private static String fingerprintForCreate(AccountRequest r, String idempotencyKey) {
		if (idempotencyKey != null && !idempotencyKey.isBlank())
			return idempotencyKey.trim();
		// Stable fingerprint for idempotent account create
		String base = (r.customerId() + "|" + r.accountType() + "|" + r.accountSubType() + "|" + r.currency() + "|"
				+ r.nickname() + "|" + r.displayName()).toUpperCase();
		return Integer.toHexString(base.hashCode());
	}

	private BigDecimal activeHoldsTotal(UUID accountId) {
		return holdRepo.findByAccountIdAndStatus(accountId, HoldStatus.ACTIVE).stream().map(AccountHold::getAmount)
				.reduce(BigDecimal.ZERO, BigDecimal::add);

	}

	private void ensureOwnerOrAdmin(Account a) {
		
		
		if (currentUser.hasScope("admin:accounts"))
			return;
		
		
		var me = currentUser.customerId().orElseThrow(() -> new OwnerAccessDeniedException());
		
		if (!a.getCustomerId().equals(me)) {
			throw new OwnerAccessDeniedException();
		}
	}

	private Transaction emitTransaction(Account acc, String type, BigDecimal amount, String reason, boolean posting,
			BigDecimal balanceAfterOrNull) {

		String currency = acc.getCurrency();

// Build DTO
		TransactionRequest req = new TransactionRequest(acc.getId(), // accountId
				amount, // amount
				currency, // currency
				type, // type: DEBIT/CREDIT/HOLD_PLACED/HOLD_RELEASED
				reason, // reason
				posting ? balanceAfterOrNull : null, // balanceAfter (only for postings)
				OffsetDateTime.now(ZoneOffset.UTC) // occurredAt
		);

// Map to JPA entity
		Transaction tx = transactionMapper.toEntity(req);

		String fingerprint = DigestUtils.sha256Hex(
				acc.getId().toString() + type + amount.toPlainString() + reason + req.occurredAt().toString());
		tx.setRequestFingerprint(fingerprint);

// Persist using same DB + same Spring transaction
		return transactionService.save(tx);
	}

	/* ---------------- Queries ---------------- */

	public List<AccountResponse> listAll() {
		return accountRepo.findAll().stream().map(mapper::toDto).toList();
	}

	public AccountResponse get(UUID id) {
		Account account = accountRepo.findById(id).orElseThrow(() -> new IllegalArgumentException("Account not found"));
        ensureOwnerOrAdmin(account);
        return mapper.toDto(account);
	}

	public AccountBalanceResponse getBalance(UUID id) {
		Account a = accountRepo.findById(id).orElseThrow(() -> new IllegalArgumentException("Account not found"));
		ensureOwnerOrAdmin(a);
		BigDecimal holds = activeHoldsTotal(id);
		BigDecimal available = a.getBalance().subtract(holds);
		return new AccountBalanceResponse(a.getBalance(), holds, available);
	}

	/** NEW: used by GET /customer/{id}/accounts */
	public List<AccountResponse> findByCustomerId(String customerId) {
		if (!currentUser.hasScope("admin:accounts") && !currentUser.customerId().filter(customerId::equals).isPresent()) throw new OwnerAccessDeniedException();
        return accountRepo.findByCustomerId(customerId).stream().map(mapper::toDto).toList();
	}

	/** NEW: used by PATCH /accounts/{id}/status */
	@Transactional
	public void updateStatus(UUID id, AccountStatus status) {
		Account a = accountRepo.findById(id).orElseThrow(() -> new IllegalArgumentException("Account not found"));
		ensureOwnerOrAdmin(a);
		a.setStatus(status);
		accountRepo.save(a);
	}

	/** NEW: used by GET /accounts/{id}/owner */
	public String getCustomerIdForAccount(UUID id) {
		Account a = accountRepo.findById(id).orElseThrow(() -> new IllegalArgumentException("Account not found"));
		ensureOwnerOrAdmin(a);
		return a.getCustomerId();
	}

	/* ---------------- Commands ---------------- */

	@Transactional
	public AccountResponse create(AccountRequest request, String idempotencyKey) {
		String fp = fingerprintForCreate(request, idempotencyKey);

		Optional<Account> existing = accountRepo.findByRequestFingerprint(fp);
		if (existing.isPresent()) {
			Account a = existing.get();
            ensureOwnerOrAdmin(a);
			return mapper.toDto(a);
		}

		Account entity = mapper.toEntity(request);
		ensureOwnerOrAdmin(entity);
		entity.setRequestFingerprint(fp);
		if (request.openingBalance() != null && request.openingBalance().signum() != 0) {
            throw new ValidationException("Opening balance must be zero");
        }
        entity.setBalance(BigDecimal.ZERO);

		// naive account number generator — replace with real BIN/range later
		entity.setAccountNumber("9" + Math.abs((int) System.nanoTime()));

		return mapper.toDto(accountRepo.save(entity));
	}

    public AccountResponse credit(UUID id, CreditRequest r, Integer expectedVersion) {
        try {
            return transactions.execute(status -> postCredit(id, r, expectedVersion));
        } catch (DataIntegrityViolationException failure) {
            // A different account can commit this globally unique reference while this credit is in progress.
            var existing = transactionService.findFunding(r.fundingReference());
            if (existing.isPresent()) {
                verifyFundingReference(id, r, existing.get());
                return mapper.toDto(accountRepo.findById(id).orElseThrow());
            }
            throw failure;
        }
    }

    private void verifyFundingReference(UUID id, CreditRequest request, Transaction credit) {
        if (!id.equals(credit.getAccountId()) || credit.getAmount().compareTo(request.amount()) != 0) {
            throw new ConflictException("Funding reference already used for another posting");
        }
    }

    private AccountResponse postCredit(UUID id, CreditRequest r, Integer expectedVersion) {
		Account a = accountRepo.lockById(id).orElseThrow(() -> new IllegalArgumentException("Account not found"));
		var existing = transactionService.findFunding(r.fundingReference());
        if (existing.isPresent()) {
            verifyFundingReference(id, r, existing.get());
            return mapper.toDto(a);
        }

		if (expectedVersion != null && !expectedVersion.equals(a.getVersion())) {
			throw new VersionMismatchException("ETag mismatch");
		}
		a.setBalance(a.getBalance().add(r.amount()));

		Account saved = accountRepo.saveAndFlush(a);

		emitTransaction(saved, "CREDIT", r.amount(), r.reason(), true, saved.getBalance()).setFundingReference(r.fundingReference());
		return mapper.toDto(saved);
	}

	@Transactional(propagation = Propagation.REQUIRED)
	public AccountResponse debit(UUID id, PostingRequest r, Integer expectedVersion) {
		Account a = accountRepo.lockById(id).orElseThrow(() -> new IllegalArgumentException("Account not found"));
		ensureOwnerOrAdmin(a);
		if (expectedVersion != null && !expectedVersion.equals(a.getVersion())) {
			throw new VersionMismatchException("ETag mismatch");
		}

		BigDecimal holds = activeHoldsTotal(id);
		BigDecimal available = a.getBalance().subtract(holds);
		if (r.amount().compareTo(available) > 0) {
			throw new IllegalArgumentException("Insufficient available funds");
		}
		a.setBalance(a.getBalance().subtract(r.amount()));

		Account saved = accountRepo.saveAndFlush(a);

		emitTransaction(saved, "DEBIT", r.amount(), r.reason(), true, saved.getBalance());
		return mapper.toDto(saved);
	}

	@Transactional(propagation = Propagation.REQUIRED)
	public HoldResponse createHold(UUID accountId, CreateHoldRequest r) {
        return createHold(accountId, r, false);
    }

    @Transactional
    public HoldResponse createPaymentHold(UUID accountId, CreateHoldRequest request) {
        return createHold(accountId, request, true);
    }

    private HoldResponse createHold(UUID accountId, CreateHoldRequest r, boolean paymentManaged) {
		Account a = accountRepo.lockById(accountId)
				.orElseThrow(() -> new IllegalArgumentException("Account not found"));
		ensureOwnerOrAdmin(a);

		String currency = r.currency();
        // Older bill-pay clients only supported CAD and omitted the currency field.
        if (currency == null && "BILLPAY".equals(r.reason())) currency = "CAD";
        if (currency != null && !a.getCurrency().equals(currency)) {
            throw new ValidationException("Hold currency must match the account currency");
        }
        String fp = (r.idempotencyKey() != null && !r.idempotencyKey().isBlank()) ? r.idempotencyKey().trim() : null;
		if (fp != null && fp.startsWith("billpay:") && !currentUser.hasScope("admin:accounts")) {
            throw new OwnerAccessDeniedException();
        }
        if (fp != null) {
			Optional<AccountHold> ex = holdRepo.findByRequestFingerprint(fp);
			if (ex.isPresent()) {
				AccountHold h = ex.get();
                if (!accountId.equals(h.getAccountId())) throw new OwnerAccessDeniedException();
				if (h.getAmount().compareTo(r.amount()) != 0 || h.isPaymentManaged() != paymentManaged
                        || !java.util.Objects.equals(h.getReason(), r.reason())) {
                    throw new ConflictException("Hold key already used for different instructions");
                }
                return new HoldResponse(h.getId(), h.getAmount(), h.getStatus(), h.getCreatedAt(), h.getReleaseAt());
			}
		}

		if (a.getStatus() != AccountStatus.ACTIVE) throw new ConflictException("Account is not active");
        BigDecimal holds = activeHoldsTotal(accountId);
		BigDecimal available = a.getBalance().subtract(holds);
		if (r.amount().compareTo(available) > 0) {
			throw new com.commons.exception.InsufficientFundsException();
		}

		AccountHold h = AccountHold.builder().accountId(accountId).amount(r.amount()).status(HoldStatus.ACTIVE)
				.reason(r.reason()).releaseAt(r.releaseAt()).requestFingerprint(fp).paymentManaged(paymentManaged).build();

		h = holdRepo.save(h);
		emitTransaction(a, "HOLD_PLACED", r.amount(), r.reason(), true, a.getBalance());

		return new HoldResponse(h.getId(), h.getAmount(), h.getStatus(), h.getCreatedAt(), h.getReleaseAt());
	}

	@Transactional(propagation = Propagation.REQUIRED)
	public HoldResponse releaseHold(UUID accountId, UUID holdId, String reason) {
		Account a = accountRepo.lockById(accountId).orElseThrow();
        ensureOwnerOrAdmin(a);
        AccountHold h = holdRepo.lockForPosting(accountId, holdId).orElseThrow(() -> new IllegalArgumentException("Hold not found"));
        if (h.isPaymentManaged() && !currentUser.hasScope("admin:accounts")) {
            throw new OwnerAccessDeniedException();
        }
		if (h.getStatus() != HoldStatus.ACTIVE) {
			return new HoldResponse(h.getId(), h.getAmount(), h.getStatus(), h.getCreatedAt(), h.getReleaseAt());
		}

		h.setStatus(HoldStatus.RELEASED);
		h.setReason(reason);
		h = holdRepo.save(h);

		emitTransaction(a, "HOLD_RELEASED", h.getAmount(), reason, true, a.getBalance());

		return new HoldResponse(h.getId(), h.getAmount(), h.getStatus(), h.getCreatedAt(), h.getReleaseAt());
	}

    @Transactional(readOnly = true)
    public boolean isHoldCapturable(UUID accountId, UUID holdId) {
        return holdRepo.findByAccountIdAndId(accountId, holdId)
                .filter(AccountService::isCapturable)
                .isPresent();
    }

    private static boolean isCapturable(AccountHold hold) {
        return hold.getStatus() == HoldStatus.ACTIVE
                && hold.getReleaseAt() != null
                && hold.getReleaseAt().isAfter(LocalDateTime.now(ZoneOffset.UTC));
    }

    @Transactional
    public boolean protectHoldForSettlement(UUID accountId, UUID holdId) {
        accountRepo.lockById(accountId).orElseThrow();
        var hold = holdRepo.lockForPosting(accountId, holdId).orElse(null);
        if (hold == null || !hold.isPaymentManaged() || !isCapturable(hold)) {
            return false;
        }
        hold.setProtectedForSettlement(true);
        return true;
    }

    private static boolean isCapturable(AccountHold hold) {
        return hold.getStatus() == HoldStatus.ACTIVE && (hold.isProtectedForSettlement()
                || (hold.getReleaseAt() != null && hold.getReleaseAt().isAfter(LocalDateTime.now(ZoneOffset.UTC))));
    }

    @Transactional
    public void captureHold(UUID accountId, UUID holdId) {
        Account account = accountRepo.lockById(accountId).orElseThrow();
        AccountHold hold = holdRepo.lockForPosting(accountId, holdId).orElseThrow();
        if (hold.getStatus() == HoldStatus.CAPTURED) return;
        if (!isCapturable(hold)) {
            throw new ConflictException("Only an active hold can be captured");
        }
        account.setBalance(account.getBalance().subtract(hold.getAmount()));
        hold.setStatus(HoldStatus.CAPTURED);
        emitTransaction(account, "DEBIT", hold.getAmount(), hold.getReason(), true, account.getBalance());
    }
}
