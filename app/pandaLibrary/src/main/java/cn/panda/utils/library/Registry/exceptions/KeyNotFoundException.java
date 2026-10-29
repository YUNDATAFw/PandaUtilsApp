package cn.panda.utils.library.Registry.exceptions;

import java.util.Map;

public class KeyNotFoundException extends RegistryException {

    public KeyNotFoundException(String message) {
        super(message);
    }

    public KeyNotFoundException(String message, String key) {
        super(message, key);
    }

    public KeyNotFoundException(String message, String key, String operation) {
        super(message, key, null, null, operation, null);
    }
}
