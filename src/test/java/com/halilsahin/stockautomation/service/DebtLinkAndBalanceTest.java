package com.halilsahin.stockautomation.service;

import com.halilsahin.stockautomation.entity.Customer;
import com.halilsahin.stockautomation.entity.Debt;
import com.halilsahin.stockautomation.entity.Installment;
import com.halilsahin.stockautomation.entity.Transaction;
import com.halilsahin.stockautomation.enums.DebtDirection;
import com.halilsahin.stockautomation.enums.DebtType;
import com.halilsahin.stockautomation.enums.PaymentMethod;
import com.halilsahin.stockautomation.enums.TransactionType;
import com.halilsahin.stockautomation.repository.CustomerRepository;
import com.halilsahin.stockautomation.repository.DebtRepository;
import com.halilsahin.stockautomation.repository.TransactionRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Balance convention (matches the ledger's previous/new balance):
 * balance = what we owe the customer (open PAYABLE) - what the customer owes us (open RECEIVABLE).
 */
@SpringBootTest
@Transactional
class DebtLinkAndBalanceTest {

    @Autowired DebtService debtService;
    @Autowired CustomerService customerService;
    @Autowired CustomerRepository customerRepository;
    @Autowired DebtRepository debtRepository;
    @Autowired TransactionRepository transactionRepository;
    @Autowired EntityManager em;

    private Customer customer(String name) {
        Customer c = new Customer();
        c.setFirstName(name);
        c.setLastName("Test");
        return customerService.save(c);
    }

    private Debt debt(Customer c, String amount, DebtDirection direction) {
        Debt d = new Debt();
        d.setCustomer(c);
        d.setAmount(new BigDecimal(amount));
        d.setDirection(direction);
        d.setDebtType(DebtType.CASH);
        d.setDueDate(LocalDateTime.now().plusDays(10));
        d.setCreatedAt(LocalDateTime.now());
        return debtService.addDebt(d);
    }

    private Customer reload(Customer c) {
        em.flush();
        em.clear();
        return customerRepository.findById(c.getId()).orElseThrow();
    }

    private static void assertMoney(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), "expected " + expected + " but was " + actual);
    }

    @Test
    void everyLedgerRowOfADebtLinksToThatDebt() {
        Customer c = customer("Link");
        Debt d = debt(c, "300.00", DebtDirection.RECEIVABLE);
        debtService.payDebt(d.getId(), PaymentMethod.CASH, new BigDecimal("100"));
        debtService.payDebt(d.getId(), PaymentMethod.CASH, new BigDecimal("50"));
        em.flush();
        em.clear();

        List<Transaction> rows = transactionRepository.findAll().stream()
                .filter(t -> t.getDebt() != null && t.getDebt().getId().equals(d.getId())).toList();
        assertEquals(3, rows.size(), "creation + 2 collections all link to the debt");
        assertEquals(2, rows.stream().filter(t -> t.getType() == TransactionType.DEBT_COLLECTION).count());
        assertTrue(rows.stream().noneMatch(t -> t.getDescription().contains("[Borç #")),
                "no description workaround needed once the relation is real");

        Debt reloaded = debtRepository.findById(d.getId()).orElseThrow();
        assertEquals(3, reloaded.getTransactions().size());
        assertMoney("300.00", reloaded.getOriginalAmount());
    }

    @Test
    void installmentPaymentLinksToDebt() {
        Customer c = customer("Inst");
        Debt d = new Debt();
        d.setCustomer(c);
        d.setAmount(new BigDecimal("90.00"));
        d.setDirection(DebtDirection.PAYABLE);
        d.setDebtType(DebtType.CASH);
        d.setDueDate(LocalDateTime.now().plusDays(10));
        d.setCreatedAt(LocalDateTime.now());
        d.setInstallments(debtService.createInstallments(d, 3));
        d = debtService.addDebt(d);
        Installment first = d.getInstallments().get(0);

        debtService.payInstallment(first.getId());
        em.flush();
        em.clear();

        long linked = transactionRepository.findAll().stream()
                .filter(t -> t.getType() == TransactionType.DEBT_PAYMENT)
                .filter(t -> t.getDebt() != null && t.getDebt().getId().equals(first.getDebt().getId()))
                .count();
        assertEquals(1, linked);
        assertMoney("60.00", reload(c).getBalance());
    }

    @Test
    void balanceFollowsEveryDebtChange() {
        Customer c = customer("Bal");
        Debt weOwe = debt(c, "100.00", DebtDirection.PAYABLE);
        Debt theyOwe = debt(c, "250.00", DebtDirection.RECEIVABLE);

        Customer r = reload(c);
        assertMoney("100.00", r.getTotalCredit());
        assertMoney("250.00", r.getTotalDebt());
        assertMoney("-150.00", r.getBalance());

        debtService.payDebt(theyOwe.getId(), PaymentMethod.CASH, new BigDecimal("50"));
        assertMoney("-100.00", reload(c).getBalance());

        debtService.payDebt(weOwe.getId(), PaymentMethod.CASH, new BigDecimal("100"));
        r = reload(c);
        assertMoney("0.00", r.getTotalCredit());
        assertMoney("200.00", r.getTotalDebt());
        assertMoney("-200.00", r.getBalance());
    }

    @Test
    void ledgerRunningBalanceMatchesCustomerBalance() {
        Customer c = customer("Run");
        Debt d = debt(c, "80.00", DebtDirection.RECEIVABLE);
        debtService.payDebt(d.getId(), PaymentMethod.CASH, new BigDecimal("30"));
        em.flush();
        em.clear();

        Transaction last = transactionRepository.findByCustomerOrderByDateDesc(customerRepository.findById(c.getId()).orElseThrow())
                .stream().filter(t -> t.getType() == TransactionType.DEBT_COLLECTION).findFirst().orElseThrow();
        assertMoney("-80.00", last.getPreviousBalance());
        assertMoney("-50.00", last.getNewBalance());
        assertMoney("-50.00", reload(c).getBalance());
    }

    @Test
    void movingADebtToAnotherCustomerUpdatesBothBalances() {
        Customer a = customer("A");
        Customer b = customer("B");
        Debt d = debt(a, "40.00", DebtDirection.RECEIVABLE);

        Debt loaded = debtService.findDebtById(d.getId());
        Customer previous = loaded.getCustomer();
        loaded.setCustomer(customerRepository.findById(b.getId()).orElseThrow());
        debtService.updateDebt(loaded, previous);

        assertMoney("0.00", reload(a).getBalance());
        assertMoney("-40.00", reload(b).getBalance());
    }

    @Test
    void recalculateAllFixesStaleBalances() {
        Customer c = customer("Stale");
        debt(c, "70.00", DebtDirection.RECEIVABLE);
        em.flush();
        em.createQuery("update Customer c set c.balance = 0, c.totalDebt = 0, c.totalCredit = 0").executeUpdate();
        em.clear();

        debtService.recalculateAllBalances();

        assertMoney("-70.00", reload(c).getBalance());
    }
}
