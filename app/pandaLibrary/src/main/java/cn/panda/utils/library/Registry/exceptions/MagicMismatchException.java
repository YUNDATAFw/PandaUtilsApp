package cn.panda.utils.library.Registry.exceptions;

import java.util.Map;

public class MagicMismatchException extends RegistryException {

    public MagicMismatchException(String message) {
        super(message);
    }

    public MagicMismatchException(String message, String key) {
        super(message, key);
    }

    public MagicMismatchException(String message, String key, String expected,
                                  String actual, String operation) {
        super(message, key, expected, actual, operation, null);
    }
}
