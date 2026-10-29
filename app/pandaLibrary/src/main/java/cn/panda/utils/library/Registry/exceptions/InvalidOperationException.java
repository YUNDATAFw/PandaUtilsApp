package cn.panda.utils.library.Registry.exceptions;

public class InvalidOperationException extends RegistryException {

    public InvalidOperationException(String message) {
        super(message);
    }

    public InvalidOperationException(String message, String key) {
        super(message, key);
    }

    public InvalidOperationException(String message, String key, String operation) {
        super(message, key, null, null, operation, null);
    }

    public InvalidOperationException(String message, String key, String operation,
                                     java.util.Map<String, Object> details) {
        super(message, key, null, null, operation, details);
    }
}
