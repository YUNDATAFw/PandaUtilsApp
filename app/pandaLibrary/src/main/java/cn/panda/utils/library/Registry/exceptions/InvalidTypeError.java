package cn.panda.utils.library.Registry.exceptions;

import java.util.Map;

public class InvalidTypeError extends RegistryException {

    public InvalidTypeError(String message) {
        super(message);
    }

    public InvalidTypeError(String message, String key) {
        super(message, key);
    }

    public InvalidTypeError(String message, String key, String operation) {
        super(message, key, null, null, operation, null);
    }
}
