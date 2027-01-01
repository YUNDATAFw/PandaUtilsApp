package cn.panda.utils.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cn.panda.utils.app.ui.theme.PandaUtilsTheme
import cn.panda.utils.library.Sql.KeyValueStore
import cn.panda.utils.library.Sql.SimpleSQLite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** SimpleSQLite 与 KeyValueStore 交互测试页。 */
class SqlTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PandaUtilsTheme { SqlTestScreen() }
        }
    }
}

private val sqlTabs = listOf("SimpleSQLite", "KeyValueStore")

@Composable
private fun SqlTestScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("就绪") }
    var result by remember { mutableStateOf("") }

    val runTask: (String, suspend () -> String) -> Unit = { label, block ->
        if (!busy) {
            busy = true
            status = "$label：执行中..."
            scope.launch {
                try {
                    result = withContext(Dispatchers.IO) { block() }
                    status = "$label：完成"
                } catch (e: Throwable) {
                    result = formatThrowable(e)
                    status = "$label：失败"
                } finally {
                    busy = false
                }
            }
        }
    }

    TestScaffold(
        title = "SQL 存储测试",
        tabs = sqlTabs,
        selectedTab = tab,
        onTabSelected = { if (!busy && tab != it) { tab = it; status = "就绪"; result = "" } }
    ) {
        StatusPanel(
            status = status,
            resultText = result,
            busy = busy,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
        ScrollableContent {
            if (tab == 0) SimpleSqliteTab(context, runTask) else KeyValueTab(context, runTask)
        }
    }
}

private fun formatRows(rows: List<Map<String, Any?>>): String {
    if (rows.isEmpty()) return "（无数据）"
    return rows.mapIndexed { index, row ->
        val body = row.entries.joinToString(", ") { "${it.key}=${it.value}" }
        "#${index + 1} { $body }"
    }.joinToString("\n")
}

@Composable
private fun SimpleSqliteTab(
    context: android.content.Context,
    runTask: (String, suspend () -> String) -> Unit
) {
    var table by remember { mutableStateOf("users") }
    var name by remember { mutableStateOf("张三") }
    var age by remember { mutableStateOf("25") }
    var score by remember { mutableStateOf("95.5") }
    var whereClause by remember { mutableStateOf("age >= ?") }
    var whereArg by remember { mutableStateOf("18") }
    var rawSql by remember { mutableStateOf("SELECT * FROM users") }
    var confirmSql by remember { mutableStateOf(false) }
    var pendingSql by remember { mutableStateOf("") }

    ConfirmDialog(
        visible = confirmSql,
        title = "执行非查询 SQL",
        message = "将直接对 easy_db 执行：${pendingSql.ifBlank { "(空)" }}\n可能修改或删除表数据，且没有撤销。",
        onConfirm = {
            confirmSql = false
            runTask("原生 SQL 执行") {
                val db = SimpleSQLite.get(context)
                db.getWritableDatabase().execSQL(pendingSql)
                "execSQL 执行完成：$pendingSql"
            }
        },
        onDismiss = { confirmSql = false }
    )

    SectionCard("表初始化与查询") {
        LabeledField(table, { table = it }, "表名（固定标识符）")
        ActionRow {
            ActionButton("初始化 users 表", {
                runTask("初始化表") {
                    val created = SimpleSQLite.get(context).initTable(table, arrayOf(
                        arrayOf("id", SimpleSQLite.ID),
                        arrayOf("name", SimpleSQLite.TEXT),
                        arrayOf("age", SimpleSQLite.INT),
                        arrayOf("score", SimpleSQLite.FLOAT)
                    ))
                    val db = SimpleSQLite.get(context)
                    "initTable=$created\nisTableExist=${db.isTableExist(table)}\n" +
                        "提示：initTable 已存在时直接返回 true，不会修改已有表结构"
                }
            })
            SecondaryButton("查询全部", {
                runTask("查询全部") {
                    val rows = SimpleSQLite.get(context).query(table, "1=1")
                    "表=$table 行数=${rows.size}\n${formatRows(rows)}"
                }
            })
        }
    }

    SectionCard("增删改与事务") {
        LabeledField(name, { name = it }, "name")
        ActionRow {
            LabeledField(age, { age = it }, "age", Modifier.weight(1f))
            LabeledField(score, { score = it }, "score", Modifier.weight(1f))
        }
        ActionRow {
            ActionButton("插入", {
                runTask("插入数据") {
                    val a = age.toIntOrNull() ?: error("age 不是整数")
                    val s = score.toDoubleOrNull() ?: error("score 不是数字")
                    val db = SimpleSQLite.get(context)
                    val ok = db.transaction(
                        table, "insert",
                        listOf(db.cv("name", name, "age", a, "score", s)),
                        null
                    )
                    val rows = db.query(table, "name = ?", name)
                    "transaction(insert)=$ok\n${formatRows(rows)}"
                }
            })
            SecondaryButton("更新年龄 +1", {
                runTask("更新数据") {
                    val db = SimpleSQLite.get(context)
                    val oldRows = db.query(table, "name = ?", name)
                    val oldAge = (oldRows.firstOrNull()?.get("age") as? Number)?.toInt() ?: error("未找到记录：$name")
                    val ok = db.transaction(
                        table, "update",
                        listOf(db.cv("age", oldAge + 1)),
                        "name = ?", name
                    )
                    "oldAge=$oldAge update=$ok\n${formatRows(db.query(table, "name = ?", name))}"
                }
            })
        }
        ActionRow {
            SecondaryButton("删除当前姓名", {
                runTask("删除数据") {
                    val db = SimpleSQLite.get(context)
                    val ok = db.transaction(table, "delete", null, "name = ?", name)
                    "delete(name=$name)=$ok\n${formatRows(db.query(table, "1=1"))}"
                }
            })
            SecondaryButton("原子批量演示", {
                runTask("批量事务") {
                    val db = SimpleSQLite.get(context)
                    val ok = db.transactionBatch(table, listOf(
                        SimpleSQLite.opDelete("name = ?", "批量临时用户"),
                        SimpleSQLite.opInsert(db.cv("name", "批量临时用户", "age", 30, "score", 88.5)),
                        SimpleSQLite.opUpdate(db.cv("age", 31), "name = ?", "批量临时用户")
                    ))
                    "transactionBatch=$ok\n${formatRows(db.query(table, "name = ?", "批量临时用户"))}"
                }
            })
        }
        LabeledField(whereClause, { whereClause = it }, "参数化查询 whereClause")
        LabeledField(whereArg, { whereArg = it }, "第一个 ? 参数")
        ActionButton("参数化查询", {
            runTask("参数化查询") {
                val rows = if (whereArg.isBlank()) {
                    SimpleSQLite.get(context).query(table, whereClause)
                } else {
                    SimpleSQLite.get(context).query(table, whereClause, whereArg)
                }
                "where=$whereClause arg=${whereArg.ifBlank { "(无)" }}\n行数=${rows.size}\n${formatRows(rows)}"
            }
        })
    }

    SectionCard("原生 SQL（getWritableDatabase）") {
        LabeledField(rawSql, { rawSql = it }, "SQL（SELECT 直接查询，其它语句需确认）", singleLine = false, maxLines = 4)
        ActionButton("执行原生 SQL", {
            val sql = rawSql.trim()
            if (sql.startsWith("select", ignoreCase = true)) {
                runTask("原生查询") {
                    val db = SimpleSQLite.get(context)
                    val cursor = db.getWritableDatabase().rawQuery(sql, null)
                    cursor.use { c ->
                        val columns = c.columnNames
                        val rows = mutableListOf<Map<String, Any?>>()
                        while (c.moveToNext()) {
                            val row = linkedMapOf<String, Any?>()
                            columns.forEachIndexed { index, column ->
                                row[column] = when (c.getType(index)) {
                                    android.database.Cursor.FIELD_TYPE_NULL -> null
                                    android.database.Cursor.FIELD_TYPE_INTEGER -> c.getLong(index)
                                    android.database.Cursor.FIELD_TYPE_FLOAT -> c.getDouble(index)
                                    android.database.Cursor.FIELD_TYPE_BLOB -> "BLOB(${c.getBlob(index).size}B)"
                                    else -> c.getString(index)
                                }
                            }
                            rows.add(row)
                        }
                        "SQL=$sql\n行数=${rows.size}\n${formatRows(rows)}"
                    }
                }
            } else {
                pendingSql = sql
                confirmSql = true
            }
        })
    }
}

@Composable
private fun KeyValueTab(
    context: android.content.Context,
    runTask: (String, suspend () -> String) -> Unit
) {
    var table by remember { mutableStateOf("kv_demo") }
    var key by remember { mutableStateOf("username") }
    var value by remember { mutableStateOf("panda") }
    var type by remember { mutableStateOf("String") }
    var selectedKey by remember { mutableStateOf("username") }
    var confirmClear by remember { mutableStateOf(false) }
    val types = listOf("String", "Int", "Long", "Float", "Double", "Boolean", "JSONObject", "JSONArray", "StringList")

    fun store() = KeyValueStore.get(context, table)

    ConfirmDialog(
        visible = confirmClear,
        title = "清空 KeyValueStore 表",
        message = "将清空表 $table 的所有键值，操作不可撤销。",
        onConfirm = {
            confirmClear = false
            runTask("清空 KV 表") {
                val store = store()
                val before = store.keys().size
                store.clear()
                "表=$table 清空前键数=$before 清空后键数=${store.keys().size}"
            }
        },
        onDismiss = { confirmClear = false }
    )

    SectionCard("表与写入") {
        LabeledField(table, { table = it }, "表名（固定标识符）")
        LabeledField(key, { key = it }, "Key")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            types.take(5).forEach { item ->
                SecondaryButton(item, { type = item }, enabled = type != item)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            types.drop(5).forEach { item ->
                SecondaryButton(item, { type = item }, enabled = type != item)
            }
        }
        LabeledField(value, { value = it }, "Value 输入（JSON/List 用多行）", singleLine = type !in listOf("JSONObject", "JSONArray", "StringList"), maxLines = 4)
        Text("当前类型：$type", style = MaterialTheme.typography.bodySmall)
        ActionButton("写入当前键值", {
            runTask("KV 写入") {
                val store = store()
                when (type) {
                    "String" -> store.put(key, value)
                    "Int" -> store.put(key, value.toIntOrNull() ?: error("Int 解析失败"))
                    "Long" -> store.put(key, value.toLongOrNull() ?: error("Long 解析失败"))
                    "Float" -> store.put(key, value.toFloatOrNull() ?: error("Float 解析失败"))
                    "Double" -> store.put(key, value.toDoubleOrNull() ?: error("Double 解析失败"))
                    "Boolean" -> store.put(key, value.toBooleanStrictOrNull() ?: error("Boolean 解析失败"))
                    "JSONObject" -> store.put(key, JSONObject(value))
                    "JSONArray" -> store.put(key, JSONArray(value))
                    "StringList" -> store.putList(key, value.split(",").map { it.trim() }.filter { it.isNotEmpty() })
                }
                "写入完成：table=$table key=$key type=${store.getType(key)}\nkeys=${store.keys()}\nall=${store.all()}"
            }
        })
    }

    SectionCard("读取/属性/删除") {
        LabeledField(selectedKey, { selectedKey = it }, "要读取或删除的 Key")
        ActionRow {
            ActionButton("严格读取", {
                runTask("KV 严格读取") {
                    val store = store()
                    buildString {
                        appendLine("key=$selectedKey type=${store.getType(selectedKey)}")
                        appendLine("contains=${store.contains(selectedKey)}")
                        appendLine("get(raw)=${store.get(selectedKey)}")
                        appendLine("getString=${runCatching { store.getString(selectedKey) }.getOrElse { "ERR: ${formatThrowable(it)}" }}")
                        appendLine("getInt=${runCatching { store.getInt(selectedKey) }.getOrElse { "ERR: ${formatThrowable(it)}" }}")
                        appendLine("getLong=${runCatching { store.getLong(selectedKey) }.getOrElse { "ERR: ${formatThrowable(it)}" }}")
                        appendLine("getFloat=${runCatching { store.getFloat(selectedKey) }.getOrElse { "ERR: ${formatThrowable(it)}" }}")
                        appendLine("getDouble=${runCatching { store.getDouble(selectedKey) }.getOrElse { "ERR: ${formatThrowable(it)}" }}")
                        appendLine("getBoolean=${runCatching { store.getBoolean(selectedKey) }.getOrElse { "ERR: ${formatThrowable(it)}" }}")
                        appendLine("getJsonObject=${runCatching { store.getJsonObject(selectedKey) }.getOrElse { "ERR: ${formatThrowable(it)}" }}")
                        appendLine("getJsonArray=${runCatching { store.getJsonArray(selectedKey) }.getOrElse { "ERR: ${formatThrowable(it)}" }}")
                        appendLine("getStringList=${runCatching { store.getStringList(selectedKey) }.getOrElse { "ERR: ${formatThrowable(it)}" }}")
                    }
                }
            })
            SecondaryButton("opt 读取", {
                runTask("KV opt 读取") {
                    val store = store()
                    buildString {
                        appendLine("optString=${store.optString(selectedKey, "默认字符串")}")
                        appendLine("optInt=${store.optInt(selectedKey, -1)}")
                        appendLine("optLong=${store.optLong(selectedKey, -1L)}")
                        appendLine("optFloat=${store.optFloat(selectedKey, -1f)}")
                        appendLine("optDouble=${store.optDouble(selectedKey, -1.0)}")
                        appendLine("optBoolean=${store.optBoolean(selectedKey, false)}")
                        appendLine("optJsonObject=${store.optJsonObject(selectedKey, JSONObject())}")
                        appendLine("optJsonArray=${store.optJsonArray(selectedKey, JSONArray())}")
                        appendLine("optStringList=${store.optStringList(selectedKey)}")
                    }
                }
            })
        }
        ActionRow {
            SecondaryButton("列出 keys/all", {
                runTask("KV 列出") {
                    val store = store()
                    "table=$table\nkeys=${store.keys()}\nall=${store.all()}"
                }
            })
            SecondaryButton("删除 Key", {
                runTask("KV 删除") {
                    val store = store()
                    val existed = store.contains(selectedKey)
                    store.remove(selectedKey)
                    "删除 key=$selectedKey 存在=$existed 删除后存在=${store.contains(selectedKey)}"
                }
            })
            SecondaryButton("清空表", { confirmClear = true })
        }
    }
}

private fun String.toBooleanStrictOrNull(): Boolean? = when (trim().lowercase()) {
    "true", "1", "yes" -> true
    "false", "0", "no" -> false
    else -> null
}
