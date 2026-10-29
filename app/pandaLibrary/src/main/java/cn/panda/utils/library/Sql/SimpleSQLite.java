package cn.panda.utils.library.Sql;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.util.Log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * SQLite 极简管理类 - 一键事务 + 极致简化操作。
 * <p>
 * 核心特性：
 * <ul>
 *   <li>单方法支持事务（增/删/改批量操作）</li>
 *   <li>操作极简：一行代码完成增删改查 + 事务</li>
 *   <li>无 SQL 初始化表，表存在性自动判断</li>
 *   <li>链式调用 + 快捷数据构建，减少冗余代码</li>
 *   <li>支持批量原子事务（多操作在一个事务中）</li>
 *   <li>参数化查询防 SQL 注入，支持可变参数</li>
 * </ul>
 * <p>
 * 使用示例：
 * <pre>{@code
 * // 获取实例
 * SimpleSQLite db = SimpleSQLite.get(context);
 *
 * // 初始化表
 * db.initTable("users", new String[][]{
 *     {"id", SimpleSQLite.ID},
 *     {"name", SimpleSQLite.TEXT},
 *     {"age", SimpleSQLite.INT}
 * });
 *
 * // 插入数据
 * db.transaction("users", "insert",
 *     Collections.singletonList(db.cv("name", "张三", "age", 25)),
 *     null, null);
 *
 * // 批量原子操作（删除+插入在一个事务）
 * db.transactionBatch("users", Arrays.asList(
 *     SimpleSQLite.opDelete("id = ?", "1"),
 *     SimpleSQLite.opInsert(db.cv("name", "李四", "age", 30))
 * ));
 *
 * // 参数化查询（防 SQL 注入）
 * List<Map<String, Object>> users = db.query("users", "age > ?", "18");
 * List<Map<String, Object>> result = db.query("users", "name = ? AND age > ?", "张三", "18");
 * }</pre>
 *
 */
public class SimpleSQLite {

    /** 单例实例 */
    private static SimpleSQLite sInstance;

    /** 数据库名称 */
    private static final String DB_NAME = "easy_db";

    /** 数据库版本号 */
    private static final int DB_VERSION = 1;

    /** 线程锁，用于保证多线程安全 */
    private final ReentrantLock mLock = new ReentrantLock();

    /** SQLite 辅助类实例 */
    private DBHelper mDbHelper;

    /** 应用上下文 */
    private Context mContext;

    // ==================== 字段类型常量 ====================

    /**
     * 主键字段类型：自增整数主键。
     * <p>使用示例：{"id", SimpleSQLite.ID}
     */
    public static final String ID = "INTEGER PRIMARY KEY AUTOINCREMENT";

    /**
     * 文本字段类型。
     * <p>使用示例：{"name", SimpleSQLite.TEXT}
     */
    public static final String TEXT = "TEXT";

    /**
     * 整数字段类型。
     * <p>使用示例：{"age", SimpleSQLite.INT}
     */
    public static final String INT = "INTEGER";

    /**
     * 浮点数字段类型。
     * <p>使用示例：{"price", SimpleSQLite.FLOAT}
     */
    public static final String FLOAT = "REAL";

    /**
     * 批量操作类型枚举
     */
    public enum OpType {
        INSERT, UPDATE, DELETE
    }

    /**
     * 批量事务中的单个操作
     */
    public static class Operation {
        final OpType type;
        final ContentValues contentValues;
        final String whereClause;
        final String[] whereArgs;

        private Operation(OpType type, ContentValues cv, String whereClause, String[] whereArgs) {
            this.type = type;
            this.contentValues = cv;
            this.whereClause = whereClause;
            this.whereArgs = whereArgs;
        }
    }

    /**
     * 创建插入操作
     */
    public static Operation opInsert(ContentValues cv) {
        return new Operation(OpType.INSERT, cv, null, null);
    }

    /**
     * 创建更新操作
     */
    public static Operation opUpdate(ContentValues cv, String whereClause, String... whereArgs) {
        return new Operation(OpType.UPDATE, cv, whereClause, whereArgs);
    }

    /**
     * 创建删除操作
     */
    public static Operation opDelete(String whereClause, String... whereArgs) {
        return new Operation(OpType.DELETE, null, whereClause, whereArgs);
    }

    /**
     * 私有构造方法，通过 {@link #get(Context)} 获取实例。
     *
     * @param context 应用上下文，用于初始化数据库
     */
    private SimpleSQLite(Context context) {
        mContext = context.getApplicationContext();
        mDbHelper = new DBHelper(mContext);
    }

    /**
     * 获取 SimpleSQLite 单例实例。
     * <p>
     * 线程安全的懒加载实现，确保全局只有一个数据库管理实例。
     *
     * @param context 应用上下文，用于首次初始化
     * @return SimpleSQLite 单例实例
     */
    public static SimpleSQLite get(Context context) {
        if (sInstance == null) {
            synchronized (SimpleSQLite.class) {
                if (sInstance == null) {
                    sInstance = new SimpleSQLite(context);
                }
            }
        }
        return sInstance;
    }

    // ==================== 表管理（无 SQL + 自动判断存在） ====================

    /**
     * 初始化数据表（极简版）。
     * <p>
     * 自动判断表是否存在，如果已存在则直接返回 true，避免重复创建。
     * 使用二维数组定义字段，无需手写 SQL。
     *
     * @param tableName 表名，不能为空
     * @param fields    字段配置数组，格式为 {{"字段名", "字段类型"}, ...}
     *                  <p>示例：new String[][]{{"id", ID}, {"name", TEXT}, {"age", INT}}
     * @return 建表成功返回 {@code true}，失败返回 {@code false}
     * @throws IllegalArgumentException 如果 tableName 为空或 fields 格式错误
     * @see #isTableExist(String)
     * @see #ID
     * @see #TEXT
     * @see #INT
     * @see #FLOAT
     */
    public boolean initTable(String tableName, String[][] fields) {
        if (isTableExist(tableName)) {
            return true;
        }
        mLock.lock();
        try {
            StringBuilder sql = new StringBuilder("CREATE TABLE ")
                    .append(tableName)
                    .append(" (");
            for (int i = 0; i < fields.length; i++) {
                sql.append(fields[i][0]).append(" ").append(fields[i][1]);
                if (i < fields.length - 1) {
                    sql.append(",");
                }
            }
            sql.append(")");
            mDbHelper.getWritableDatabase().execSQL(sql.toString());
            return true;
        } catch (Exception e) {
            Log.e("SimpleSQLite", "建表失败：" + tableName, e);
            return false;
        } finally {
            mLock.unlock();
        }
    }

    /**
     * 判断指定表是否存在于数据库中。
     * <p>
     * 通过查询 sqlite_master 系统表实现，线程安全。
     *
     * @param tableName 要检查的表名
     * @return 如果表存在返回 {@code true}，否则返回 {@code false}
     */
    public boolean isTableExist(String tableName) {
        mLock.lock();
        Cursor cursor = null;
        try {
            cursor = mDbHelper
                    .getReadableDatabase()
                    .rawQuery(
                            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
                            new String[]{tableName});
            return cursor != null && cursor.moveToFirst();
        } catch (Exception e) {
            return false;
        } finally {
            if (cursor != null) {
                cursor.close();
            }
            mLock.unlock();
        }
    }

    // ==================== 一键操作（单条/批量 + 事务） ====================

    /**
     * 一键事务操作（支持批量增/删/改）。
     * <p>
     * 自动开启事务，操作完成后统一提交或回滚，保证数据一致性。
     * <p>
     * 操作类型说明：
     * <ul>
     *   <li>{@code "insert"} - 批量插入，dataList 为要插入的数据列表</li>
     *   <li>{@code "update"} - 更新操作，dataList 的第一个元素为更新数据，whereClause 指定条件</li>
     *   <li>{@code "delete"} - 删除操作，dataList 传 {@code null}，whereClause 指定删除条件</li>
     * </ul>
     *
     * @param tableName   目标表名
     * @param operation   操作类型："insert"、"update" 或 "delete"（不区分大小写）
     * @param dataList    数据列表（ContentValues 集合），delete 操作可传 {@code null}
     * @param whereClause 条件子句（仅 update/delete 需要），例：{@code "id=?"}
     * @param whereArgs   条件参数（仅 update/delete 需要），替换 whereClause 中的 {@code ?}
     * @return 事务执行成功返回 {@code true}，失败返回 {@code false}
     * @see android.content.ContentValues
     * @see #cv(Object...)
     */
    public boolean transaction(
            String tableName,
            String operation,
            List<ContentValues> dataList,
            String whereClause,
            String... whereArgs) {
        mLock.lock();
        SQLiteDatabase db = null;
        try {
            db = mDbHelper.getWritableDatabase();
            db.beginTransaction();

            switch (operation.toLowerCase()) {
                case "insert":
                    if (dataList != null) {
                        for (ContentValues cv : dataList) {
                            db.insert(tableName, null, cv);
                        }
                    }
                    break;
                case "update":
                    if (dataList != null && !dataList.isEmpty()) {
                        db.update(tableName, dataList.get(0), whereClause, whereArgs);
                    }
                    break;
                case "delete":
                    db.delete(tableName, whereClause, whereArgs);
                    break;
                default:
                    Log.w("SimpleSQLite", "未知的操作类型：" + operation);
                    return false;
            }

            db.setTransactionSuccessful();
            return true;
        } catch (Exception e) {
            Log.e("SimpleSQLite", "事务失败：" + operation, e);
            return false;
        } finally {
            if (db != null) {
                db.endTransaction();
            }
            mLock.unlock();
        }
    }

    /**
     * 批量原子事务操作（多操作在一个事务中）。
     * <p>
     * 所有操作要么全部成功，要么全部回滚，保证数据一致性。
     *
     * @param tableName   目标表名
     * @param operations  操作列表，通过 {@link #opInsert}、{@link #opUpdate}、{@link #opDelete} 创建
     * @return 事务执行成功返回 {@code true}，失败返回 {@code false}
     * @see #opInsert(ContentValues)
     * @see #opUpdate(ContentValues, String, String[])
     * @see #opDelete(String, String[])
     */
    public boolean transactionBatch(String tableName, List<Operation> operations) {
        if (operations == null || operations.isEmpty()) {
            return true;
        }
        mLock.lock();
        SQLiteDatabase db = null;
        try {
            db = mDbHelper.getWritableDatabase();
            db.beginTransaction();

            for (Operation op : operations) {
                switch (op.type) {
                    case INSERT:
                        if (op.contentValues != null) {
                            db.insert(tableName, null, op.contentValues);
                        }
                        break;
                    case UPDATE:
                        if (op.contentValues != null) {
                            db.update(tableName, op.contentValues, op.whereClause, op.whereArgs);
                        }
                        break;
                    case DELETE:
                        db.delete(tableName, op.whereClause, op.whereArgs);
                        break;
                }
            }

            db.setTransactionSuccessful();
            return true;
        } catch (Exception e) {
            Log.e("SimpleSQLite", "批量事务失败：" + tableName, e);
            return false;
        } finally {
            if (db != null) {
                db.endTransaction();
            }
            mLock.unlock();
        }
    }

    /**
     * 获取可写数据库实例（供外部需要精细控制事务时使用）。
     * <p>
     * <b>注意：</b>使用此方法需自行管理事务和锁，建议优先使用 {@link #transaction} 或 {@link #transactionBatch}。
     *
     * @return SQLiteDatabase 可写实例
     */
    public SQLiteDatabase getWritableDatabase() {
        return mDbHelper.getWritableDatabase();
    }

    // ==================== 查询 ====================

    /**
     * 一键查询（原始 SQL 拼接版）。
     * <p>
     * ⚠️ <b>警告：此方法存在 SQL 注入风险！</b> 如果 where 条件包含用户输入，
     * 请使用参数化版本 {@link #query(String, String, String...)}。
     *
     * @param tableName 目标表名
     * @param where     查询条件（不含 WHERE 关键字），例：{@code "age>18 AND name='张三'"}，
     *                  传 {@code null} 查询所有记录
     * @return 查询结果列表，每个元素为一个 {@link Map}，key 为字段名，value 为字段值
     * @deprecated 存在 SQL 注入风险，请使用 {@link #query(String, String, String...)} 替代
     * @see #query(String, String, String...)
     */
    @Deprecated
    public List<Map<String, Object>> query(String tableName, String where) {
        mLock.lock();
        Cursor cursor = null;
        List<Map<String, Object>> result = new ArrayList<>();
        try {
            SQLiteDatabase db = mDbHelper.getReadableDatabase();
            String sql = "SELECT * FROM " + tableName + (where == null ? "" : " WHERE " + where);
            cursor = db.rawQuery(sql, null);
            while (cursor.moveToNext()) {
                Map<String, Object> map = new HashMap<>();
                for (int i = 0; i < cursor.getColumnCount(); i++) {
                    String key = cursor.getColumnName(i);
                    switch (cursor.getType(i)) {
                        case Cursor.FIELD_TYPE_INTEGER:
                            map.put(key, cursor.getLong(i));
                            break;
                        case Cursor.FIELD_TYPE_FLOAT:
                            map.put(key, cursor.getDouble(i));
                            break;
                        case Cursor.FIELD_TYPE_STRING:
                            map.put(key, cursor.getString(i));
                            break;
                        default:
                            map.put(key, cursor.getString(i));
                    }
                }
                result.add(map);
            }
        } catch (Exception e) {
            Log.e("SimpleSQLite", "查询失败：" + tableName, e);
        } finally {
            if (cursor != null) {
                cursor.close();
            }
            mLock.unlock();
        }
        return result;
    }

    /**
     * 一键参数化查询（安全版）。
     * <p>
     * 使用 Android 参数化查询 API，自动处理特殊字符，防止 SQL 注入攻击。
     * 支持可变参数，无需手动创建数组。
     * <p>
     * 使用示例：
     * <pre>{@code
     * // 单条件
     * db.query("users", "age > ?", "18");
     *
     * // 多条件
     * db.query("users", "name = ? AND age > ?", "张三", "18");
     *
     * // 无参数查询所有
     * db.query("users", null);
     * }</pre>
     *
     * @param tableName   目标表名
     * @param whereClause 条件模板（不含 WHERE 关键字），例：{@code "age=? AND name=?"}，
     *                    传 {@code null} 查询所有记录
     * @param whereArgs   条件参数可变参数，按顺序替换 whereClause 中的 {@code ?}，
     *                    例：{@code "18", "张三"}
     * @return 查询结果列表，每个元素为一个 {@link Map}，key 为字段名，value 为字段值
     * @see android.database.sqlite.SQLiteDatabase#query(String, String[], String, String[], String, String, String)
     */
    public List<Map<String, Object>> query(String tableName, String whereClause, String... whereArgs) {
        mLock.lock();
        Cursor cursor = null;
        List<Map<String, Object>> result = new ArrayList<>();
        try {
            SQLiteDatabase db = mDbHelper.getReadableDatabase();
            cursor = db.query(tableName, null, whereClause, whereArgs, null, null, null);
            while (cursor.moveToNext()) {
                Map<String, Object> map = new HashMap<>();
                for (int i = 0; i < cursor.getColumnCount(); i++) {
                    String key = cursor.getColumnName(i);
                    switch (cursor.getType(i)) {
                        case Cursor.FIELD_TYPE_INTEGER:
                            map.put(key, cursor.getLong(i));
                            break;
                        case Cursor.FIELD_TYPE_FLOAT:
                            map.put(key, cursor.getDouble(i));
                            break;
                        case Cursor.FIELD_TYPE_STRING:
                            map.put(key, cursor.getString(i));
                            break;
                        default:
                            map.put(key, cursor.getString(i));
                    }
                }
                result.add(map);
            }
        } catch (Exception e) {
            Log.e("SimpleSQLite", "查询失败：" + tableName, e);
        } finally {
            if (cursor != null) {
                cursor.close();
            }
            mLock.unlock();
        }
        return result;
    }

    // ==================== 快捷工具 ====================

    /**
     * 快捷构建 ContentValues（替代 new ContentValues() + 多次 put）。
     * <p>
     * 使用可变参数传入键值对，格式为 {@code key1, value1, key2, value2, ...}。
     * 支持的数据类型：String、Integer、Long、Float、Double。
     *
     * @param kv 键值对序列，长度必须为偶数，例：{@code "name", "张三", "age", 25}
     * @return 构建好的 ContentValues 对象
     * @throws IllegalArgumentException 如果参数长度为奇数
     * @see android.content.ContentValues
     * @see #transaction(String, String, java.util.List, String, String...)
     */
    public ContentValues cv(Object... kv) {
        if (kv.length % 2 != 0) {
            throw new IllegalArgumentException("参数数量必须为偶数（键值对格式）");
        }
        ContentValues cv = new ContentValues();
        for (int i = 0; i < kv.length; i += 2) {
            String key = kv[i].toString();
            Object value = kv[i + 1];
            if (value instanceof String) {
                cv.put(key, (String) value);
            } else if (value instanceof Integer) {
                cv.put(key, (Integer) value);
            } else if (value instanceof Long) {
                cv.put(key, (Long) value);
            } else if (value instanceof Float) {
                cv.put(key, (Float) value);
            } else if (value instanceof Double) {
                cv.put(key, (Double) value);
            }
        }
        return cv;
    }

    // ==================== 内部类 ====================

    /**
     * SQLite 数据库辅助类。
     * <p>
     * 继承自 {@link SQLiteOpenHelper}，负责数据库的创建和版本管理。
     * 本类采用极简策略，表结构由 {@link SimpleSQLite#initTable} 动态管理。
     */
    private static class DBHelper extends SQLiteOpenHelper {

        /**
         * 构造数据库辅助类实例。
         *
         * @param context 应用上下文
         */
        public DBHelper(Context context) {
            super(context, DB_NAME, null, DB_VERSION);
        }

        /**
         * 数据库首次创建时调用。
         * <p>
         * 本类采用动态表管理策略，此方法为空实现。
         * 实际建表操作由 {@link SimpleSQLite#initTable} 完成。
         *
         * @param db 数据库实例
         */
        @Override
        public void onCreate(SQLiteDatabase db) {
            // 动态建表，此处无需操作
        }

        /**
         * 数据库版本升级时调用。
         * <p>
         * 当前版本未实现升级逻辑，后续可根据需要添加迁移策略。
         *
         * @param db         数据库实例
         * @param oldVersion 旧版本号
         * @param newVersion 新版本号
         */
        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            // 版本升级逻辑待实现
        }
    }
}
