package cn.panda.utils.library.Registry.exceptions;

import java.util.Map;

public class MaxUndoDepthExceededException extends RegistryException {

    public MaxUndoDepthExceededException(String message) {
        super(message);
    }

    public MaxUndoDepthExceededException(String message, String key) {
        super(message, key);
    }

    public MaxUndoDepthExceededException(String message, String expected,
                                         String actual, String operation) {
        super(message, null, expected, actual, operation, null);
    }
}
