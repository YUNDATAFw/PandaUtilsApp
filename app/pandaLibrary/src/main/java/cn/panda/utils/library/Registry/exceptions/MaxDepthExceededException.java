package cn.panda.utils.library.Registry.exceptions;

import java.util.Map;

public class MaxDepthExceededException extends RegistryException {

    public MaxDepthExceededException(String message) {
        super(message);
    }

    public MaxDepthExceededException(String message, String key) {
        super(message, key);
    }

    public MaxDepthExceededException(String message, String key, String expected,
                                     String actual, String operation) {
        super(message, key, expected, actual, operation, null);
    }
}
