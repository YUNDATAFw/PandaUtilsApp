package cn.panda.utils.library.Registry.exceptions;

import java.util.HashMap;
import java.util.Map;

public class RegistryException extends RuntimeException {

    private final String key;
    private final Map<String, Object> details;
    private final String expected;
    private final String actual;
    private final String operation;

    public RegistryException(String message) {
        this(message, null, null, null, null, null);
    }

    public RegistryException(String message, String key) {
        this(message, key, null, null, null, null);
    }

    public RegistryException(String message, String key, Map<String, Object> details) {
        this(message, key, null, null, null, details);
    }

    public RegistryException(String message, String key, String expected,
                             String actual, String operation, Map<String, Object> details) {
        super(message);
        this.key = key;
        this.expected = expected;
        this.actual = actual;
        this.operation = operation;
        this.details = details != null ? details : new HashMap<>();
    }

    public String getKey() {
        return key;
    }

    public Map<String, Object> getDetails() {
        return details;
    }

    public String getExpected() {
        return expected;
    }

    public String getActual() {
        return actual;
    }

    public String getOperation() {
        return operation;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder(getClass().getSimpleName());
        sb.append(" {");
        boolean first = true;

        if (key != null) {
            sb.append("key=").append(key);
            first = false;
        }
        if (operation != null) {
            if (!first) sb.append(", ");
            sb.append("operation=").append(operation);
            first = false;
        }
        if (expected != null) {
            if (!first) sb.append(", ");
            sb.append("expected=").append(expected);
            first = false;
        }
        if (actual != null) {
            if (!first) sb.append(", ");
            sb.append("actual=").append(actual);
            first = false;
        }
        if (details != null && !details.isEmpty()) {
            if (!first) sb.append(", ");
            sb.append("details=").append(details);
        }

        sb.append("}\n");
        sb.append("  Message: ").append(getMessage());

        if (getCause() != null) {
            sb.append("\n  Cause: ").append(getCause().getClass().getSimpleName())
              .append(": ").append(getCause().getMessage());
        }

        return sb.toString();
    }
}
