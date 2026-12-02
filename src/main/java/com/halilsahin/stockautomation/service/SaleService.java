package com.halilsahin.stockautomation.service;

import com.halilsahin.stockautomation.entity.Customer;
import com.halilsahin.stockautomation.entity.Debt;
import com.halilsahin.stockautomation.entity.Product;
import com.halilsahin.stockautomation.entity.Sale;
import com.halilsahin.stockautomation.entity.SaleItem;
import com.halilsahin.stockautomation.enums.DebtDirection;
import com.halilsahin.stockautomation.enums.DebtType;
import com.halilsahin.stockautomation.exception.InsufficientStockException;
import com.halilsahin.stockautomation.exception.ProductNotFoundException;
import com.halilsahin.stockautomation.repository.SaleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Service
@Transactional
public class SaleService {
    private final SaleRepository saleRepository;
    private final ProductService productService;
    private final TransactionService transactionService;
    private final CustomerService customerService;
    private final DebtService debtService;

    public SaleService(SaleRepository saleRepository,
                      ProductService productService,
                      TransactionService transactionService,
                      CustomerService customerService,
                      DebtService debtService) {
        this.saleRepository = saleRepository;
        this.productService = productService;
        this.transactionService = transactionService;
        this.customerService = customerService;
        this.debtService = debtService;
    }

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    // Tutarlar sunucuda, sepet satırlarından hesaplanır; istemciden gelen toplam kullanılmaz
    public Sale completeSale(List<SaleItem> items, BigDecimal discountRate) {
        requireNotEmpty(items);
        BigDecimal rate = (discountRate == null ? BigDecimal.ZERO : discountRate)
            .max(BigDecimal.ZERO).min(HUNDRED).setScale(2, RoundingMode.HALF_UP);

        Sale sale = new Sale();
        sale.setDate(LocalDateTime.now());
        BigDecimal total = BigDecimal.ZERO;
        for (SaleItem cartItem : items) {
            productService.decreaseStock(cartItem.getProduct(), cartItem.getQuantity());
            SaleItem saleItem = new SaleItem();
            saleItem.setProduct(productService.findById(cartItem.getProduct().getId()));
            saleItem.setQuantity(cartItem.getQuantity());
            saleItem.setUnitPrice(cartItem.getUnitPrice());
            saleItem.setSubtotal(cartItem.getUnitPrice().multiply(BigDecimal.valueOf(cartItem.getQuantity())));
            sale.addSaleItem(saleItem);
            total = total.add(saleItem.getSubtotal());
        }
        total = total.setScale(2, RoundingMode.HALF_UP);
        BigDecimal discount = total.multiply(rate).divide(HUNDRED, 2, RoundingMode.HALF_UP);
        sale.setTotal(total);
        sale.setDiscountRate(rate);
        sale.setFinalTotal(total.subtract(discount));
        sale = saleRepository.save(sale);
        transactionService.recordSale(sale);
        return sale;
    }

    // Sepeti müşteri bakiyesine aktarır: stok aynı transaction içinde atomik düşülür
    public Debt transferToDebt(List<SaleItem> items, Long customerId, LocalDate dueDate) {
        requireNotEmpty(items);
        Customer customer = customerService.findCustomerById(customerId);
        if (customer == null) {
            throw new IllegalArgumentException("Müşteri bulunamadı: " + customerId);
        }
        if (dueDate == null) {
            throw new IllegalArgumentException("Vade tarihi seçilmedi.");
        }

        Debt debt = new Debt();
        debt.setDebtType(DebtType.PRODUCT);
        debt.setDirection(DebtDirection.RECEIVABLE);
        debt.setDueDate(dueDate.atStartOfDay());
        debt.setPaid(false);
        debt.setCreatedAt(LocalDateTime.now());

        for (SaleItem item : items) {
            productService.decreaseStock(item.getProduct(), item.getQuantity());
        }
        // decreaseStock persistence context'i temizler; müşteri ve ürünleri tazeden al
        debt.setCustomer(customerService.findCustomerById(customerId));
        for (SaleItem item : items) {
            debt.addProduct(productService.findById(item.getProduct().getId()), item.getQuantity(), item.getUnitPrice());
        }
        return debtService.addDebt(debt);
    }

    private void requireNotEmpty(List<SaleItem> items) {
        if (items == null || items.isEmpty()) {
            throw new IllegalStateException("Sepet boş!");
        }
    }

    private void requirePositive(int quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("Miktar 0'dan büyük olmalıdır.");
        }
    }

    public SaleItem addItemToSale(String barcode, int quantity, List<SaleItem> currentItems) {
        requirePositive(quantity);
        Product product = productService.findByBarcode(barcode);
        if (product == null) {
            throw new ProductNotFoundException("Ürün bulunamadı: " + barcode);
        }

        // Sepette aynı ürün var mı kontrol et
        SaleItem existingItem = currentItems.stream()
            .filter(item -> item.getProduct().getBarcode().equals(barcode))
            .findFirst()
            .orElse(null);

        if (existingItem != null) {
            // Toplam miktarı hesapla
            int totalQuantity = existingItem.getQuantity() + quantity;
            
            // Stok kontrolü
            if (product.getStock() < totalQuantity) {
                throw new InsufficientStockException("Yetersiz stok! (" + product.getName() + " - Barkod: " + product.getBarcode() + ") En fazla " + product.getStock() + " adet ekleyebilirsiniz.");
            }
            
            // Mevcut ürünün miktarını ve güncel fiyatını birlikte güncelle
            existingItem.setProduct(product);
            existingItem.setQuantity(totalQuantity);
            existingItem.setUnitPrice(product.getPrice());
            existingItem.setSubtotal(product.getPrice().multiply(BigDecimal.valueOf(totalQuantity)));
            return existingItem;
        }

        // Yeni ürün için stok kontrolü
        if (product.getStock() < quantity) {
            throw new InsufficientStockException("Yetersiz stok! (" + product.getName() + " - Barkod: " + product.getBarcode() + ") Mevcut stok: " + product.getStock());
        }

        SaleItem saleItem = new SaleItem();
        saleItem.setProduct(product);
        saleItem.setQuantity(quantity);
        saleItem.setUnitPrice(product.getPrice());
        saleItem.setSubtotal(product.getPrice().multiply(BigDecimal.valueOf(quantity)));

        return saleItem;
    }

    public void updateItemQuantity(String barcode, int quantity, List<SaleItem> saleItems) {
        requirePositive(quantity);
        SaleItem item = saleItems.stream()
            .filter(saleItem -> saleItem.getProduct().getBarcode().equals(barcode))
            .findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Ürün bulunamadı: " + barcode));

        Product product = productService.findById(item.getProduct().getId());
        if (product.getStock() < quantity) {
            throw new InsufficientStockException("Yetersiz stok! En fazla " + 
                product.getStock() + " adet ekleyebilirsiniz.");
        }

        item.setQuantity(quantity);
        item.setSubtotal(item.getUnitPrice().multiply(BigDecimal.valueOf(quantity)));
    }

    public Sale findById(Long id) {
       return saleRepository.findById(id).orElse(null);
    }
}