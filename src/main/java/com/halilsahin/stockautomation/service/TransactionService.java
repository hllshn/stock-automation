package com.halilsahin.stockautomation.service;

import com.halilsahin.stockautomation.entity.Customer;
import com.halilsahin.stockautomation.entity.Debt;
import com.halilsahin.stockautomation.entity.Transaction;
import com.halilsahin.stockautomation.entity.Sale;
import com.halilsahin.stockautomation.entity.SaleItem;
import com.halilsahin.stockautomation.enums.TransactionType;
import com.halilsahin.stockautomation.repository.TransactionRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Service
@Transactional
public class TransactionService {

    private final TransactionRepository transactionRepository;

    public TransactionService(TransactionRepository transactionRepository) {
        this.transactionRepository = transactionRepository;
    }

    public Page<Transaction> findTransactions(String type, String startDate, String endDate, Pageable pageable) {
        if (type != null && !type.isEmpty() || startDate != null && !startDate.isEmpty() || endDate != null && !endDate.isEmpty()) {
            LocalDateTime start = startDate != null && !startDate.isEmpty() ? 
                LocalDate.parse(startDate).atStartOfDay() : LocalDate.of(2000, 1, 1).atStartOfDay();
            LocalDateTime end = endDate != null && !endDate.isEmpty() ? 
                LocalDate.parse(endDate).atTime(23, 59, 59) : LocalDateTime.now().plusYears(10);
            
            if (type != null && !type.isEmpty()) {
                return transactionRepository.findByTypeAndDateBetween(
                    TransactionType.valueOf(type), start, end, pageable);
            }
            return transactionRepository.findByDateBetween(start, end, pageable);
        }
        return transactionRepository.findAll(pageable);
    }

    // Satış hareketi: "Satılan Ürünler: 2 Adet X, 1 Adet Y (Toplam %10,0 iskonto uygulandı)"
    public void recordSale(Sale sale) {
        StringBuilder description = new StringBuilder("Satılan Ürünler: ");
        List<SaleItem> items = sale.getSaleItems();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                description.append(", ");
            }
            description.append(items.get(i).getQuantity()).append(" Adet ").append(items.get(i).getProduct().getName());
        }
        double discountRate = sale.getDiscountRate().doubleValue();
        if (discountRate > 0) {
            description.append(String.format(" (Toplam %%%.1f iskonto uygulandı)", discountRate));
        }
        Transaction transaction = Transaction.createSaleTransaction(sale, sale.getFinalTotal());
        transaction.setDescription(description.toString());
        transactionRepository.save(transaction);
    }

    // Borç hareketi (DEBT_IN / DEBT_OUT / DEBT_PAYMENT / DEBT_COLLECTION)
    public void recordDebt(Debt debt, TransactionType type, BigDecimal rawAmount) {
        BigDecimal amount = rawAmount.setScale(2, RoundingMode.HALF_UP);
        Customer customer = debt.getCustomer();
        BigDecimal balance = customer.getBalance() != null ? customer.getBalance() : BigDecimal.ZERO;
        BigDecimal newBalance = switch (type) {
            case DEBT_IN, DEBT_COLLECTION -> balance.add(amount);
            case DEBT_OUT, DEBT_PAYMENT -> balance.subtract(amount);
            default -> throw new IllegalArgumentException("Geçersiz işlem tipi: " + type);
        };
        String action = switch (type) {
            case DEBT_IN -> "Borç Alındı";
            case DEBT_OUT -> "Borç Verildi";
            case DEBT_PAYMENT -> "Borç Ödendi";
            default -> "Alacak Tahsil Edildi";
        };
        StringBuilder description = new StringBuilder(action).append(" - ")
            .append(customer.getFirstName()).append(" ").append(customer.getLastName()).append(" - ")
            .append(String.format("%.2f TL", amount));
        if (debt.getDebtType() != null) {
            description.append(" (").append(debt.getDebtType().getDisplayName()).append(")");
        }

        Transaction transaction = Transaction.createDebtTransaction(customer, amount, balance, newBalance);
        transaction.setType(type);
        transaction.setDescription(description.toString());
        transaction.setDebt(debt);
        transaction.setDate(LocalDateTime.now());
        transactionRepository.save(transaction);
    }

    // Müşteri kaydı / güncellemesi (tutar yok)
    public void recordCustomer(Customer customer, TransactionType type) {
        String action = type == TransactionType.CUSTOMER_ADD ? "Yeni Müşteri Kaydı" : "Müşteri Bilgileri Güncellendi";
        String description = action + " - " + customer.getFirstName() + " " + customer.getLastName()
            + (customer.getPhoneNumber() != null ? " (" + customer.getPhoneNumber() + ")" : "");
        Transaction transaction = new Transaction();
        transaction.setType(type);
        transaction.setCustomer(customer);
        transaction.setDescription(description);
        transaction.setAmount(BigDecimal.ZERO);
        transaction.setDate(LocalDateTime.now());
        transactionRepository.save(transaction);
    }

    public void save(Transaction transaction) {
        transactionRepository.save(transaction);
    }

    public Transaction findById(Long id) {
        return transactionRepository.findById(id)
            .orElseThrow(() -> new RuntimeException("İşlem bulunamadı: " + id));
    }

    /**
     * Toplam işlem sayısını döndürür
     */
    public long countAllTransactions() {
        return transactionRepository.count();
    }
    
    /**
     * Belirli tarih aralığındaki işlem sayısını döndürür
     */
    public long countTransactionsByDateRange(LocalDateTime start, LocalDateTime end) {
        return transactionRepository.findAll().stream()
            .filter(t -> t.getDate().isAfter(start) && t.getDate().isBefore(end))
            .count();
    }
    
    /**
     * En son yapılan işlemleri döndürür
     */
    public List<Transaction> findRecentTransactions(int limit) {
        return transactionRepository.findAllByOrderByDateDesc().stream()
            .limit(limit)
            .collect(Collectors.toList());
    }
    
    /**
     * En yüksek tutarlı işlemleri döndürür
     */
    public List<Transaction> findHighestAmountTransactions(int limit) {
        return transactionRepository.findAll().stream()
            .sorted((t1, t2) -> t2.getAmount().compareTo(t1.getAmount()))
            .limit(limit)
            .collect(Collectors.toList());
    }

    /**
     * Günlük işlem toplamını hesaplar
     */
    public BigDecimal calculateDailyTotal() {
        LocalDateTime startOfDay = LocalDate.now().atStartOfDay();
        LocalDateTime endOfDay = LocalDate.now().plusDays(1).atStartOfDay();
        
        // Sadece satışlar (stok girişi / borç hareketleri ciro değildir)
        return transactionRepository.findByTypeAndDateBetween(
                TransactionType.SALE, startOfDay, endOfDay, Pageable.unpaged()).getContent().stream()
            .filter(t -> t.getDate().isBefore(endOfDay))
            .map(Transaction::getAmount)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Tarih aralığında satış tutarına göre en çok satan ürünler (ürün adı -> tutar). */
    public java.util.Map<String, BigDecimal> findTopProducts(LocalDateTime start, LocalDateTime end, int limit) {
        java.util.Map<String, BigDecimal> result = new java.util.LinkedHashMap<>();
        transactionRepository.findTopSellingProducts(start, end, org.springframework.data.domain.PageRequest.of(0, limit))
            .forEach(row -> result.put((String) row[0], (BigDecimal) row[1]));
        return result;
    }

    // İki tarih arasındaki tüm işlemleri getiren metod
    public List<Transaction> findAllTransactionsBetweenDates(LocalDateTime startDate, LocalDateTime endDate) {
        return transactionRepository.findByDateBetween(startDate, endDate, Pageable.unpaged()).getContent();
    }
    
    // Filtreleme parametrelerine göre işlemleri getiren metod
    public List<Transaction> findFilteredTransactions(String type, String startDate, String endDate, 
                                                      Double minAmount, Double maxAmount) {
        // Tarihleri dönüştür
        LocalDateTime start = startDate != null && !startDate.isEmpty() ? 
            LocalDate.parse(startDate).atStartOfDay() : LocalDate.of(2000, 1, 1).atStartOfDay();
        LocalDateTime end = endDate != null && !endDate.isEmpty() ? 
            LocalDate.parse(endDate).atTime(23, 59, 59) : LocalDateTime.now().plusYears(10);
        
        // Tüm işlemleri getir ve manuel filtrele
        List<Transaction> transactions;
        
        if (type != null && !type.isEmpty()) {
            transactions = transactionRepository.findByTypeAndDateBetween(
                TransactionType.valueOf(type), start, end, Pageable.unpaged()).getContent();
        } else {
            transactions = transactionRepository.findByDateBetween(start, end, Pageable.unpaged()).getContent();
        }
        
        // Tutar filtresi varsa uygula
        if (minAmount != null || maxAmount != null) {
            BigDecimal min = minAmount != null ? new BigDecimal(minAmount) : BigDecimal.ZERO;
            BigDecimal max = maxAmount != null ? new BigDecimal(maxAmount) : new BigDecimal("999999999");
            
            transactions = transactions.stream()
                .filter(t -> t.getAmount().compareTo(min) >= 0 && t.getAmount().compareTo(max) <= 0)
                .collect(Collectors.toList());
        }
        
        return transactions;
    }
}
