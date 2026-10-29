package cn.panda.utils.library.Registry.exceptions;

import java.util.Map;

public class NothingToUndoException extends RegistryException {

    public NothingToUndoException(String message) {
        super(message);
    }

    public NothingToUndoException(String message, String key) {
        super(message, key);
    }

    public NothingToUndoException(String message, String operation,
                                  Map<String, Object> details) {
        super(message, null, null, null, operation, details);
    }
}
