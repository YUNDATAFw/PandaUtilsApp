package cn.panda.utils.library.Registry.exceptions;

import java.util.Map;

public class NothingToRedoException extends RegistryException {

    public NothingToRedoException(String message) {
        super(message);
    }

    public NothingToRedoException(String message, String key) {
        super(message, key);
    }

    public NothingToRedoException(String message, String operation,
                                  Map<String, Object> details) {
        super(message, null, null, null, operation, details);
    }
}
