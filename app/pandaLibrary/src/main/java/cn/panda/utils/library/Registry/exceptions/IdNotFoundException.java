package cn.panda.utils.library.Registry.exceptions;

import java.util.Map;

public class IdNotFoundException extends RegistryException {

    public IdNotFoundException(String message) {
        super(message);
    }

    public IdNotFoundException(String message, String key) {
        super(message, key);
    }

    public IdNotFoundException(String message, String key, String operation) {
        super(message, key, null, null, operation, null);
    }
}
