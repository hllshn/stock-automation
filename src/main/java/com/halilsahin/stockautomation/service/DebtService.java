package com.halilsahin.stockautomation.service;

import com.halilsahin.stockautomation.entity.Customer;
import com.halilsahin.stockautomation.entity.Debt;
import com.halilsahin.stockautomation.entity.Installment;
import com.halilsahin.stockautomation.enums.PaymentMethod;
import com.halilsahin.stockautomation.enums.TransactionType;
import com.halilsahin.stockautomation.enums.DebtDirection;
import com.halilsahin.stockautomation.enums.DebtType;
import com.halilsahin.stockautomation.repository.CustomerRepository;
import com.halilsahin.stockautomation.repository.DebtRepository;
import com.halilsahin.stockautomation.repository.InstallmentRepository;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.time.DayOfWeek;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.stream.Collectors;

@Service
@Transactional
public class DebtService {

    private final DebtRepository debtRepository;
    private final InstallmentRepository installmentRepository;
    private final TransactionService transactionService;
    private final CustomerRepository customerRepository;

    public DebtService(DebtRepository debtRepository, InstallmentRepository installmentRepository,
                       TransactionService transactionService, CustomerRepository customerRepository) {
        this.debtRepository = debtRepository;
        this.installmentRepository = installmentRepository;
        this.transactionService = transactionService;
        this.customerRepository = customerRepository;
    }

    /**
     * Bakiye açık borçlardan baştan hesaplanır (artırıp azaltmak kayma yaratır).
     * totalCredit = bizim müşteriye borcumuz (PAYABLE), totalDebt = müşterinin bize borcu (RECEIVABLE),
     * balance = totalCredit - totalDebt (hareket kaydındaki önceki/yeni bakiye ile aynı yön).
     */
    public void refreshBalance(Customer customer) {
        if (customer == null) {
            return;
        }
        BigDecimal credit = debtRepository.sumOpenAmount(customer, DebtDirection.PAYABLE).setScale(2, RoundingMode.HALF_UP);
        BigDecimal debt = debtRepository.sumOpenAmount(customer, DebtDirection.RECEIVABLE).setScale(2, RoundingMode.HALF_UP);
        customer.setTotalCredit(credit);
        customer.setTotalDebt(debt);
        customer.setBalance(credit.subtract(debt));
        customerRepository.save(customer);
    }

    // shortcut: her açılışta tüm müşteriler yeniden hesaplanır (müşteri başına 2 sorgu); binlerce müşteride toplu sorguya geçilmeli
    @EventListener(ApplicationReadyEvent.class)
    public void recalculateAllBalances() {
        customerRepository.findAll().forEach(this::refreshBalance);
    }

    // Yeni borç kaydı ekleme (taksitler cascade sayesinde birlikte kaydedilir) + DEBT_IN/DEBT_OUT hareketi
    public Debt addDebt(Debt debt) {
        if (debt.getCustomer() == null) {
            throw new IllegalArgumentException("Müşteri seçilmedi");
        }
        if (debt.getAmount().signum() <= 0) {
            throw new IllegalArgumentException("Borç tutarı sıfırdan büyük olmalı");
        }
        debt.setOriginalAmount(debt.getAmount());
        Debt savedDebt = debtRepository.save(debt);
        TransactionType type = debt.getDirection() == DebtDirection.PAYABLE ?
                TransactionType.DEBT_IN : TransactionType.DEBT_OUT;
        transactionService.recordDebt(savedDebt, type, savedDebt.getAmount());
        refreshBalance(savedDebt.getCustomer());
        return savedDebt;
    }

    // Var olan borcu güncelle (düzenleme / belge ekleme) - hareket kaydı YAZMAZ
    public Debt updateDebt(Debt debt) {
        return updateDebt(debt, debt.getCustomer());
    }

    // Borç başka müşteriye taşındıysa iki müşterinin de bakiyesi güncellenir
    public Debt updateDebt(Debt debt, Customer previousCustomer) {
        if (debt.getId() == null) {
            throw new IllegalArgumentException("Güncellenecek borç kayıtlı değil");
        }
        if (debt.getAmount().signum() < 0) {
            throw new IllegalArgumentException("Borç tutarı negatif olamaz");
        }
        Debt saved = debtRepository.save(debt);
        refreshBalance(saved.getCustomer());
        if (previousCustomer != null && !previousCustomer.equals(saved.getCustomer())) {
            refreshBalance(previousCustomer);
        }
        return saved;
    }

    // Düzenleme ekranından kalan tutar değişirse ilk tutar da aynı farkla değişir (ödenen kısım korunur)
    public void changeRemainingAmount(Debt debt, BigDecimal newRemaining) {
        BigDecimal remaining = newRemaining.setScale(2, RoundingMode.HALF_UP);
        if (remaining.signum() < 0) {
            throw new IllegalArgumentException("Borç tutarı negatif olamaz");
        }
        BigDecimal delta = remaining.subtract(debt.getAmount());
        debt.setOriginalAmount(debt.getOriginalAmount().add(delta));
        debt.setAmount(remaining);
    }

    // Tutarı taksitlere böler; kuruş farkı son taksite eklenir
    public List<Installment> createInstallments(Debt debt, int count) {
        if (count < 1) {
            throw new IllegalArgumentException("Taksit sayısı en az 1 olmalı");
        }
        BigDecimal total = debt.getAmount();
        BigDecimal base = total.divide(BigDecimal.valueOf(count), 2, RoundingMode.DOWN);
        List<Installment> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Installment inst = new Installment();
            inst.setAmount(i == count - 1 ? total.subtract(base.multiply(BigDecimal.valueOf(count - 1))) : base);
            inst.setDueDate(debt.getDueDate() != null ? debt.getDueDate().plusMonths(i) : null);
            inst.setPaid(false);
            inst.setDebt(debt);
            list.add(inst);
        }
        return list;
    }

    // Taksit öde: ana borçtan düşer, taksit bir kez ödenebilir
    public Debt payInstallment(Long installmentId) {
        Installment installment = findInstallmentById(installmentId);
        if (installment.isPaid()) {
            throw new IllegalArgumentException("Bu taksit zaten ödenmiş");
        }
        Debt debt = installment.getDebt();
        if (debt.isPaid()) {
            throw new IllegalArgumentException("Borç zaten ödenmiş");
        }
        // Doğrudan kısmi ödemeler yapıldıysa taksit kalan tutarı aşamaz
        BigDecimal amount = installment.getAmount().min(debt.getAmount());
        installment.setPaid(true);
        installment.setPaymentDate(LocalDateTime.now());
        if (amount.signum() > 0) {
            applyPayment(debt, debt.getPaymentMethod(), amount);
        }
        installmentRepository.save(installment);
        return debt;
    }

    // Tüm borçları listeleme
    public List<Debt> getAllDebts() {
        return debtRepository.findAllOrderByIsPaidAndDueDateDesc();
    }

    // Tüm borçları sıralı getir
    public List<Debt> getAllDebtsSorted(String sortBy, String direction) {
        Sort sort = Sort.by(direction.equalsIgnoreCase("asc") ? Sort.Direction.ASC : Sort.Direction.DESC, sortBy);
        return debtRepository.findAll(sort);
    }

    // Borçları filtreleme
    public List<Debt> filterDebts(
            Long customerId, 
            String direction, 
            String debtType, 
            Boolean paid, 
            String dateRange, 
            String startDateStr, 
            String endDateStr, 
            String sortBy, 
            String sortDirection) {
        
        // Tüm borçları al
        List<Debt> allDebts = debtRepository.findAll();
        
        // Müşteri filtresi
        if (customerId != null) {
            allDebts = allDebts.stream()
                .filter(debt -> debt.getCustomer() != null && 
                               debt.getCustomer().getId().equals(customerId))
                .collect(Collectors.toList());
        }
        
        // Borç yönü filtresi
        if (direction != null && !direction.isEmpty()) {
            try {
                DebtDirection directionEnum = DebtDirection.valueOf(direction);
                allDebts = allDebts.stream()
                    .filter(debt -> debt.getDirection() == directionEnum)
                    .collect(Collectors.toList());
            } catch (IllegalArgumentException e) {
                // Geçersiz enum değeri, filtreleme yapma
            }
        }
        
        // Borç tipi filtresi
        if (debtType != null && !debtType.isEmpty()) {
            try {
                DebtType typeEnum = DebtType.valueOf(debtType);
                allDebts = allDebts.stream()
                    .filter(debt -> debt.getDebtType() == typeEnum)
                    .collect(Collectors.toList());
            } catch (IllegalArgumentException e) {
                // Geçersiz enum değeri, filtreleme yapma
            }
        }
        
        // Ödeme durumu filtresi
        if (paid != null) {
            allDebts = allDebts.stream()
                .filter(debt -> debt.isPaid() == paid)
                .collect(Collectors.toList());
        }
        
        // Tarih aralığı filtresi
        if (dateRange != null && !dateRange.isEmpty()) {
            LocalDateTime now = LocalDateTime.now();
            
            switch (dateRange) {
                case "TODAY":
                    LocalDateTime startOfDay = now.toLocalDate().atStartOfDay();
                    LocalDateTime endOfDay = startOfDay.plusDays(1);
                    allDebts = allDebts.stream()
                        .filter(debt -> debt.getDueDate() != null && debt.getDueDate().isAfter(startOfDay) && 
                                       debt.getDueDate().isBefore(endOfDay))
                        .collect(Collectors.toList());
                    break;
                case "THIS_WEEK":
                    LocalDateTime startOfWeek = now.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                        .atStartOfDay();
                    LocalDateTime endOfWeek = startOfWeek.plusDays(7);
                    allDebts = allDebts.stream()
                        .filter(debt -> debt.getDueDate() != null && debt.getDueDate().isAfter(startOfWeek) && 
                                       debt.getDueDate().isBefore(endOfWeek))
                        .collect(Collectors.toList());
                    break;
                case "THIS_MONTH":
                    LocalDateTime startOfMonth = now.toLocalDate().withDayOfMonth(1).atStartOfDay();
                    LocalDateTime endOfMonth = startOfMonth.plusMonths(1);
                    allDebts = allDebts.stream()
                        .filter(debt -> debt.getDueDate() != null && debt.getDueDate().isAfter(startOfMonth) && 
                                       debt.getDueDate().isBefore(endOfMonth))
                        .collect(Collectors.toList());
                    break;
                case "OVERDUE":
                    allDebts = allDebts.stream()
                        .filter(debt -> !debt.isPaid() && debt.getDueDate() != null && debt.getDueDate().isBefore(now))
                        .collect(Collectors.toList());
                    break;
                case "UPCOMING":
                    LocalDateTime threeDaysLater = now.plusDays(3);
                    allDebts = allDebts.stream()
                        .filter(debt -> !debt.isPaid() && debt.getDueDate() != null &&
                                       debt.getDueDate().isAfter(now) && 
                                       debt.getDueDate().isBefore(threeDaysLater))
                        .collect(Collectors.toList());
                    break;
            }
        } else if (startDateStr != null && !startDateStr.isEmpty() && 
                  endDateStr != null && !endDateStr.isEmpty()) {
            try {
                // Manuel tarih aralığı
                LocalDateTime startDate = LocalDate.parse(startDateStr).atStartOfDay();
                LocalDateTime endDate = LocalDate.parse(endDateStr).plusDays(1).atStartOfDay();
                
                allDebts = allDebts.stream()
                    .filter(debt -> debt.getDueDate() != null && debt.getDueDate().isAfter(startDate) && 
                                   debt.getDueDate().isBefore(endDate))
                    .collect(Collectors.toList());
            } catch (Exception e) {
                // Tarih ayrıştırma hatası, filtreleme yapma
            }
        }
        
        // Sıralama
        if (sortBy != null && !sortBy.isEmpty()) {
            final String finalSortBy = sortBy;
            final boolean isAscending = "asc".equalsIgnoreCase(sortDirection);
            
            Comparator<Debt> comparator = null;
            
            switch (finalSortBy) {
                case "id":
                    comparator = Comparator.comparing(Debt::getId);
                    break;
                case "amount":
                    comparator = Comparator.comparing(Debt::getAmount);
                    break;
                case "dueDate":
                    comparator = Comparator.comparing(Debt::getDueDate, Comparator.nullsLast(Comparator.naturalOrder()));
                    break;
                case "customer":
                    comparator = Comparator.comparing(
                        debt -> debt.getCustomer() != null ? 
                            debt.getCustomer().getFirstName() : "", 
                        Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)
                    );
                    break;
                case "isPaid":
                    comparator = Comparator.comparing(Debt::isPaid);
                    break;
                case "direction":
                    comparator = Comparator.comparing(
                        debt -> debt.getDirection() != null ? 
                            debt.getDirection().name() : "", 
                        Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)
                    );
                    break;
                case "debtType":
                    comparator = Comparator.comparing(
                        debt -> debt.getDebtType() != null ? 
                            debt.getDebtType().name() : "", 
                        Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)
                    );
                    break;
                default:
                    comparator = Comparator.comparing(Debt::getDueDate, Comparator.nullsLast(Comparator.naturalOrder()));
            }
            
            if (!isAscending) {
                comparator = comparator.reversed();
            }
            
            allDebts.sort(comparator);
        }
        
        return allDebts;
    }

    // Belirtilen ID'ye sahip borcu döndürme
    public record VeresiyeRow(Customer customer, BigDecimal open, LocalDateTime oldestDue) {
        public boolean overdue() {
            return oldestDue != null && oldestDue.isBefore(LocalDateTime.now());
        }
    }

    // Sade defter: RECEIVABLE = veresiye (müşteri bize borçlu), PAYABLE = tedarikçiye borcumuz. En büyük önce.
    @Transactional(readOnly = true)
    public List<VeresiyeRow> ledger(DebtDirection direction) {
        List<Object[]> totals = debtRepository.openTotalsByCustomer(direction);
        Map<Long, Customer> customers = customerRepository.findAllById(
                totals.stream().map(t -> (Long) t[0]).toList()).stream()
                .collect(Collectors.toMap(Customer::getId, c -> c));
        return totals.stream()
                .map(t -> new VeresiyeRow(customers.get((Long) t[0]),
                        ((BigDecimal) t[1]).setScale(2, RoundingMode.HALF_UP), (LocalDateTime) t[2]))
                .sorted(Comparator.comparing(VeresiyeRow::open).reversed())
                .toList();
    }

    @Transactional(readOnly = true)
    public List<Debt> openDebts(Long customerId, DebtDirection direction) {
        return debtRepository.openDebtsOldestFirst(customerId, direction);
    }

    // Veresiye yaz (RECEIVABLE) veya tedarikçi borcu ekle (PAYABLE)
    public Debt addOpenDebt(Long customerId, DebtDirection direction, BigDecimal amount, String note, LocalDate dueDate) {
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("Tutar sıfırdan büyük olmalı");
        }
        Debt debt = new Debt();
        debt.setCustomer(customerRepository.findById(customerId)
                .orElseThrow(() -> new IllegalArgumentException("Müşteri bulunamadı")));
        debt.setAmount(amount);
        debt.setDirection(direction);
        debt.setDebtType(DebtType.PRODUCT);
        debt.setDescription(note == null || note.isBlank() ? null : note.trim());
        debt.setDueDate(dueDate == null ? null : dueDate.atStartOfDay());
        debt.setCreatedAt(LocalDateTime.now());
        return addDebt(debt);
    }

    // Tek seferde ödeme al/yap: en eski vadeli borçtan başlayarak dağıtılır, her borç için ayrı hareket kaydı
    public void settle(Long customerId, DebtDirection direction, BigDecimal amount, PaymentMethod paymentMethod) {
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("Ödeme tutarı sıfırdan büyük olmalı");
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("Ödeme tutarı en fazla 2 ondalık basamak olabilir");
        }
        List<Debt> open = openDebts(customerId, direction);
        BigDecimal total = open.stream().map(Debt::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (amount.compareTo(total) > 0) {
            throw new IllegalArgumentException("Ödeme tutarı açık borçtan ("
                    + String.format(new java.util.Locale("tr", "TR"), "%,.2f", total) + " TL) büyük olamaz");
        }
        BigDecimal rest = amount.setScale(2, RoundingMode.HALF_UP);
        for (Debt debt : open) {
            if (rest.signum() == 0) {
                break;
            }
            BigDecimal pay = rest.min(debt.getAmount());
            applyPayment(debt, paymentMethod, pay);
            rest = rest.subtract(pay);
        }
    }

    public Debt findDebtById(Long debtId) {
        return debtRepository.findById(debtId)
                .orElseThrow(() -> new IllegalArgumentException("Borç bulunamadı: " + debtId));
    }


    public Installment findInstallmentById(Long id) {
        return installmentRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Taksit bulunamadı: " + id));
    }

    public void payDebt(Long debtId, PaymentMethod paymentMethod, BigDecimal amount) {
        applyPayment(findDebtById(debtId), paymentMethod, amount);
    }

    private void applyPayment(Debt debt, PaymentMethod paymentMethod, BigDecimal amount) {
        if (debt.isPaid()) {
            throw new IllegalArgumentException("Borç zaten ödenmiş");
        }
        if (amount == null || amount.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("Ödeme tutarı en fazla 2 ondalık basamak olabilir");
        }
        BigDecimal pay = amount.setScale(2, RoundingMode.HALF_UP);
        if (pay.signum() <= 0) {
            throw new IllegalArgumentException("Ödeme tutarı sıfırdan büyük olmalı");
        }
        BigDecimal remaining = debt.getAmount();
        if (pay.compareTo(remaining) > 0) {
            throw new IllegalArgumentException("Ödeme tutarı kalan borçtan (" + remaining + " TL) büyük olamaz");
        }

        // Eski kayıtlar: ilk tutarı ödeme öncesi sabitle
        debt.setOriginalAmount(debt.getOriginalAmount());
        debt.setAmount(remaining.subtract(pay));
        debt.setPaymentMethod(paymentMethod);
        debt.setPaymentDate(LocalDateTime.now());
        debt.setLastPaymentDate(debt.getPaymentDate());
        if (debt.getAmount().signum() == 0) {
            debt.setPaid(true);
            if (debt.getInstallments() != null) {
                for (Installment inst : debt.getInstallments()) {
                    if (!inst.isPaid()) {
                        inst.setPaid(true);
                        inst.setPaymentDate(debt.getPaymentDate());
                    }
                }
            }
        }
        debtRepository.save(debt);

        transactionService.recordDebt(debt, debt.getDirection() == DebtDirection.PAYABLE ?
                TransactionType.DEBT_PAYMENT : TransactionType.DEBT_COLLECTION, pay);
        refreshBalance(debt.getCustomer());
    }

    // Vadesi geçen borçları getir
    public List<Debt> getOverdueDebts() {
        return debtRepository.findByIsPaidFalseAndDueDateBefore(LocalDateTime.now());
    }

    // Vadesi yaklaşan borçları getir (3 gün)
    public List<Debt> getUpcomingDebts() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime threeDaysLater = now.plusDays(3);
        return debtRepository.findByIsPaidFalseAndDueDateBetween(now, threeDaysLater);
    }

    // Borç istatistiklerini getir
    public Map<String, Object> getDebtStatistics() {
        Map<String, Object> stats = new HashMap<>();
        List<Debt> allDebts = getAllDebts();
        
        // Alınan borçlar (PAYABLE) - kalan tutar
        BigDecimal totalPayableAmount = allDebts.stream()
            .filter(d -> d.getDirection() == DebtDirection.PAYABLE && !d.isPaid())
            .map(Debt::getAmount)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
            
        // Verilen borçlar (RECEIVABLE) - kalan tutar
        BigDecimal totalReceivableAmount = allDebts.stream()
            .filter(d -> d.getDirection() == DebtDirection.RECEIVABLE && !d.isPaid())
            .map(Debt::getAmount)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
            
        // Ödenmiş tutar (tam + kısmi ödemeler; ilk tutar - kalan)
        BigDecimal paidDebtAmount = allDebts.stream()
            .map(Debt::getPaidAmount)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        
        stats.put("totalPayableAmount", totalPayableAmount);
        stats.put("totalReceivableAmount", totalReceivableAmount);
        stats.put("paidDebtAmount", paidDebtAmount);
        stats.put("overdueDebts", getOverdueDebts());
        stats.put("upcomingDebts", getUpcomingDebts());
        
        return stats;
    }

}
