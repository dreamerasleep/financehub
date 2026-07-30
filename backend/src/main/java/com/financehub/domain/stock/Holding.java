package com.financehub.domain.stock;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;

@Entity
@Table(name = "holdings")
public class Holding {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "account_id", nullable = false)
    private Long accountId;

    @Column(nullable = false, length = 16)
    private String symbol;

    @Column(nullable = false, precision = 20, scale = 8)
    private BigDecimal quantity;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @PrePersist
    void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() { this.updatedAt = OffsetDateTime.now(); }

    protected Holding() {}

    public Holding(Long accountId, String symbol, BigDecimal quantity) {
        this.accountId = accountId;
        this.symbol = symbol;
        this.quantity = quantity;
    }

    public Long getId()            { return id; }
    public Long getAccountId()     { return accountId; }
    public String getSymbol()      { return symbol; }
    public BigDecimal getQuantity(){ return quantity; }
    public void setSymbol(String s){ this.symbol = s; }
    public void setQuantity(BigDecimal q) { this.quantity = q; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
}
