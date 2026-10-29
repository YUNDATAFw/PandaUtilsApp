package cn.panda.utils.library.Registry.exceptions;

import java.util.Map;

public class TransactionNotActiveException extends RegistryException {

    public TransactionNotActiveException(String message) {
        super(message);
    }

    public TransactionNotActiveException(String message, String key) {
        super(message, key);
    }

    public TransactionNotActiveException(String message, String operation,
                                         Map<String, Object> details) {
        super(message, null, null, null, operation, details);
    }
}
