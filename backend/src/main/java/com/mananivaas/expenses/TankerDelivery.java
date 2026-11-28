package com.mananivaas.expenses;

import java.time.LocalDate;
import java.util.UUID;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** Water tanker details of a water-category expense. Unit price is derived (amount / litres), never stored. */
@Entity
@Table(name = "tanker_deliveries")
public class TankerDelivery extends TenantEntity {

    @Column(name = "expense_id", nullable = false, updatable = false)
    private UUID expenseId;

    @Column(name = "vendor_id", nullable = false)
    private UUID vendorId;

    @Column(name = "litres", nullable = false)
    private int litres;

    @Column(name = "delivery_date", nullable = false)
    private LocalDate deliveryDate;

    @Column(name = "vehicle_ref")
    private String vehicleRef;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected TankerDelivery() {
    }

    public TankerDelivery(UUID apartmentId, UUID expenseId, UUID vendorId, int litres, LocalDate deliveryDate, String vehicleRef,
                          UUID createdBy) {
        super(apartmentId, createdBy);
        this.expenseId = expenseId;
        edit(vendorId, litres, deliveryDate, vehicleRef);
    }

    public void edit(UUID vendorId, int litres, LocalDate deliveryDate, String vehicleRef) {
        this.vendorId = vendorId;
        this.litres = litres;
        this.deliveryDate = deliveryDate;
        this.vehicleRef = vehicleRef;
    }

    public UUID getExpenseId() { return expenseId; }
    public UUID getVendorId() { return vendorId; }
    public int getLitres() { return litres; }
    public LocalDate getDeliveryDate() { return deliveryDate; }
    public String getVehicleRef() { return vehicleRef; }
}
