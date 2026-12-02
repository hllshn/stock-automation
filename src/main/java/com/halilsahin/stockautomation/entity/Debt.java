package com.halilsahin.stockautomation.entity;

import com.halilsahin.stockautomation.enums.DebtType;
import com.halilsahin.stockautomation.enums.PaymentMethod;
import com.halilsahin.stockautomation.enums.DebtDirection;
import com.halilsahin.stockautomation.enums.TransactionType;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.proxy.HibernateProxy;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.math.BigDecimal;
import java.math.RoundingMode;

@Entity
@Getter
@Setter
@ToString
@RequiredArgsConstructor
public class Debt {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    // Kalan (ödenmemiş) tutar. Eski kayıtlarda kolon double olabilir; okurken 2 haneye yuvarlanır.
    @Column(precision = 10, scale = 2)
    private BigDecimal amount = BigDecimal.ZERO;

    // İlk borç tutarı (ödemelerle değişmez). Eski kayıtlarda null olabilir -> getOriginalAmount() geri doldurur.
    @Column(name = "original_amount", precision = 10, scale = 2)
    private BigDecimal originalAmount;
    private LocalDateTime dueDate; // Vadesi
    @Column(name = "payment_date")
    private LocalDateTime paymentDate; // Ödeme tarihi
    private boolean isPaid;      // Ödeme durumu

    @Column(name = "last_payment_date")
    private LocalDateTime lastPaymentDate;

    private String description;   // Borç açıklaması
    private LocalDateTime createdAt; // Oluşturulma tarihi
    private String createdBy;     // Oluşturan kullanıcı

    @Enumerated(EnumType.STRING)
    private PaymentMethod paymentMethod;  // Ödeme yöntemi

    @Enumerated(EnumType.STRING)
    private DebtType debtType;  // Borç türü (MAL, ÇEK, SENET, PARA)

    @Enumerated(EnumType.STRING)
    private DebtDirection direction; // Borç yönü (PAYABLE/RECEIVABLE)

    @ManyToOne
    @JoinColumn(name = "customer_id")
    @ToString.Exclude
    private Customer customer;    // İşlem yapılan müşteri

    @OneToMany(mappedBy = "debt", cascade = CascadeType.ALL, orphanRemoval = true)
    @ToString.Exclude
    private List<DebtProduct> products = new ArrayList<>();

    @OneToMany(mappedBy = "debt", cascade = CascadeType.ALL, orphanRemoval = true)
    @ToString.Exclude
    private List<Document> documents = new ArrayList<>();

    @OneToMany(mappedBy = "debt", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    @ToString.Exclude
    private List<Installment> installments;

    @OneToMany(mappedBy = "debt", fetch = FetchType.LAZY)
    @OrderBy("date ASC")
    @ToString.Exclude
    private List<Transaction> transactions = new ArrayList<>();

    public BigDecimal getAmount() {
        return amount == null ? BigDecimal.ZERO.setScale(2) : amount.setScale(2, RoundingMode.HALF_UP);
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount == null ? null : amount.setScale(2, RoundingMode.HALF_UP);
    }

    /** İlk tutar; eski kayıtlarda borç oluşturma hareketinden, o da yoksa kalan tutardan geri doldurulur. */
    public BigDecimal getOriginalAmount() {
        BigDecimal original = originalAmount;
        if (original == null && transactions != null) {
            original = transactions.stream()
                    .filter(t -> t.getType() == TransactionType.DEBT_IN || t.getType() == TransactionType.DEBT_OUT)
                    .map(Transaction::getAmount)
                    .findFirst().orElse(null);
        }
        if (original == null) {
            original = getAmount();
        }
        return original.setScale(2, RoundingMode.HALF_UP);
    }

    /** Ödenmiş/tahsil edilmiş kısım = ilk tutar - kalan. */
    public BigDecimal getPaidAmount() {
        return getOriginalAmount().subtract(getAmount()).max(BigDecimal.ZERO);
    }

    @Override
    public final boolean equals(Object o) {
        if (this == o) return true;
        if (o == null) return false;
        Class<?> oEffectiveClass = o instanceof HibernateProxy ? ((HibernateProxy) o).getHibernateLazyInitializer().getPersistentClass() : o.getClass();
        Class<?> thisEffectiveClass = this instanceof HibernateProxy ? ((HibernateProxy) this).getHibernateLazyInitializer().getPersistentClass() : this.getClass();
        if (thisEffectiveClass != oEffectiveClass) return false;
        Debt debt = (Debt) o;
        return getId() != null && Objects.equals(getId(), debt.getId());
    }

    @Override
    public final int hashCode() {
        return this instanceof HibernateProxy ? ((HibernateProxy) this).getHibernateLazyInitializer().getPersistentClass().hashCode() : getClass().hashCode();
    }

    public void addProduct(Product product, int quantity, BigDecimal unitPrice) {
        DebtProduct debtProduct = new DebtProduct();
        debtProduct.setDebt(this);
        debtProduct.setProduct(product);
        debtProduct.setQuantity(quantity);
        debtProduct.setUnitPrice(unitPrice);
        debtProduct.setSubtotal(unitPrice.multiply(BigDecimal.valueOf(quantity)));
        products.add(debtProduct);
        
        // Toplam tutarı güncelle
        setAmount(getAmount().add(debtProduct.getSubtotal()));
    }
}
