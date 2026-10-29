package cn.panda.utils.library.Registry.exceptions;

import java.util.Map;

public class FileCorruptedException extends RegistryException {

    public FileCorruptedException(String message) {
        super(message);
    }

    public FileCorruptedException(String message, String key) {
        super(message, key);
    }

    public FileCorruptedException(String message, String key, String expected,
                                  String actual, String operation) {
        super(message, key, expected, actual, operation, null);
    }

    /** 带根因（如反序列化抛出的运行时异常）的损坏异常。 */
    public FileCorruptedException(String message, String key, String expected,
                                  String actual, String operation, Throwable cause) {
        super(message, key, expected, actual, operation, null);
        if (cause != null) {
            initCause(cause);
        }
    }
}
