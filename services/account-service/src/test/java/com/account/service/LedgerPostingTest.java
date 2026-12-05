package com.account.service;

import com.account.controller.AccountController;
import com.account.dto.*;
import com.account.model.Account;
import com.account.repository.AccountRepository;
import com.account.repository.TransactionRepository;
import com.commons.exception.ConflictException;
import com.commons.exception.ValidationException;
import com.commons.security.CurrentUser;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:ledger", "spring.datasource.username=sa",
        "spring.datasource.password=", "spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=create-drop",
        "AUTH0_ISSUER_URI=https://test.invalid/", "AUTH0_AUDIENCE=bank"})
class LedgerPostingTest {
    @Autowired AccountService service;
    @Autowired AccountController controller;
    @Autowired AccountRepository accounts;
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

    @Test void capturableLookupRequiresPostingAuthorityAndAValidHoldOnTheAccount() {
        UUID id = account(AccountStatus.ACTIVE).getId();
        UUID otherAccount = account(AccountStatus.ACTIVE).getId();
        var activeHold = service.createHold(id, hold("CAD"));
        var expiredRequest = new CreateHoldRequest(BigDecimal.ONE, "BILLPAY",
                LocalDateTime.now(ZoneOffset.UTC).minusDays(1), UUID.randomUUID().toString(), "CAD");
        var expiredHold = service.createHold(otherAccount, expiredRequest);
        try {
            SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(
                    "owner", "", "SCOPE_fdx:accounts.write"));
            assertThrows(AuthorizationDeniedException.class, () -> controller.isHoldCapturable(id, activeHold.holdId()));

            SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(
                    "posting", "", "SCOPE_admin:accounts"));
            assertTrue(controller.isHoldCapturable(id, activeHold.holdId()));
            assertFalse(controller.isHoldCapturable(otherAccount, activeHold.holdId()));
            assertFalse(controller.isHoldCapturable(otherAccount, expiredHold.holdId()));
            service.captureHold(id, activeHold.holdId());
            assertFalse(controller.isHoldCapturable(id, activeHold.holdId()));
        } finally { SecurityContextHolder.clearContext(); }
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
