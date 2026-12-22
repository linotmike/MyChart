package com.MyChart.models;

/** Stored as text, so only append new values. */
public enum PaymentStatus {
    PENDING,
    SUCCEEDED,
    FAILED,
    /** The checkout was abandoned and replaced by a newer one. Still checked with the gateway for a while, in case it was paid late. */
    EXPIRED,
    /** Money returned to the patient, recorded by clinic billing staff with the provider's refund reference. */
    REFUNDED
}
