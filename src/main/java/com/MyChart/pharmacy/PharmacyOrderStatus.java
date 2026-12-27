package com.MyChart.pharmacy;

/** Stored as text, so only append new values. */
public enum PharmacyOrderStatus {
    SENT, ACCEPTED, READY, DISPENSED, DECLINED, CANCELLED;

    public boolean open() { return this == SENT || this == ACCEPTED || this == READY; }
}
