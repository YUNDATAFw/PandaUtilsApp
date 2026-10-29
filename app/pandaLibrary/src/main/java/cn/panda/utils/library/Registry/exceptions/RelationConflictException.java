package cn.panda.utils.library.Registry.exceptions;

import java.util.Map;

public class RelationConflictException extends RegistryException {

    public RelationConflictException(String message) {
        super(message);
    }

    public RelationConflictException(String message, String key) {
        super(message, key);
    }

    public RelationConflictException(String message, String key, String operation,
                                     String existingType, String newType) {
        super(message, key, null, null, operation,
              Map.of("existingType", existingType, "newType", newType));
    }

    public RelationConflictException(String message, String key, String operation,
                                     String existingType, String existingTarget,
                                     String newType) {
        super(message, key, null, null, operation,
              Map.of("existingType", existingType, "existingTarget", existingTarget, "newType", newType));
    }
}
