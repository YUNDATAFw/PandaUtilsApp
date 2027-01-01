package cn.panda.utils.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cn.panda.utils.app.ui.theme.PandaUtilsTheme
import kotlinx.coroutines.launch

/** 测试台首页：使用侧边抽屉导航，便于持续扩展更多测试页面。 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PandaUtilsTheme {
                MainScreen()
            }
        }
    }
}

private data class TestPageEntry(
    val category: String,
    val title: String,
    val subtitle: String,
    val activityClass: Class<out Activity>
)

private val testPages = listOf(
    TestPageEntry(
        category = "网络",
        title = "HTTP / 网络测试",
        subtitle = "OkHttp 请求 / 下载 / SSE / WebSocket / 超时取消 / 本地回环服务",
        activityClass = HttpTestActivity::class.java
    ),
    TestPageEntry(
        category = "日志",
        title = "AppLogger 日志测试",
        subtitle = "日志级别 / 文件轮转 / 导出 / 清理 / 全局配置",
        activityClass = AppLoggerTestActivity::class.java
    ),
    TestPageEntry(
        category = "存储",
        title = "Registry 注册表测试",
        subtitle = "增删改查 / 事务 / TTL / 关系 / Schema / 导入导出",
        activityClass = RegistryTestActivity::class.java
    ),
    TestPageEntry(
        category = "存储",
        title = "SQL 数据库测试",
        subtitle = "建表 / 增删改查 / 事务 / 批量 / 查询与游标",
        activityClass = SqlTestActivity::class.java
    ),
    TestPageEntry(
        category = "存储",
        title = "ZIP 压缩测试",
        subtitle = "压缩 / 解压 / 加密 / 分卷 / 进度与取消",
        activityClass = ZipTestActivity::class.java
    ),
    TestPageEntry(
        category = "工具",
        title = "通用工具测试",
        subtitle = "Base64 / 哈希 / 字符串 / URL / 文件 / 设备信息 / 崩溃处理",
        activityClass = UtilsTestActivity::class.java
    ),
    TestPageEntry(
        category = "原有页面",
        title = "Bluetooth 调试测试",
        subtitle = "单机自检 / 双机握手与消息互发 / BLE 扫描过滤",
        activityClass = BtSelfTestActivity::class.java
    ),
    TestPageEntry(
        category = "原有页面",
        title = "权限测试",
        subtitle = "运行时权限 / 特殊权限 / 自定义 AppOps / 设备管理员 / Root",
        activityClass = PermissionTestActivity::class.java
    ),
    TestPageEntry(
        category = "原有页面",
        title = "加密测试",
        subtitle = "摘要 / 对称与口令 / 非对称 / Keystore / KDF 与编码",
        activityClass = CryptoTestActivity::class.java
    ),
    TestPageEntry(
        category = "原有页面",
        title = "Root / 设备管理员测试",
        subtitle = "Root 检测与 Shell / 文件 / 应用 / 系统 / Device Admin / Device Owner",
        activityClass = RootAdminTestActivity::class.java
    )
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val pages = remember { testPages }
    val grouped = remember { pages.groupBy { it.category } }

    fun openPage(page: TestPageEntry) {
        scope.launch { drawerState.close() }
        context.startActivity(Intent(context, page.activityClass))
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp)) {
                    Text("PandaUtils 测试台", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "按模块分类的交互式测试页面",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                LazyColumn {
                    grouped.forEach { (category, categoryPages) ->
                        item(key = "header-$category") {
                            Text(
                                category,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 28.dp, vertical = 6.dp)
                            )
                        }
                        items(categoryPages, key = { it.activityClass.name }) { page ->
                            NavigationDrawerItem(
                                label = {
                                    Column {
                                        Text(page.title)
                                        Text(
                                            page.subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                },
                                selected = false,
                                onClick = { openPage(page) },
                                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                            )
                        }
                        if (category != grouped.keys.last()) {
                            item(key = "divider-$category") { HorizontalDivider() }
                        }
                    }
                }
            }
        }
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("PandaUtils 测试台") },
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Text("☰", style = MaterialTheme.typography.titleLarge)
                        }
                    }
                )
            }
        ) { padding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                grouped.forEach { (category, categoryPages) ->
                    item(key = "section-$category") {
                        Text(
                            category,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    items(categoryPages, key = { it.activityClass.name }) { page ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { openPage(page) }
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(page.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    page.subtitle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
