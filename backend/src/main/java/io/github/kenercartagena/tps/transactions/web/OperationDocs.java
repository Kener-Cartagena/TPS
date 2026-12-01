package io.github.kenercartagena.tps.transactions.web;

/**
 * Texts shared by every endpoint that moves money, for its OpenAPI documentation and the
 * validation of its {@code Idempotency-Key} header. They all behave the same way
 * ({@link TransactionResponses}).
 */
final class OperationDocs {

    static final String KEY_DESCRIPTION = """
            Unique per operation: generate one (a UUID is recommended) and send it again, \
            unchanged, when retrying. A retry returns the first result instead of moving \
            money twice.""";

    static final String INVALID_KEY = "must be 1 to 64 letters, digits, '.', '_', ':' or '-'";

    /** How every operation answers; the caller lists the rule codes of its own. */
    static final String OUTCOMES = """
            Responses: 201 with the transaction when it completes; 422 Problem Details with \
            the rule's code and the transactionId when it is rejected. A retry with the \
            same Idempotency-Key gets the same response plus `Idempotent-Replayed: true`; \
            the same key with a different body is 422 IDEMPOTENCY_KEY_REUSED.""";

    /** The account rules of every operation. */
    static final String ACCOUNT_RULES = "ACCOUNT_SUSPENDED, ACCOUNT_CLOSED, CURRENCY_MISMATCH";

    private OperationDocs() {
    }
}
