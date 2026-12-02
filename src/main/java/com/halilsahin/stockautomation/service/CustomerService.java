package com.halilsahin.stockautomation.service;

import com.halilsahin.stockautomation.entity.Customer;
import com.halilsahin.stockautomation.enums.TransactionType;
import com.halilsahin.stockautomation.repository.CustomerRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Collectors;

@Service
@Transactional
public class CustomerService {

    private final CustomerRepository customerRepository;
    private final TransactionService transactionService;

    @Autowired
    public CustomerService(CustomerRepository customerRepository, TransactionService transactionService) {
        this.customerRepository = customerRepository;
        this.transactionService = transactionService;
    }

    public Customer save(Customer customer) {
        boolean isNewCustomer = customer.getId() == null;
        Customer savedCustomer = customerRepository.save(customer);
        transactionService.recordCustomer(savedCustomer, isNewCustomer ? TransactionType.CUSTOMER_ADD : TransactionType.CUSTOMER_UPDATE);

        return savedCustomer;
    }

    // Düzenleme formu: mevcut kaydı yükle, sadece formdaki alanları kopyala (kayıt tarihi, notlar, bakiyeler korunur)
    public Customer update(Long id, Customer form) {
        Customer existing = customerRepository.findById(id)
            .orElseThrow(() -> new IllegalArgumentException("Müşteri bulunamadı: " + id));
        existing.setFirstName(form.getFirstName());
        existing.setLastName(form.getLastName());
        existing.setPhoneNumber(form.getPhoneNumber());
        existing.setEmail(form.getEmail());
        existing.setAddress(form.getAddress());
        return save(existing);
    }

    public List<Customer> getAllCustomers() {
        return customerRepository.findAll();
    }

    public Customer findCustomerById(Long id) {
        return customerRepository.findById(id).orElse(null);
    }

    public List<Customer> searchCustomers(String name, String phone, String balanceStatus) {
        List<Customer> customers = customerRepository.findAll();
        
        // Filtreleme işlemleri
        if (name != null && !name.trim().isEmpty()) {
            customers = customers.stream()
                .filter(c -> (c.getFirstName() + " " + c.getLastName())
                    .toLowerCase()
                    .contains(name.toLowerCase()))
                .collect(Collectors.toList());
        }
        
        if (phone != null && !phone.trim().isEmpty()) {
            customers = customers.stream()
                .filter(c -> c.getPhoneNumber().contains(phone))
                .collect(Collectors.toList());
        }
        
        if (balanceStatus != null) {
            switch (balanceStatus) {
                case "positive":
                    customers = customers.stream()
                        .filter(c -> c.getBalance().compareTo(BigDecimal.ZERO) > 0)
                        .collect(Collectors.toList());
                    break;
                case "negative":
                    customers = customers.stream()
                        .filter(c -> c.getBalance().compareTo(BigDecimal.ZERO) < 0)
                        .collect(Collectors.toList());
                    break;
                case "zero":
                    customers = customers.stream()
                        .filter(c -> c.getBalance().compareTo(BigDecimal.ZERO) == 0)
                        .collect(Collectors.toList());
                    break;
            }
        }
        
        return customers;
    }
}
