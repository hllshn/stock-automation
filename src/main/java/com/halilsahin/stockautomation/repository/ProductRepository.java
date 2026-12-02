package com.halilsahin.stockautomation.repository;

import com.halilsahin.stockautomation.entity.Product;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;


@Repository
public interface ProductRepository extends JpaRepository<Product, Long> {
    Product findByBarcode(String barcode);

    // 13 haneli sabit uzunlukta metin karşılaştırması sayısal karşılaştırmayla aynı sonucu verir
    @Query("SELECT MAX(p.barcode) FROM Product p WHERE p.barcode LIKE '20%' AND LENGTH(p.barcode) = 13")
    String findMaxInStoreBarcode();

    @Query("SELECT p FROM Product p WHERE " +
           "LOWER(p.name) LIKE LOWER(CONCAT('%', :keyword, '%')) OR " +
           "p.barcode LIKE CONCAT('%', :keyword, '%')")
    Page<Product> searchProducts(@Param("keyword") String keyword, Pageable pageable);

    // Atomik stok düşümü: yeterli stok yoksa 0 satır etkilenir
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Product p SET p.stock = p.stock - :quantity WHERE p.id = :id AND p.stock >= :quantity")
    int decreaseStockIfAvailable(@Param("id") Long id, @Param("quantity") int quantity);
}
