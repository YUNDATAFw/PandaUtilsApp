package cn.panda.utils.library.Registry.exceptions;

/**
 * P3-5: 导入内容不是合法的 Registry 导出 JSON（结构/类型/Base64/字段缺失等）。
 *
 * <p>抛出前不会修改 Registry 中的任何数据：解析与校验全部在
 * {@link cn.panda.utils.library.Registry.RegistryImporter} 内完成，通过后才进入写事务。
 */
public class ImportFormatException extends RegistryException {

    public ImportFormatException(String message) {
        super(message, null, "valid registry export json", "invalid", "import", null);
    }

    public ImportFormatException(String message, String key) {
        super(message, key, "valid registry export json", "invalid", "import", null);
    }

    public ImportFormatException(String message, Throwable cause) {
        super(message, null, "valid registry export json", "invalid", "import", null);
        if (cause != null) {
            initCause(cause);
        }
    }
}
