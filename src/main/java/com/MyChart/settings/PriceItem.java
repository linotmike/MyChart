package com.MyChart.settings;

import com.MyChart.queue.Department;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** A service on a hospital's price list. Bills copy the name and price, so changing the list never changes old bills. */
@Entity
@Table(name = "price_items")
public class PriceItem {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;
    @Column(nullable = false, length = 120)
    private String name;
    @Column(name = "amount_santim", nullable = false)
    private long amountSantim;
    @Enumerated(EnumType.STRING)
    @Column(length = 30)
    private Department department;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PriceItem() {}

    public PriceItem(UUID organizationId, String name, long amountSantim, Department department) {
        this.organizationId = organizationId;
        this.createdAt = Instant.now();
        change(name, amountSantim, department);
    }

    public void change(String name, long amountSantim, Department department) {
        this.name = name;
        this.amountSantim = amountSantim;
        this.department = department;
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public String getName() { return name; }
    public long getAmountSantim() { return amountSantim; }
    public Department getDepartment() { return department; }
}
