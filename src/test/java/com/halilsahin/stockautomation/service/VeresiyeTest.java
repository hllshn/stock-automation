package com.halilsahin.stockautomation.service;

import com.halilsahin.stockautomation.entity.Customer;
import com.halilsahin.stockautomation.entity.Debt;
import com.halilsahin.stockautomation.entity.Transaction;
import com.halilsahin.stockautomation.enums.DebtDirection;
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
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
class VeresiyeTest {

    @Autowired DebtService debtService;
    @Autowired CustomerService customerService;
    @Autowired CustomerRepository customerRepository;
    @Autowired DebtRepository debtRepository;
    @Autowired TransactionRepository transactionRepository;
    @Autowired EntityManager em;

    private Customer customer(String name) {
        Customer c = new Customer();
        c.setFirstName(name);
        c.setLastName("Veresiye");
        return customerService.save(c);
    }

    private static void assertMoney(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), "expected " + expected + " but was " + actual);
    }

    private BigDecimal remaining(Debt d) {
        return debtRepository.findById(d.getId()).orElseThrow().getAmount();
    }

    @Test
    void addVeresiyeCreatesReceivableWithNoteAndDueDate() {
        Customer c = customer("Yaz");
        LocalDate due = LocalDate.now().plusDays(15);

        Debt d = debtService.addOpenDebt(c.getId(), DebtDirection.RECEIVABLE, new BigDecimal("120.50"), "2 ekmek, 1 süt", due);

        assertEquals(DebtDirection.RECEIVABLE, d.getDirection());
        assertEquals("2 ekmek, 1 süt", d.getDescription());
        assertEquals(due, d.getDueDate().toLocalDate());
        assertMoney("120.50", d.getAmount());
        em.flush();
        em.clear();
        assertMoney("-120.50", customerRepository.findById(c.getId()).orElseThrow().getBalance());
    }

    @Test
    void addVeresiyeRejectsZeroOrNegative() {
        Customer c = customer("Sifir");
        assertThrows(IllegalArgumentException.class, () -> debtService.addOpenDebt(c.getId(), DebtDirection.RECEIVABLE, BigDecimal.ZERO, "", null));
        assertThrows(IllegalArgumentException.class, () -> debtService.addOpenDebt(c.getId(), DebtDirection.RECEIVABLE, new BigDecimal("-5"), "", null));
    }

    @Test
    void collectionPaysOldestDueFirstAndSplitsAcrossDebts() {
        Customer c = customer("Fifo");
        Debt newer = debtService.addOpenDebt(c.getId(), DebtDirection.RECEIVABLE, new BigDecimal("100.00"), "yeni", LocalDate.now().plusDays(20));
        Debt older = debtService.addOpenDebt(c.getId(), DebtDirection.RECEIVABLE, new BigDecimal("60.00"), "eski", LocalDate.now().minusDays(5));

        debtService.settle(c.getId(), DebtDirection.RECEIVABLE, new BigDecimal("80.00"), PaymentMethod.CASH);

        assertMoney("0.00", remaining(older));
        assertTrue(debtRepository.findById(older.getId()).orElseThrow().isPaid());
        assertMoney("80.00", remaining(newer));
        em.flush();
        em.clear();
        List<Transaction> rows = transactionRepository.findAll().stream()
                .filter(t -> t.getType() == TransactionType.DEBT_COLLECTION)
                .filter(t -> t.getCustomer() != null && t.getCustomer().getId().equals(c.getId()))
                .toList();
        assertEquals(2, rows.size(), "one linked collection row per debt touched");
        assertMoney("80.00", rows.stream().map(Transaction::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
        assertMoney("-80.00", customerRepository.findById(c.getId()).orElseThrow().getBalance());
    }

    @Test
    void collectionCannotExceedOpenTotal() {
        Customer c = customer("Fazla");
        Debt d = debtService.addOpenDebt(c.getId(), DebtDirection.RECEIVABLE, new BigDecimal("50.00"), "", null);

        assertThrows(IllegalArgumentException.class,
                () -> debtService.settle(c.getId(), DebtDirection.RECEIVABLE, new BigDecimal("50.01"), PaymentMethod.CASH));
        assertThrows(IllegalArgumentException.class,
                () -> debtService.settle(c.getId(), DebtDirection.RECEIVABLE, BigDecimal.ZERO, PaymentMethod.CASH));
        assertMoney("50.00", remaining(d));
    }

    @Test
    void collectionIgnoresWhatWeOweTheCustomer() {
        Customer c = customer("Tedarikci");
        Debt weOwe = new Debt();
        weOwe.setCustomer(c);
        weOwe.setAmount(new BigDecimal("500.00"));
        weOwe.setDirection(DebtDirection.PAYABLE);
        weOwe.setDebtType(com.halilsahin.stockautomation.enums.DebtType.CASH);
        weOwe = debtService.addDebt(weOwe);
        Debt theyOwe = debtService.addOpenDebt(c.getId(), DebtDirection.RECEIVABLE, new BigDecimal("30.00"), "", null);

        debtService.settle(c.getId(), DebtDirection.RECEIVABLE, new BigDecimal("30.00"), PaymentMethod.CASH);

        assertMoney("0.00", remaining(theyOwe));
        assertMoney("500.00", remaining(weOwe));
    }

    @Test
    void supplierPaymentPaysOldestFirstWritesDebtPaymentAndLeavesReceivablesAlone() {
        Customer supplier = customer("Toptanci");
        Debt older = debtService.addOpenDebt(supplier.getId(), DebtDirection.PAYABLE, new BigDecimal("300.00"), "Fatura 101", LocalDate.now().minusDays(3));
        Debt newer = debtService.addOpenDebt(supplier.getId(), DebtDirection.PAYABLE, new BigDecimal("200.00"), "Fatura 102", LocalDate.now().plusDays(10));
        Debt theyOweUs = debtService.addOpenDebt(supplier.getId(), DebtDirection.RECEIVABLE, new BigDecimal("40.00"), "", null);
        em.flush();
        em.clear();
        assertMoney("460.00", customerRepository.findById(supplier.getId()).orElseThrow().getBalance());

        debtService.settle(supplier.getId(), DebtDirection.PAYABLE, new BigDecimal("350.00"), PaymentMethod.BANK_TRANSFER);

        assertMoney("0.00", remaining(older));
        assertMoney("150.00", remaining(newer));
        assertMoney("40.00", remaining(theyOweUs));
        em.flush();
        em.clear();
        List<Transaction> payments = transactionRepository.findAll().stream()
                .filter(t -> t.getType() == TransactionType.DEBT_PAYMENT)
                .filter(t -> t.getCustomer() != null && t.getCustomer().getId().equals(supplier.getId()))
                .toList();
        assertEquals(2, payments.size());
        assertTrue(payments.stream().allMatch(t -> t.getDebt() != null));
        assertMoney("110.00", customerRepository.findById(supplier.getId()).orElseThrow().getBalance());
        assertThrows(IllegalArgumentException.class,
                () -> debtService.settle(supplier.getId(), DebtDirection.PAYABLE, new BigDecimal("150.01"), PaymentMethod.CASH));
    }

    @Test
    void supplierLedgerListsOnlyWhatWeOwe() {
        Customer supplier = customer("Tedarik");
        Customer buyer = customer("Alici");
        debtService.addOpenDebt(supplier.getId(), DebtDirection.PAYABLE, new BigDecimal("75.00"), "", null);
        debtService.addOpenDebt(buyer.getId(), DebtDirection.RECEIVABLE, new BigDecimal("20.00"), "", null);

        List<DebtService.VeresiyeRow> rows = debtService.ledger(DebtDirection.PAYABLE).stream()
                .filter(r -> List.of(supplier.getId(), buyer.getId()).contains(r.customer().getId()))
                .toList();

        assertEquals(1, rows.size());
        assertEquals(supplier.getId(), rows.get(0).customer().getId());
        assertMoney("75.00", rows.get(0).open());
    }

    @Test
    void ledgerListsOnlyCustomersWhoOweUsLargestFirst() {
        Customer small = customer("Az");
        Customer big = customer("Cok");
        Customer paid = customer("Odedi");
        debtService.addOpenDebt(small.getId(), DebtDirection.RECEIVABLE, new BigDecimal("10.00"), "", LocalDate.now().plusDays(3));
        debtService.addOpenDebt(big.getId(), DebtDirection.RECEIVABLE, new BigDecimal("200.00"), "", LocalDate.now().minusDays(1));
        debtService.addOpenDebt(big.getId(), DebtDirection.RECEIVABLE, new BigDecimal("50.00"), "", LocalDate.now().plusDays(9));
        debtService.addOpenDebt(paid.getId(), DebtDirection.RECEIVABLE, new BigDecimal("40.00"), "", null);
        debtService.settle(paid.getId(), DebtDirection.RECEIVABLE, new BigDecimal("40.00"), PaymentMethod.CASH);

        List<DebtService.VeresiyeRow> rows = debtService.ledger(DebtDirection.RECEIVABLE).stream()
                .filter(r -> List.of(small.getId(), big.getId(), paid.getId()).contains(r.customer().getId()))
                .toList();

        assertEquals(2, rows.size());
        assertEquals(big.getId(), rows.get(0).customer().getId());
        assertMoney("250.00", rows.get(0).open());
        assertTrue(rows.get(0).overdue());
        assertFalse(rows.get(1).overdue());
    }
}
