package com.example.cineone_admin.enums;

public enum BookingStatus {
    HELD,
    PENDING,
    CONFIRMED,
    BOOKED,
    PAID,
    CANCELLED,
    EXPIRED,
    COMPLETED;

    public boolean isConfirmed() {
        return this == CONFIRMED || this == COMPLETED;
    }
}
