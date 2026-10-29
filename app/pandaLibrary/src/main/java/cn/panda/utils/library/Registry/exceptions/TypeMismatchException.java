package cn.panda.utils.library.Registry.exceptions;

import java.util.Map;

public class TypeMismatchException extends RegistryException {

    public TypeMismatchException(String message) {
        super(message);
    }

    public TypeMismatchException(String message, String key) {
        super(message, key);
    }

    public TypeMismatchException(String message, String key, String operation,
                                 String expected, String actual) {
        super(message, key, expected, actual, operation, null);
    }
}
