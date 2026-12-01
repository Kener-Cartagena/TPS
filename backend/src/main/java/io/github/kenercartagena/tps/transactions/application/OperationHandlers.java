package io.github.kenercartagena.tps.transactions.application;

import io.github.kenercartagena.tps.transactions.domain.TransactionType;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * The handler of each transaction type. Every {@link TransactionType} must have exactly one
 * handler, or the application does not start.
 */
@Component
class OperationHandlers {

    private final Map<TransactionType, OperationHandler> byType = new EnumMap<>(TransactionType.class);

    OperationHandlers(List<OperationHandler> handlers) {
        for (OperationHandler handler : handlers) {
            if (byType.put(handler.type(), handler) != null) {
                throw new IllegalStateException("Two handlers for " + handler.type());
            }
        }
        for (TransactionType type : TransactionType.values()) {
            if (!byType.containsKey(type)) {
                throw new IllegalStateException("No handler for " + type);
            }
        }
    }

    OperationHandler of(TransactionType type) {
        return byType.get(type);
    }
}
