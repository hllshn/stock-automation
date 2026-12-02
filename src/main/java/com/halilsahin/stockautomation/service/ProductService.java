package com.halilsahin.stockautomation.service;

import com.halilsahin.stockautomation.util.Ean13;

import com.halilsahin.stockautomation.entity.Product;
import com.halilsahin.stockautomation.exception.InsufficientStockException;
import com.halilsahin.stockautomation.exception.ProductNotFoundException;
import com.halilsahin.stockautomation.repository.ProductRepository;
import com.halilsahin.stockautomation.repository.TransactionRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Collectors;

@Service
@Transactional
public class ProductService {
    private final ProductRepository productRepository;
    private final TransactionRepository transactionRepository;

    @Autowired
    public ProductService(ProductRepository productRepository,
                        TransactionRepository transactionRepository) {
        this.productRepository = productRepository;
        this.transactionRepository = transactionRepository;
    }

    public List<Product> findAll() {
        return productRepository.findAll();
    }

    /**
     * Barkodsuz ürünler için mağaza içi EAN-13: "20" + 10 haneli sıra + kontrol hanesi.
     * 20 öneki GS1'de mağaza içi kullanıma ayrılmıştır, gerçek ürün barkodlarıyla çakışmaz.
     * shortcut: aynı anda iki kasada ürün eklenirse aynı numara üretilebilir; barcode kolonu unique
     * olduğu için ikinci kayıt hata verir, tekrar denemek yeterli. Çok kasada sıra tablosuna geçilmeli.
     */
    public String nextInStoreBarcode() {
        String max = productRepository.findMaxInStoreBarcode();
        long next = (max != null && max.matches("\\d{13}")) ? Long.parseLong(max.substring(2, 12)) + 1 : 1;
        if (next > 9_999_999_999L) {
            throw new IllegalStateException("Mağaza içi barkod aralığı doldu");
        }
        String first12 = "20" + String.format("%010d", next);
        return first12 + Ean13.checkDigit(first12);
    }

    public Product findById(Long id) {
        return productRepository.findById(id)
            .orElseThrow(() -> new ProductNotFoundException("Ürün bulunamadı: " + id));
    }

    public void updateProduct(Product updatedProduct) {
        Product existingProduct = findById(updatedProduct.getId());
        existingProduct.setBarcode(updatedProduct.getBarcode());
        existingProduct.setName(updatedProduct.getName());
        existingProduct.setStock(updatedProduct.getStock());
        existingProduct.setPurchasePrice(updatedProduct.getPurchasePrice());
        existingProduct.setPrice(updatedProduct.getPrice());
        productRepository.save(existingProduct);
    }

    @Transactional
    public void deleteById(Long id) {
        Product product = findById(id);
        if (product != null) {
            // Önce ürünle ilişkili tüm işlemleri sil
            transactionRepository.deleteByProduct(product);
            // Sonra ürünü sil
        productRepository.deleteById(id);
        }
    }

    public Product findByBarcode(String barcode) {
        return productRepository.findByBarcode(barcode);
    }

    public double calculateTotalPurchaseValue() {
        return productRepository.findAll().stream()
            .map(p -> p.getPurchasePrice().multiply(BigDecimal.valueOf(p.getStock())))
            .reduce(BigDecimal.ZERO, BigDecimal::add)
            .doubleValue();
    }

    public double calculateTotalSaleValue() {
        return productRepository.findAll().stream()
            .map(p -> p.getPrice().multiply(BigDecimal.valueOf(p.getStock())))
            .reduce(BigDecimal.ZERO, BigDecimal::add)
            .doubleValue();
    }

    public List<Product> findCriticalStockProducts() {
        return productRepository.findAll().stream()
                .filter(p -> p.getStock() <= 5)
                .collect(Collectors.toList());
    }

    public List<Product> findAllByStockValue() {
        return productRepository.findAll().stream()
                .sorted((p1, p2) -> {
                BigDecimal value1 = p1.getPrice() != null ? 
                    p1.getPrice().multiply(BigDecimal.valueOf(p1.getStock())) : 
                    BigDecimal.ZERO;
                BigDecimal value2 = p2.getPrice() != null ? 
                    p2.getPrice().multiply(BigDecimal.valueOf(p2.getStock())) : 
                    BigDecimal.ZERO;
                return value2.compareTo(value1);
                })
                .collect(Collectors.toList());
    }

    // Sepetteki (eski) Product kopyası asla kaydedilmez; stok veritabanında atomik düşülür
    public void decreaseStock(Product product, int quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("Miktar 0'dan büyük olmalıdır.");
        }
        if (productRepository.decreaseStockIfAvailable(product.getId(), quantity) != 1) {
            Product current = findById(product.getId());
            throw new InsufficientStockException("Yetersiz stok! (" + current.getName() + " - Barkod: " + current.getBarcode() + ") Mevcut stok: " + current.getStock());
        }
    }

    public void save(Product product) {
        productRepository.save(product);
    }

    public Page<Product> findAllPaged(Pageable pageable) {
        return productRepository.findAll(pageable);
    }
}
