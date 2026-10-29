package cn.panda.utils.library.Registry.exceptions;

import java.util.Map;

public class VersionMismatchException extends RegistryException {

    public VersionMismatchException(String message) {
        super(message);
    }

    public VersionMismatchException(String message, String key) {
        super(message, key);
    }

    public VersionMismatchException(String message, String key, String expected,
                                    String actual, String operation) {
        super(message, key, expected, actual, operation, null);
    }
}
