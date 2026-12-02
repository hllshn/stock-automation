package com.halilsahin.stockautomation.repository;

import com.halilsahin.stockautomation.entity.Customer;
import com.halilsahin.stockautomation.entity.Product;
import com.halilsahin.stockautomation.entity.Transaction;
import com.halilsahin.stockautomation.enums.TransactionType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface TransactionRepository extends JpaRepository<Transaction, Long> {
    List<Transaction> findAllByOrderByDateDesc();
    Page<Transaction> findByTypeAndDateBetween(
            TransactionType type, LocalDateTime startDate, LocalDateTime endDate, Pageable pageable);
    Page<Transaction> findByDateBetween(LocalDateTime startDate, LocalDateTime endDate, Pageable pageable);
    List<Transaction> findByProductOrderByDateDesc(Product product);
    List<Transaction> findByCustomerOrderByDateDesc(Customer customer);
    
    // En çok satan ürünler: SALE hareketlerinde ürün yok, bu yüzden satış kalemlerinden hesaplanır
    @Query("SELECT si.product.name, SUM(si.subtotal) FROM SaleItem si " +
           "WHERE si.sale.date >= :start AND si.sale.date < :end " +
           "GROUP BY si.product.name ORDER BY SUM(si.subtotal) DESC")
    List<Object[]> findTopSellingProducts(@Param("start") LocalDateTime start,
                                          @Param("end") LocalDateTime end,
                                          Pageable pageable);

    // Ürüne göre işlemleri sil
    @Modifying
    @Query("DELETE FROM Transaction t WHERE t.product = :product")
    void deleteByProduct(@Param("product") Product product);
}
