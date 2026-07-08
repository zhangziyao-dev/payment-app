package com.demo.payment.service;

import com.demo.payment.model.PaymentRequest;
import com.demo.payment.model.PaymentResponse;
import com.demo.payment.model.Transaction;
import com.demo.payment.model.TransactionStatus;
import com.demo.payment.repository.TransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentServiceVoidTest {

    @Mock
    private TransactionRepository transactionRepository;

    @InjectMocks
    private PaymentService paymentService;

    private static final String TX_ID = "tx-abc-123";

    private Transaction buildTransaction(TransactionStatus status) {
        Transaction t = Transaction.builder()
                .cardNumber("****5262")
                .amount(new BigDecimal("100.00"))
                .currency("USD")
                .status(status)
                .authorizationCode("AUTH01")
                .build();
        t.setId(TX_ID);
        return t;
    }

    private PaymentRequest buildRequest() {
        return PaymentRequest.builder()
                .transactionId(TX_ID)
                .cardNumber("****5262")
                .amount(new BigDecimal("100.00"))
                .currency("USD")
                .build();
    }

    // SVC-01: Happy path — AUTHORIZED → VOIDED
    @Test
    void voidPayment_authorized_returnsVoidedResponse() {
        Transaction tx = buildTransaction(TransactionStatus.AUTHORIZED);
        when(transactionRepository.findById(TX_ID)).thenReturn(Optional.of(tx));
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(inv -> inv.getArgument(0));

        PaymentResponse response = paymentService.voidPayment(buildRequest());

        assertEquals(TransactionStatus.VOIDED, response.getStatus());
        assertEquals("Transaction voided successfully", response.getMessage());
        assertEquals(TX_ID, response.getTransactionId());
        verify(transactionRepository, times(1)).save(tx);
    }

    // SVC-02: Already VOIDED — must reject
    @Test
    void voidPayment_alreadyVoided_returnsError() {
        Transaction tx = buildTransaction(TransactionStatus.VOIDED);
        when(transactionRepository.findById(TX_ID)).thenReturn(Optional.of(tx));

        PaymentResponse response = paymentService.voidPayment(buildRequest());

        assertTrue(response.getMessage().contains("cannot be voided"),
                "Expected 'cannot be voided' in message but got: " + response.getMessage());
        verify(transactionRepository, never()).save(any());
    }

    // SVC-03 to SVC-05: Non-AUTHORIZED statuses (excluding VOIDED) must all be rejected
    @ParameterizedTest(name = "voidPayment_status_{0}_returnsError")
    @EnumSource(value = TransactionStatus.class,
            names = {"CAPTURED", "REFUNDED", "DECLINED", "INSUFFICIENT_FUNDS", "EXPIRED_CARD", "APPROVED"})
    void voidPayment_nonAuthorizedStatus_returnsError(TransactionStatus status) {
        Transaction tx = buildTransaction(status);
        when(transactionRepository.findById(TX_ID)).thenReturn(Optional.of(tx));

        PaymentResponse response = paymentService.voidPayment(buildRequest());

        assertTrue(response.getMessage().contains("cannot be voided"),
                "Expected 'cannot be voided' in message but got: " + response.getMessage());
        verify(transactionRepository, never()).save(any());
    }

    // SVC-06: Transaction not found
    @Test
    void voidPayment_transactionNotFound_returnsError() {
        when(transactionRepository.findById(TX_ID)).thenReturn(Optional.empty());

        PaymentResponse response = paymentService.voidPayment(buildRequest());

        assertTrue(response.getMessage().contains("not found"),
                "Expected 'not found' in message but got: " + response.getMessage());
        verify(transactionRepository, never()).save(any());
    }

    // SVC-07: All response fields match the persisted transaction
    @Test
    void voidPayment_authorized_responseFieldsMatchTransaction() {
        Transaction tx = buildTransaction(TransactionStatus.AUTHORIZED);
        when(transactionRepository.findById(TX_ID)).thenReturn(Optional.of(tx));
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(inv -> inv.getArgument(0));

        PaymentResponse response = paymentService.voidPayment(buildRequest());

        assertEquals(TX_ID, response.getTransactionId());
        assertEquals(new BigDecimal("100.00"), response.getAmount());
        assertEquals("USD", response.getCurrency());
        assertEquals("AUTH01", response.getAuthorizationCode());
        assertEquals("****5262", response.getCardNumberMasked());
        assertNotNull(response.getTimestamp());
    }
}

// Made with Bob
