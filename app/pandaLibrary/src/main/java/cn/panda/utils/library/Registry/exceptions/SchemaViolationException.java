package cn.panda.utils.library.Registry.exceptions;

import cn.panda.utils.library.Registry.SchemaRegistry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * P3-2: {@link SchemaRegistry.Mode#STRICT} 模式下写入违反 Schema 时抛出。
 *
 * <p>异常里的 key / expected / actual 取第一条违规，完整列表通过
 * {@link #getViolations()} 获取；消息本身也包含全部违规描述。
 */
public class SchemaViolationException extends RegistryException {

    private final List<SchemaRegistry.Violation> violations;

    public SchemaViolationException(String key, List<SchemaRegistry.Violation> violations) {
        super(buildMessage(key, violations), key, firstExpected(violations),
                firstActual(violations), "set", buildDetails(violations));
        this.violations = Collections.unmodifiableList(new ArrayList<>(violations));
    }

    public List<SchemaRegistry.Violation> getViolations() {
        return violations;
    }

    private static String buildMessage(String key, List<SchemaRegistry.Violation> violations) {
        StringBuilder message = new StringBuilder("Schema violation for key '")
                .append(key).append("': ");
        for (int i = 0; i < violations.size(); i++) {
            if (i > 0) {
                message.append("; ");
            }
            message.append(violations.get(i).getMessage());
        }
        return message.toString();
    }

    private static String firstExpected(List<SchemaRegistry.Violation> violations) {
        return violations.isEmpty() ? null : violations.get(0).getExpected();
    }

    private static String firstActual(List<SchemaRegistry.Violation> violations) {
        return violations.isEmpty() ? null : violations.get(0).getActual();
    }

    private static Map<String, Object> buildDetails(List<SchemaRegistry.Violation> violations) {
        Map<String, Object> details = new HashMap<>();
        details.put("violations", new ArrayList<>(violations));
        return details;
    }
}
