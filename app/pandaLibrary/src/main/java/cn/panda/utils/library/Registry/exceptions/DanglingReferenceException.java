package cn.panda.utils.library.Registry.exceptions;

import java.util.Map;

public class DanglingReferenceException extends RegistryException {

    public DanglingReferenceException(String message) {
        super(message);
    }

    public DanglingReferenceException(String message, String key) {
        super(message, key);
    }

    public DanglingReferenceException(String message, String key, String operation) {
        super(message, key, null, null, operation, null);
    }
}
