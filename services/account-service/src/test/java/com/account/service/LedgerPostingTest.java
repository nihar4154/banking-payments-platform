package com.account.service;

import com.account.controller.AccountController;
import com.account.dto.*;
import com.account.model.Account;
import com.account.repository.AccountHoldRepository;
import com.account.repository.AccountRepository;
import com.account.repository.TransactionRepository;
import com.commons.exception.ConflictException;
import com.commons.exception.OwnerAccessDeniedException;
import com.commons.exception.ValidationException;
import com.commons.security.CurrentUser;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:ledger", "spring.datasource.username=sa",
        "spring.datasource.password=", "spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=create-drop",
        "AUTH0_ISSUER_URI=https://test.invalid/", "AUTH0_AUDIENCE=bank"})
class LedgerPostingTest {
    @Autowired AccountService service;
    @Autowired AccountController controller;
    @Autowired AccountRepository accounts;
    @Autowired AccountHoldRepository holds;
    @MockitoSpyBean TransactionService transactionService;
    @Autowired TransactionRepository transactions;
    @MockitoBean CurrentUser caller;

    private Account account(AccountStatus status) {
        when(caller.hasScope("admin:accounts")).thenReturn(true);
        return accounts.save(Account.builder().accountNumber(UUID.randomUUID().toString().substring(0, 18))
                .customerId("owner").accountType(AccountType.SAVINGS).accountSubType(AccountSubType.PERSONAL)
                .currency("CAD").status(status).balance(new BigDecimal("100")).build());
    }

    private CreateHoldRequest hold(String currency) {
        return new CreateHoldRequest(new BigDecimal("75"), "BILLPAY", null, UUID.randomUUID().toString(), currency);
    }

    @Test void competingReservationsAndRepeatedCapture() throws Exception {
        UUID id = account(AccountStatus.ACTIVE).getId();
        var start = new CountDownLatch(1);
        Callable<HoldResponse> reserve = () -> {
            start.await();
            try { return service.createHold(id, hold("CAD")); }
            catch (com.commons.exception.InsufficientFundsException insufficient) { return null; }
        };
        try (var threads = Executors.newFixedThreadPool(2)) {
            var first = threads.submit(reserve);
            var second = threads.submit(reserve);
            start.countDown();
            var one = first.get(10, TimeUnit.SECONDS);
            var two = second.get(10, TimeUnit.SECONDS);
            assertTrue((one == null) ^ (two == null));
            UUID held = (one != null ? one : two).holdId();
            service.captureHold(id, held);
            service.captureHold(id, held);
            assertEquals(0, accounts.findById(id).orElseThrow().getBalance().compareTo(new BigDecimal("25")));
            assertEquals(2, transactions.findByAccountIdOrderByOccurredAtDesc(id).size());
        }
    }

    @Test void paymentHoldSurvivesCustomerReleaseAndExpiryAfterDispatch() {
        UUID id = account(AccountStatus.ACTIVE).getId();
        var hold = service.createPaymentHold(id, hold("CAD"));
        when(caller.hasScope("admin:accounts")).thenReturn(false);
        when(caller.customerId()).thenReturn(Optional.of("owner"));
        assertThrows(OwnerAccessDeniedException.class, () -> service.releaseHold(id, hold.holdId(), "manual_release"));

        var regular = service.createHold(id, new CreateHoldRequest(BigDecimal.ONE, "manual",
                null, UUID.randomUUID().toString(), "CAD"));
        assertEquals(HoldStatus.RELEASED, service.releaseHold(id, regular.holdId(), "manual_release").status());

        var legacy = service.createHold(id, new CreateHoldRequest(BigDecimal.ONE, "BILLPAY",
                null, UUID.randomUUID().toString(), "CAD"));
        assertThrows(OwnerAccessDeniedException.class, () -> service.releaseHold(id, legacy.holdId(), "manual_release"));
        assertTrue(service.protectHoldForSettlement(id, legacy.holdId()));

        assertTrue(service.protectHoldForSettlement(id, hold.holdId()));
        assertTrue(service.protectHoldForSettlement(id, hold.holdId()));
        var protectedHold = holds.findById(hold.holdId()).orElseThrow();
        protectedHold.setReleaseAt(LocalDateTime.now(ZoneOffset.UTC).minusDays(1));
        holds.saveAndFlush(protectedHold);
        holds.expireDue(HoldStatus.ACTIVE, HoldStatus.EXPIRED, LocalDateTime.now(ZoneOffset.UTC));
        assertEquals(HoldStatus.ACTIVE, holds.findById(hold.holdId()).orElseThrow().getStatus());
        service.captureHold(id, hold.holdId());
        assertEquals(HoldStatus.CAPTURED, holds.findById(hold.holdId()).orElseThrow().getStatus());
    }

    @Test void concurrentCreditsToDifferentAccountsReturnAReferenceConflictAndPostOnce() throws Exception {
        UUID first = account(AccountStatus.ACTIVE).getId();
        UUID second = account(AccountStatus.ACTIVE).getId();
        var request = new CreditRequest(BigDecimal.TEN, "deposit", UUID.randomUUID().toString());
        var twoReads = new CyclicBarrier(2);
        var calls = new AtomicInteger();
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            if (calls.getAndIncrement() < 2) {
                twoReads.await(10, TimeUnit.SECONDS);
            }
            return result;
        }).when(transactionService).findFunding(request.fundingReference());

        try (var threads = Executors.newFixedThreadPool(2)) {
            var firstResult = threads.submit(() -> creditAttempt(first, request));
            var secondResult = threads.submit(() -> creditAttempt(second, request));
            assertTrue(firstResult.get(15, TimeUnit.SECONDS) ^ secondResult.get(15, TimeUnit.SECONDS));
        }
        var balance = accounts.findById(first).orElseThrow().getBalance()
                .add(accounts.findById(second).orElseThrow().getBalance());
        assertEquals(0, new BigDecimal("210").compareTo(balance));
    }

    private boolean creditAttempt(UUID id, CreditRequest request) {
        try {
            service.credit(id, request, null);
            return true;
        } catch (ConflictException conflict) {
            return false;
        }
    }

    @Test void writeScopedCustomerCanAuthorizePaymentsOnlyForTheirOwnAccount() {
        UUID id = account(AccountStatus.ACTIVE).getId();
        when(caller.hasScope("admin:accounts")).thenReturn(false);
        try {
            SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(
                    "owner", "", "SCOPE_fdx:accounts.write"));
            when(caller.customerId()).thenReturn(Optional.of("owner"));
            assertDoesNotThrow(() -> controller.authorizePayment(id));
            when(caller.customerId()).thenReturn(Optional.of("different-owner"));
            assertThrows(OwnerAccessDeniedException.class, () -> controller.authorizePayment(id));
            SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(
                    "owner", "", "SCOPE_fdx:accounts.read"));
            assertThrows(AuthorizationDeniedException.class, () -> controller.authorizePayment(id));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test void validatesAccountAndFundingAuthority() {
        UUID active = account(AccountStatus.ACTIVE).getId();
        assertThrows(ValidationException.class, () -> service.createHold(active, hold("USD")));
        for (var status : new AccountStatus[]{AccountStatus.CLOSED, AccountStatus.FROZEN}) {
            var id = account(status).getId();
            assertThrows(ConflictException.class, () -> service.createHold(id, hold("CAD")));
        }
        var request = new AccountRequest("owner", AccountType.SAVINGS, AccountSubType.PERSONAL,
                AccountStatus.ACTIVE, "CAD", null, null, BigDecimal.TEN);
        assertThrows(ValidationException.class, () -> service.create(request, "opening"));
        var credit = new CreditRequest(BigDecimal.TEN, "deposit", UUID.randomUUID().toString());
        try {
            SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(
                    "owner", "", "SCOPE_fdx:accounts.write"));
            assertThrows(AuthorizationDeniedException.class, () -> controller.credit(active, null, credit));
            SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(
                    "posting", "", "SCOPE_admin:accounts.fund"));
            controller.credit(active, null, credit);
            controller.credit(active, null, credit);
            assertEquals(0, accounts.findById(active).orElseThrow().getBalance().compareTo(new BigDecimal("110")));
        } finally { SecurityContextHolder.clearContext(); }
    }
}
