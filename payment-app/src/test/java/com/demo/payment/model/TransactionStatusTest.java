package com.demo.payment.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TransactionStatusTest {

    @Test
    void voided_constantExists() {
        // valueOf throws IllegalArgumentException if the constant is absent
        TransactionStatus status = TransactionStatus.valueOf("VOIDED");
        assertEquals(TransactionStatus.VOIDED, status);
    }

    @Test
    void enumHasEightValues() {
        assertEquals(8, TransactionStatus.values().length,
                "Expected 8 statuses: AUTHORIZED, CAPTURED, REFUNDED, DECLINED, " +
                "APPROVED, INSUFFICIENT_FUNDS, EXPIRED_CARD, VOIDED");
    }
}

// Made with Bob
