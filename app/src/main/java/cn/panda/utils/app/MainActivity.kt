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
    val title: String,
    val subtitle: String,
    val activityClass: Class<out Activity>
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val pages = remember {
        listOf(
            TestPageEntry(
                title = "Bluetooth 调试测试",
                subtitle = "单机自检 / 双机握手与消息互发",
                activityClass = BtSelfTestActivity::class.java
            ),
            TestPageEntry(
                title = "权限测试",
                subtitle = "运行时权限 / 特殊权限 / AppOps / Root",
                activityClass = PermissionTestActivity::class.java
            ),
            TestPageEntry(
                title = "加密测试",
                subtitle = "摘要 / 对称与口令加密 / 非对称 / Keystore",
                activityClass = CryptoTestActivity::class.java
            ),
            TestPageEntry(
                title = "Root / 设备管理员测试",
                subtitle = "Root 检测与 Shell / 文件 / 应用 / 系统 / Device Admin / Device Owner",
                activityClass = RootAdminTestActivity::class.java
            )
        )
    }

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
                        "侧边导航（可扩展任意数量页面）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                HorizontalDivider()
                pages.forEach { page ->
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
                items(pages) { page ->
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
