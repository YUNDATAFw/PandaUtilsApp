package cn.panda.utils.library.Registry.exceptions;

/**
 * P2-3: 事务提交时发现被其他写入修改过的 key。
 * <p>事务采用乐观并发控制：begin 时记录全局版本号，commit 时逐 key 比较；
 * 只有事务期间没有其他人改过这些 key 才允许提交。
 */
public class TransactionConflictException extends RegistryException {

    public TransactionConflictException(String message) {
        super(message);
    }

    public TransactionConflictException(String message, String key, String operation) {
        super(message, key, null, null, operation, null);
    }
}
