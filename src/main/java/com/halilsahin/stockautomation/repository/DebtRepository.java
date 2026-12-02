package com.halilsahin.stockautomation.repository;

import com.halilsahin.stockautomation.entity.Debt;
import com.halilsahin.stockautomation.entity.Customer;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface DebtRepository extends JpaRepository<Debt, Long> {
    List<Debt> findByCustomerOrderByDueDateDesc(Customer customer);
    List<Debt> findByIsPaidFalseAndDueDateBefore(LocalDateTime date);
    List<Debt> findByIsPaidFalseAndDueDateBetween(LocalDateTime start, LocalDateTime end);
    
    @Query("SELECT COALESCE(SUM(d.amount), 0) FROM Debt d WHERE d.customer = :customer AND d.direction = :direction AND d.isPaid = false")
    java.math.BigDecimal sumOpenAmount(@org.springframework.data.repository.query.Param("customer") Customer customer,
                                       @org.springframework.data.repository.query.Param("direction") com.halilsahin.stockautomation.enums.DebtDirection direction);

    // Veresiye defteri: müşteri başına açık tutar ve en eski vade
    @Query("SELECT d.customer.id, SUM(d.amount), MIN(d.dueDate) FROM Debt d " +
           "WHERE d.direction = :direction AND d.isPaid = false AND d.amount > 0 GROUP BY d.customer.id")
    List<Object[]> openTotalsByCustomer(@org.springframework.data.repository.query.Param("direction") com.halilsahin.stockautomation.enums.DebtDirection direction);

    // Tahsilat sırası: vadesi en eski önce, vadesiz en sona
    @Query("SELECT d FROM Debt d WHERE d.customer.id = :customerId AND d.direction = :direction " +
           "AND d.isPaid = false AND d.amount > 0 " +
           "ORDER BY CASE WHEN d.dueDate IS NULL THEN 1 ELSE 0 END, d.dueDate, d.id")
    List<Debt> openDebtsOldestFirst(@org.springframework.data.repository.query.Param("customerId") Long customerId,
                                    @org.springframework.data.repository.query.Param("direction") com.halilsahin.stockautomation.enums.DebtDirection direction);

    @Query("SELECT d FROM Debt d ORDER BY d.isPaid ASC, d.dueDate DESC")
    List<Debt> findAllOrderByIsPaidAndDueDateDesc();
}
