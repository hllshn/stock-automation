package com.halilsahin.stockautomation.service;

import com.halilsahin.stockautomation.entity.Customer;
import com.halilsahin.stockautomation.entity.Debt;
import com.halilsahin.stockautomation.entity.Installment;
import com.halilsahin.stockautomation.entity.Transaction;
import com.halilsahin.stockautomation.enums.DebtDirection;
import com.halilsahin.stockautomation.enums.DebtType;
import com.halilsahin.stockautomation.enums.PaymentMethod;
import com.halilsahin.stockautomation.enums.TransactionType;
import com.halilsahin.stockautomation.repository.TransactionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
class DebtServiceTest {

    @Autowired DebtService debtService;
    @Autowired CustomerService customerService;
    @Autowired TransactionRepository transactionRepository;

    private Customer customer() {
        Customer c = new Customer();
        c.setFirstName("Ali");
        c.setLastName("Veli");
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

    private List<Transaction> rows(Customer c, TransactionType type) {
        return transactionRepository.findByCustomerOrderByDateDesc(c).stream()
                .filter(t -> t.getType() == type).toList();
    }

    @Test
    void paymentWritesLedgerRow() {
        Customer c = customer();
        Debt payable = debt(c, "100.00", DebtDirection.PAYABLE);
        Debt receivable = debt(c, "50.00", DebtDirection.RECEIVABLE);

        debtService.payDebt(payable.getId(), PaymentMethod.CASH, new BigDecimal("40"));
        debtService.payDebt(receivable.getId(), PaymentMethod.CASH, new BigDecimal("50"));

        List<Transaction> payments = rows(c, TransactionType.DEBT_PAYMENT);
        assertEquals(1, payments.size());
        assertEquals(0, new BigDecimal("40").compareTo(payments.get(0).getAmount()));
        List<Transaction> collections = rows(c, TransactionType.DEBT_COLLECTION);
        assertEquals(1, collections.size());
        assertEquals(0, new BigDecimal("50").compareTo(collections.get(0).getAmount()));
    }

    @Test
    void partialPaymentsHaveNoFloatDriftAndKeepOriginalAmount() {
        Customer c = customer();
        Debt d = debt(c, "100", DebtDirection.RECEIVABLE);

        debtService.payDebt(d.getId(), PaymentMethod.CASH, new BigDecimal("10.21"));
        assertEquals(new BigDecimal("89.79"), debtService.findDebtById(d.getId()).getAmount());

        debtService.payDebt(d.getId(), PaymentMethod.CASH, new BigDecimal("89.79"));
        Debt paid = debtService.findDebtById(d.getId());
        assertTrue(paid.isPaid());
        assertEquals(0, BigDecimal.ZERO.compareTo(paid.getAmount()));
        assertEquals(new BigDecimal("100.00"), paid.getOriginalAmount());
        assertEquals(new BigDecimal("100.00"), paid.getPaidAmount());

        BigDecimal paidStat = new BigDecimal(debtService.getDebtStatistics().get("paidDebtAmount").toString());
        assertTrue(paidStat.compareTo(new BigDecimal("100")) >= 0);
    }

    @Test
    void invalidPaymentsAreRejected() {
        Customer c = customer();
        Debt d = debt(c, "100", DebtDirection.PAYABLE);
        assertThrows(IllegalArgumentException.class,
                () -> debtService.payDebt(d.getId(), PaymentMethod.CASH, new BigDecimal("-5")));
        assertThrows(IllegalArgumentException.class,
                () -> debtService.payDebt(d.getId(), PaymentMethod.CASH, BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class,
                () -> debtService.payDebt(d.getId(), PaymentMethod.CASH, new BigDecimal("100.01")));
        assertEquals(new BigDecimal("100.00"), debtService.findDebtById(d.getId()).getAmount());
    }

    @Test
    void updateDebtDoesNotWriteLedgerRow() {
        Customer c = customer();
        Debt d = debt(c, "100", DebtDirection.PAYABLE);
        assertEquals(1, rows(c, TransactionType.DEBT_IN).size());

        d.setDescription("güncellendi");
        debtService.updateDebt(d);

        assertEquals(1, rows(c, TransactionType.DEBT_IN).size());
    }

    @Test
    void installmentsSplitWithRemainderOnLast() {
        Debt d = new Debt();
        d.setAmount(new BigDecimal("100"));
        d.setDueDate(LocalDateTime.now());
        List<Installment> list = debtService.createInstallments(d, 3);
        assertEquals(new BigDecimal("33.33"), list.get(0).getAmount());
        assertEquals(new BigDecimal("33.33"), list.get(1).getAmount());
        assertEquals(new BigDecimal("33.34"), list.get(2).getAmount());
    }

    @Test
    void payingInstallmentReducesDebtOnceAndLogsCollection() {
        Customer c = customer();
        Debt d = new Debt();
        d.setCustomer(c);
        d.setAmount(new BigDecimal("100"));
        d.setDirection(DebtDirection.RECEIVABLE);
        d.setDebtType(DebtType.CASH);
        d.setDueDate(LocalDateTime.now());
        d.setInstallments(debtService.createInstallments(d, 2));
        d = debtService.addDebt(d);
        Long instId = d.getInstallments().get(0).getId();

        debtService.payInstallment(instId);

        assertEquals(new BigDecimal("50.00"), debtService.findDebtById(d.getId()).getAmount());
        assertThrows(IllegalArgumentException.class, () -> debtService.payInstallment(instId));
        List<Transaction> collections = rows(c, TransactionType.DEBT_COLLECTION);
        assertEquals(1, collections.size());
        assertEquals(c, collections.get(0).getCustomer());

        debtService.payInstallment(d.getInstallments().get(1).getId());
        assertTrue(debtService.findDebtById(d.getId()).isPaid());
    }

    @Test
    void statisticsUseRemainingForOpenDebts() {
        Customer c = customer();
        Debt d = debt(c, "100", DebtDirection.PAYABLE);
        debtService.payDebt(d.getId(), PaymentMethod.CASH, new BigDecimal("30"));
        Map<String, Object> stats = debtService.getDebtStatistics();
        assertNotNull(stats.get("totalPayableAmount"));
    }
}
