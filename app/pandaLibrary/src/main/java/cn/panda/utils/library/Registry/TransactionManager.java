package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.TransactionNotActiveException;

public class TransactionManager {

    private Transaction activeTx;
    private int txCounter;

    public TransactionManager() {
        this.activeTx = null;
        this.txCounter = 0;
    }

    public boolean hasActive() {
        return activeTx != null && activeTx.isActive();
    }

    public Transaction begin(Transaction.TransactionCallback callback) {
        return begin(callback, 0L);
    }

    public Transaction begin(Transaction.TransactionCallback callback, long beginVersion) {
        if (hasActive()) {
            throw new TransactionNotActiveException(
                "Cannot begin: transaction " + activeTx.getTxId() + " is still active",
                "begin",
                java.util.Map.of("activeTxId", activeTx.getTxId()));
        }
        txCounter++;
        activeTx = new Transaction(txCounter, beginVersion, callback);
        return activeTx;
    }

    /** 由 Transaction 在提交/回滚结束时回调，避免直接调用 tx.commit() 后管理器仍认为有活动事务。 */
    public void finish(Transaction tx) {
        if (activeTx == tx) {
            activeTx = null;
        }
    }

    public void commit() {
        if (!hasActive()) {
            throw new TransactionNotActiveException(
                "No active transaction to commit", "commit", null);
        }
        activeTx.commit();
    }

    public void rollback() {
        if (!hasActive()) {
            throw new TransactionNotActiveException(
                "No active transaction to rollback", "rollback", null);
        }
        activeTx.rollback();
    }
}
