package com.halilsahin.stockautomation.service;

import com.halilsahin.stockautomation.entity.Customer;
import com.halilsahin.stockautomation.enums.TransactionType;
import com.halilsahin.stockautomation.repository.TransactionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
class CustomerServiceTest {

    @Autowired CustomerService customerService;
    @Autowired TransactionRepository transactionRepository;

    @Test
    void updateKeepsUneditedFieldsAndLogsUpdate() {
        Customer c = new Customer();
        c.setFirstName("Ayşe");
        c.setLastName("Kaya");
        c.setNotes("önemli müşteri");
        c.setCreditLimit(new BigDecimal("500.00"));
        c = customerService.save(c);
        LocalDateTime registered = c.getRegistrationDate();

        Customer form = new Customer();
        form.setFirstName("Ayşe");
        form.setLastName("Demir");
        form.setPhoneNumber("555");
        Customer updated = customerService.update(c.getId(), form);

        assertEquals("Demir", updated.getLastName());
        assertEquals("555", updated.getPhoneNumber());
        assertEquals("önemli müşteri", updated.getNotes());
        assertEquals(registered, updated.getRegistrationDate());
        assertEquals(0, new BigDecimal("500").compareTo(updated.getCreditLimit()));
        assertTrue(transactionRepository.findByCustomerOrderByDateDesc(updated).stream()
                .anyMatch(t -> t.getType() == TransactionType.CUSTOMER_UPDATE));
    }
}
