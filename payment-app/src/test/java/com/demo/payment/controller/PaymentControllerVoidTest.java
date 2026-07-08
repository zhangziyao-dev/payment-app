package com.demo.payment.controller;

import com.demo.payment.model.PaymentRequest;
import com.demo.payment.model.PaymentResponse;
import com.demo.payment.model.TransactionStatus;
import com.demo.payment.service.PaymentService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(PaymentController.class)
class PaymentControllerVoidTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private PaymentService paymentService;

    private static final String VOID_URL = "/api/payments/void";
    private static final String TX_ID = "tx-abc-123";

    private PaymentRequest buildRequest(String transactionId) {
        return PaymentRequest.builder()
                .transactionId(transactionId)
                .cardNumber("****5262")
                .amount(new BigDecimal("100.00"))
                .currency("USD")
                .build();
    }

    private PaymentResponse buildSuccessResponse() {
        return PaymentResponse.builder()
                .transactionId(TX_ID)
                .status(TransactionStatus.VOIDED)
                .authorizationCode("AUTH01")
                .amount(new BigDecimal("100.00"))
                .currency("USD")
                .cardNumberMasked("****5262")
                .message("Transaction voided successfully")
                .timestamp(LocalDateTime.now())
                .build();
    }

    private PaymentResponse buildErrorResponse(String message) {
        return PaymentResponse.builder()
                .transactionId(TX_ID)
                .status(TransactionStatus.DECLINED)
                .message(message)
                .timestamp(LocalDateTime.now())
                .build();
    }

    // CTL-01: Happy path — service returns VOIDED → 200 OK
    @Test
    void voidPayment_success_returns200() throws Exception {
        when(paymentService.voidPayment(any(PaymentRequest.class))).thenReturn(buildSuccessResponse());

        mockMvc.perform(post(VOID_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(buildRequest(TX_ID))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("VOIDED"))
                .andExpect(jsonPath("$.transactionId").value(TX_ID))
                .andExpect(jsonPath("$.message").value("Transaction voided successfully"));
    }

    // CTL-02: Missing transactionId (null field) → 400 Bad Request
    @Test
    void voidPayment_nullTransactionId_returns400() throws Exception {
        PaymentRequest request = buildRequest(null);

        mockMvc.perform(post(VOID_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Transaction ID is required"));
    }

    // CTL-03: Missing transactionId (empty string) → 400 Bad Request
    @Test
    void voidPayment_emptyTransactionId_returns400() throws Exception {
        PaymentRequest request = buildRequest("");

        mockMvc.perform(post(VOID_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Transaction ID is required"));
    }

    // CTL-04: Service returns "Transaction not found" → 400 Bad Request
    @Test
    void voidPayment_transactionNotFound_returns400() throws Exception {
        when(paymentService.voidPayment(any(PaymentRequest.class)))
                .thenReturn(buildErrorResponse("Transaction not found"));

        mockMvc.perform(post(VOID_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(buildRequest(TX_ID))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Transaction not found"));
    }

    // CTL-05: Service returns "cannot be voided" (duplicate void or wrong status) → 400 Bad Request
    @Test
    void voidPayment_alreadyVoided_returns400() throws Exception {
        when(paymentService.voidPayment(any(PaymentRequest.class)))
                .thenReturn(buildErrorResponse("Transaction cannot be voided. Current status: VOIDED"));

        mockMvc.perform(post(VOID_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(buildRequest(TX_ID))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Transaction cannot be voided. Current status: VOIDED"));
    }

    // CTL-06: Service throws a runtime exception → 500 Internal Server Error
    @Test
    void voidPayment_serviceThrowsException_returns500() throws Exception {
        when(paymentService.voidPayment(any(PaymentRequest.class)))
                .thenThrow(new RuntimeException("Database unavailable"));

        mockMvc.perform(post(VOID_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(buildRequest(TX_ID))))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value("Void failed: Database unavailable"));
    }
}

// Made with Bob
