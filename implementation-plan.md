# Void Payment — Implementation Plan

## 1. Codebase Overview

| Layer | File | Role |
|---|---|---|
| Model | `TransactionStatus.java` | Enum of all payment states |
| Model | `Transaction.java` | JPA entity persisted to `transactions` table |
| Model | `PaymentRequest.java` | Inbound DTO (already has `transactionId` field) |
| Model | `PaymentResponse.java` | Outbound DTO returned by all payment operations |
| Repository | `TransactionRepository.java` | Spring Data JPA; `JpaRepository<Transaction, String>` |
| Service | `PaymentService.java` | Business logic for authorize / capture / refund |
| Controller | `PaymentController.java` | REST endpoints under `/api/payments` |
| Frontend | `app.js` | React SPA (CDN + Babel) — renders form & history table |
| Frontend | `styles.css` | CSS classes for buttons, badges, messages |

The existing pattern for every operation (capture, refund) is:

```
POST /api/payments/{operation}   →   PaymentController   →   PaymentService   →   TransactionRepository
```

The Void feature will follow exactly the same pattern.

---

## 2. Business Rules & Validations

| # | Rule |
|---|---|
| BR-1 | A void may **only** be applied to a transaction in `AUTHORIZED` status. |
| BR-2 | A transaction already in `VOIDED` status **cannot** be voided again. |
| BR-3 | Transactions in `CAPTURED`, `REFUNDED`, `DECLINED`, `INSUFFICIENT_FUNDS`, or `EXPIRED_CARD` status **cannot** be voided. |
| BR-4 | If the transaction ID does not exist in the database, return a `404`-equivalent error response. |
| BR-5 | On success the transaction status is persisted as `VOIDED`. |
| BR-6 | The cache entry for a voided transaction must be invalidated so subsequent reads reflect the new status. |

---

## 3. Files to Change

### Backend

| File | Change Type | Summary |
|---|---|---|
| `TransactionStatus.java` | **Edit** | Add `VOIDED` enum constant |
| `PaymentService.java` | **Edit** | Add `voidPayment(PaymentRequest)` method |
| `PaymentController.java` | **Edit** | Add `POST /api/payments/void` endpoint |

### Frontend

| File | Change Type | Summary |
|---|---|---|
| `styles.css` | **Edit** | Add `.status-voided` badge style and `.btn-danger` button style |
| `app.js` | **Edit** | Add `handleVoid` handler; render VOID button for `AUTHORIZED` rows; add `VOIDED` to `getStatusClass` map; update "No actions" guard |

### Tests (new files)

| File | Summary |
|---|---|
| `src/test/…/model/TransactionStatusTest.java` | Verifies `VOIDED` constant exists in the enum |
| `src/test/…/service/PaymentServiceVoidTest.java` | Unit tests for `PaymentService.voidPayment` |
| `src/test/…/controller/PaymentControllerVoidTest.java` | MockMvc integration tests for `POST /api/payments/void` |

---

## 4. Backend Changes (Detailed)

### 4.1 `TransactionStatus.java`

Add `VOIDED` to the existing enum body:

```java
public enum TransactionStatus {
    AUTHORIZED,
    CAPTURED,
    REFUNDED,
    DECLINED,
    APPROVED,
    INSUFFICIENT_FUNDS,
    EXPIRED_CARD,
    VOIDED          // ← new
}
```

### 4.2 `PaymentService.java` — new method `voidPayment`

Location: after the `refund` method, before the private helpers.

```java
@Transactional
public PaymentResponse voidPayment(PaymentRequest request) {
    simulateProcessingDelay();

    Optional<Transaction> optionalTransaction =
            transactionRepository.findById(request.getTransactionId());

    if (!optionalTransaction.isPresent()) {
        return buildErrorResponse(request.getTransactionId(), "Transaction not found");
    }

    Transaction transaction = optionalTransaction.get();

    if (transaction.getStatus() == TransactionStatus.VOIDED) {
        return buildErrorResponse(
                transaction.getId(),
                "Transaction cannot be voided. Current status: " + transaction.getStatus()
        );
    }

    if (transaction.getStatus() != TransactionStatus.AUTHORIZED) {
        return buildErrorResponse(
                transaction.getId(),
                "Transaction cannot be voided. Current status: " + transaction.getStatus()
        );
    }

    transaction.setStatus(TransactionStatus.VOIDED);
    transaction = transactionRepository.save(transaction);

    return PaymentResponse.builder()
            .transactionId(transaction.getId())
            .status(TransactionStatus.VOIDED)
            .authorizationCode(transaction.getAuthorizationCode())
            .amount(transaction.getAmount())
            .currency(transaction.getCurrency())
            .cardNumberMasked(transaction.getCardNumber())
            .message("Transaction voided successfully")
            .timestamp(LocalDateTime.now())
            .build();
}
```

**Cache note:** `getTransaction` is annotated `@Cacheable(value = "transactions", key = "#transactionId")`. After a void, the cached entry for that ID will hold the stale `AUTHORIZED` status. Two acceptable approaches:
- **Option A (recommended):** Add `@CacheEvict(value = "transactions", key = "#request.transactionId")` to `voidPayment`.
- **Option B:** Rely on the existing Caffeine 5-minute TTL and the admin cache-clear endpoint; no code change needed.

The plan recommends **Option A** for correctness, matching what `capture` and `refund` should also do (they currently do not evict — this is a pre-existing gap, not in scope here).

### 4.3 `PaymentController.java` — new endpoint

Location: after the `refund` method, before `getTransaction`.

```java
@PostMapping("/void")
public ResponseEntity<PaymentResponse> voidPayment(@RequestBody PaymentRequest request) {
    try {
        if (request.getTransactionId() == null || request.getTransactionId().isEmpty()) {
            return ResponseEntity.badRequest()
                    .body(buildErrorResponse("Transaction ID is required"));
        }

        PaymentResponse response = paymentService.voidPayment(request);

        if (response.getMessage().contains("not found")
                || response.getMessage().contains("cannot be voided")) {
            return ResponseEntity.badRequest().body(response);
        }

        return ResponseEntity.ok(response);
    } catch (Exception e) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(buildErrorResponse("Void failed: " + e.getMessage()));
    }
}
```

Note: `@Valid` is intentionally omitted (same pattern as capture/refund — card/amount fields are not validated for secondary operations since only `transactionId` is meaningful).

---

## 5. Frontend Changes (Detailed)

### 5.1 `styles.css` — new CSS rules

**New status badge** (after `.status-refunded`):

```css
.status-voided {
    background: #E9D5FF;
    color: #4C1D95;
}
```

**New danger button** (after `.btn-warning` block):

```css
.btn-danger {
    background: #EF4444;
    color: white;
}

.btn-danger:hover:not(:disabled) {
    background: #dc2626;
    transform: translateY(-2px);
    box-shadow: 0 5px 15px rgba(239, 68, 68, 0.4);
}
```

### 5.2 `app.js` — three targeted edits

**Edit 1 — Add `handleVoid` function** in `TransactionHistory`, alongside `handleCapture` and `handleRefund`:

```js
const handleVoid = async (transactionId) => {
    setActionLoading(prev => ({ ...prev, [transactionId]: 'void' }));

    try {
        const transaction = transactions.find(t => t.id === transactionId);

        const response = await fetch('/api/payments/void', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
                transactionId: transactionId,
                cardNumber: transaction.cardNumber,
                amount: transaction.amount,
                currency: transaction.currency
            })
        });

        const data = await response.json();

        if (response.ok) {
            onSuccess('Payment voided successfully!');
        } else {
            onError(data.message || 'Void failed');
        }
    } catch (error) {
        onError('Network error: ' + error.message);
    } finally {
        setActionLoading(prev => {
            const newState = { ...prev };
            delete newState[transactionId];
            return newState;
        });
    }
};
```

**Edit 2 — Add `VOIDED` to `getStatusClass`**:

```js
const getStatusClass = (status) => {
    const statusMap = {
        'AUTHORIZED':        'status-authorized',
        'CAPTURED':          'status-captured',
        'DECLINED':          'status-declined',
        'REFUNDED':          'status-refunded',
        'VOIDED':            'status-voided',          // ← new
        'INSUFFICIENT_FUNDS':'status-declined',
        'EXPIRED_CARD':      'status-declined'
    };
    return statusMap[status] || '';
};
```

**Edit 3 — Render VOID button and update "No actions" guard** in the JSX `<td>` for actions:

```jsx
{/* Existing Capture button — unchanged */}
{transaction.status === 'AUTHORIZED' && (
    <>
        <button
            className="btn btn-success btn-small"
            onClick={() => handleCapture(transaction.id)}
            disabled={actionLoading[transaction.id]}
        >
            {actionLoading[transaction.id] === 'capture' ? 'Capturing...' : 'Capture'}
        </button>
        <button
            className="btn btn-danger btn-small"
            onClick={() => handleVoid(transaction.id)}
            disabled={actionLoading[transaction.id]}
        >
            {actionLoading[transaction.id] === 'void' ? 'Voiding...' : 'Void'}
        </button>
    </>
)}

{/* Existing Refund button — unchanged */}
{transaction.status === 'CAPTURED' && (
    <button
        className="btn btn-warning btn-small"
        onClick={() => handleRefund(transaction.id)}
        disabled={actionLoading[transaction.id]}
    >
        {actionLoading[transaction.id] === 'refund' ? 'Refunding...' : 'Refund'}
    </button>
)}

{/* Updated "No actions" guard — include VOIDED */}
{(transaction.status === 'DECLINED'
    || transaction.status === 'REFUNDED'
    || transaction.status === 'VOIDED'
    || transaction.status === 'INSUFFICIENT_FUNDS'
    || transaction.status === 'EXPIRED_CARD') && (
    <span style={{ color: '#999', fontSize: '0.85rem' }}>No actions</span>
)}
```

---

## 6. Implementation Sequence

Execute changes in this order to keep the codebase in a consistent, compilable state at every step:

```
Step 1 — TransactionStatus.java       Add VOIDED constant
Step 2 — PaymentService.java          Add voidPayment() method + @CacheEvict
Step 3 — PaymentController.java       Add POST /void endpoint
Step 4 — styles.css                   Add .status-voided and .btn-danger
Step 5 — app.js                       Add handleVoid, update getStatusClass, update JSX
Step 6 — TransactionStatusTest.java   New test: enum contains VOIDED
Step 7 — PaymentServiceVoidTest.java  New tests: service-layer unit tests
Step 8 — PaymentControllerVoidTest.java  New tests: controller integration tests
Step 9 — mvn test                     Verify all tests pass
```

---

## 7. Testing Approach

### 7.1 Unit Tests — `PaymentServiceVoidTest.java`

Use `@ExtendWith(MockitoExtension.class)`. Mock `TransactionRepository`.

| Test ID | Scenario | Given | Expected |
|---|---|---|---|
| SVC-01 | Happy path | Transaction exists, status = `AUTHORIZED` | Returns response with status `VOIDED`, message "Transaction voided successfully", `save()` called once |
| SVC-02 | Already voided | Transaction exists, status = `VOIDED` | Returns error response, message contains "cannot be voided", `save()` **not** called |
| SVC-03 | Status is CAPTURED | Transaction exists, status = `CAPTURED` | Returns error response, message contains "cannot be voided", `save()` **not** called |
| SVC-04 | Status is REFUNDED | Transaction exists, status = `REFUNDED` | Returns error response, message contains "cannot be voided", `save()` **not** called |
| SVC-05 | Status is DECLINED | Transaction exists, status = `DECLINED` | Returns error response, message contains "cannot be voided", `save()` **not** called |
| SVC-06 | Transaction not found | `findById` returns empty | Returns error response, message contains "not found", `save()` **not** called |
| SVC-07 | Persisted fields preserved | Happy path | Response `transactionId`, `amount`, `currency`, `authorizationCode`, `cardNumberMasked` all match the transaction |

### 7.2 Controller Integration Tests — `PaymentControllerVoidTest.java`

Use `@WebMvcTest(PaymentController.class)`. Mock `PaymentService`.

| Test ID | Scenario | Input | Expected HTTP | Expected body |
|---|---|---|---|---|
| CTL-01 | Happy path | Valid `transactionId`, service returns VOIDED response | `200 OK` | `status = VOIDED` |
| CTL-02 | Missing transactionId (null) | `{}` | `400 Bad Request` | message = "Transaction ID is required" |
| CTL-03 | Missing transactionId (empty string) | `{"transactionId":""}` | `400 Bad Request` | message = "Transaction ID is required" |
| CTL-04 | Transaction not found | Valid ID, service returns "not found" message | `400 Bad Request` | message contains "not found" |
| CTL-05 | Already voided | Valid ID, service returns "cannot be voided" message | `400 Bad Request` | message contains "cannot be voided" |
| CTL-06 | Service throws runtime exception | Service throws `RuntimeException` | `500 Internal Server Error` | message contains "Void failed" |

### 7.3 Model Tests — `TransactionStatusTest.java`

| Test ID | Scenario | Assertion |
|---|---|---|
| MDL-01 | `VOIDED` constant exists | `TransactionStatus.valueOf("VOIDED")` does not throw |
| MDL-02 | Total enum count | Enum has exactly 8 values (existing 7 + `VOIDED`) |

### 7.4 Manual / End-to-End Test Cases

| # | Steps | Expected Result |
|---|---|---|
| E2E-01 | Authorize a payment → click **Void** | Row status changes to `VOIDED` (purple badge); success message shown; Void/Capture buttons disappear; "No actions" appears |
| E2E-02 | Authorize → Capture → try to Void via API | `400` with "cannot be voided" |
| E2E-03 | Authorize → Void → try to Void again via API | `400` with "cannot be voided" |
| E2E-04 | Authorize → Void → try to Capture via API | `400` — Capture also checks for `AUTHORIZED` |
| E2E-05 | Call `POST /api/payments/void` with empty body | `400` with "Transaction ID is required" |
| E2E-06 | Call `POST /api/payments/void` with non-existent ID | `400` with "Transaction not found" |
| E2E-07 | Void a transaction and reload history page | Voided row still shows `VOIDED` — persisted correctly |
| E2E-08 | Void a transaction and verify `/api/payments/{id}` | Returns transaction with `status: "VOIDED"` |

---

## 8. Out of Scope

- Authentication / authorisation for the void operation (no auth exists in this app today).
- Partial void (voiding a subset of an amount).
- Audit log / void reason capture.
- Notification / webhook on void.
