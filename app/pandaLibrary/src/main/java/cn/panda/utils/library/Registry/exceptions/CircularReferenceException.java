package cn.panda.utils.library.Registry.exceptions;

import java.util.Map;

public class CircularReferenceException extends RegistryException {

    public CircularReferenceException(String message) {
        super(message);
    }

    public CircularReferenceException(String message, String key) {
        super(message, key);
    }

    public CircularReferenceException(String message, String key, String operation,
                                      String source, String target) {
        super(message, key, null, null, operation,
              Map.of("source", source, "target", target));
    }

    public CircularReferenceException(String message, String key, String operation,
                                      String source, String target, String cyclePath) {
        super(message, key, null, null, operation,
              Map.of("source", source, "target", target, "cyclePath", cyclePath));
    }
}
