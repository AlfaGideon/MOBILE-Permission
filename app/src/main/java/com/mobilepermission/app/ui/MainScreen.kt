package com.mobilepermission.app.ui

import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.mobilepermission.app.data.*
import com.mobilepermission.app.updater.UpdateManager
import com.mobilepermission.app.utils.AppScanner
import com.mobilepermission.app.utils.PermissionHelper
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen() {
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }
    var apps by remember { mutableStateOf<List<InstalledApp>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var selectedApp by remember { mutableStateOf<InstalledApp?>(null) }
    var otaRelease by remember { mutableStateOf<OtaRelease?>(null) }
    var otaChecking by remember { mutableStateOf(false) }
    var otaProgress by remember { mutableStateOf(-1) }
    var otaStatus by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        isLoading = true
        apps = AppScanner.scanInstalledApps(context)
        isLoading = false
        // OTA-проверка при старте (с момента первой версии)
        otaChecking = true
        otaRelease = UpdateManager.checkForUpdate()
        otaChecking = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("MOBILE Permission") },
                actions = {
                    IconButton(onClick = {
                        scope.launch {
                            isLoading = true
                            apps = AppScanner.scanInstalledApps(context)
                            isLoading = false
                        }
                    }) { Icon(Icons.Default.Refresh, contentDescription = "Обновить") }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            if (otaRelease != null) {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("Доступно обновление ${otaRelease?.tagName}", fontWeight = FontWeight.Bold)
                        Text(otaRelease?.body?.take(200) ?: "", style = MaterialTheme.typography.bodySmall)
                        Spacer(modifier = Modifier.height(8.dp))
                        Row {
                            Button(onClick = {
                                scope.launch {
                                    otaStatus = "Скачивание..."
                                    otaProgress = 0
                                    val file = UpdateManager.downloadApk(context, otaRelease!!.apkUrl!!) { p ->
                                        otaProgress = p
                                    }
                                    if (file != null) {
                                        otaStatus = "Скачано. Открываю установку..."
                                        UpdateManager.installApk(context, file)
                                    } else {
                                        otaStatus = "Не удалось скачать. Откройте страницу релизов."
                                    }
                                }
                            }) { Text("Скачать и установить (OTA)") }
                            Spacer(modifier = Modifier.width(8.dp))
                            OutlinedButton(onClick = { UpdateManager.openReleasesPage(context) }) {
                                Text("Релизы")
                            }
                        }
                        if (otaProgress >= 0) {
                            Spacer(modifier = Modifier.height(8.dp))
                            LinearProgressIndicator(progress = { otaProgress / 100f }, modifier = Modifier.fillMaxWidth())
                            Text("$otaProgress%")
                        }
                        if (otaStatus.isNotEmpty()) Text(otaStatus)
                    }
                }
            }
            TabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Приложения") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("QUERY_ALL_PACKAGES") })
                Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text("Разрешения") })
                Tab(selected = selectedTab == 3, onClick = { selectedTab = 3 }, text = { Text("Обновления") })
            }
            if (apps.isNotEmpty() && selectedTab == 0 && selectedApp == null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RiskCounter(
                        label = "Всего",
                        value = apps.size,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    RiskCounter(
                        label = "Опасно",
                        value = apps.count { riskForApp(it) == RiskLevel.DANGER },
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f)
                    )
                    RiskCounter(
                        label = "Внимание",
                        value = apps.count { riskForApp(it) == RiskLevel.WARNING },
                        color = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            when (selectedTab) {
                0 -> {
                    if (isLoading) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    } else if (selectedApp != null) {
                        AppDetailScreen(
                            app = selectedApp!!,
                            onBack = { selectedApp = null },
                            onOpenSettings = { PermissionHelper.openAppPermissions(context, selectedApp!!.packageName) },
                            onOpenDetails = { PermissionHelper.openAppDetails(context, selectedApp!!.packageName) },
                            onPermissionAction = { permission, grant ->
                                val pkg = selectedApp!!.packageName
                                val ok = if (grant) {
                                    PermissionHelper.tryGrantViaRoot(pkg, permission)
                                } else {
                                    PermissionHelper.tryRevokeViaRoot(pkg, permission)
                                }
                                if (!ok) {
                                    // Без root Android это запрещает — открываем настройки разрешений
                                    PermissionHelper.openAppPermissions(context, pkg)
                                }
                                scope.launch {
                                    apps = AppScanner.scanInstalledApps(context)
                                    selectedApp = apps.firstOrNull { it.packageName == pkg }
                                }
                            },
                            onCopyAdbFor = { permission ->
                                val pkg = selectedApp!!.packageName
                                val command = if (selectedApp!!.isGranted(permission)) {
                                    PermissionHelper.adbRevokeCommand(pkg, permission)
                                } else {
                                    PermissionHelper.adbGrantCommand(pkg, permission)
                                }
                                PermissionHelper.copyToClipboard(context, "ADB", command)
                            }
                        )
                    } else {
                        AppListScreen(
                            apps = apps,
                            onAppClick = { selectedApp = it }
                        )
                    }
                }
                1 -> QueryAllPackagesScreen(apps = apps, onAppClick = { selectedApp = it; selectedTab = 0 })
                2 -> AllPermissionsScreen(
                    permissions = remember(apps) { AppScanner.collectAllPermissions(apps) },
                    onAction = { packageName, permission, grant ->
                        val ok = if (grant) {
                            PermissionHelper.tryGrantViaRoot(packageName, permission)
                        } else {
                            PermissionHelper.tryRevokeViaRoot(packageName, permission)
                        }
                        if (!ok) {
                            PermissionHelper.openAppPermissions(context, packageName)
                        }
                        scope.launch {
                            apps = AppScanner.scanInstalledApps(context)
                        }
                    },
                    onCopyAdb = { packageName, permission, granted ->
                        val command = if (granted) {
                            PermissionHelper.adbRevokeCommand(packageName, permission)
                        } else {
                            PermissionHelper.adbGrantCommand(packageName, permission)
                        }
                        PermissionHelper.copyToClipboard(context, "ADB", command)
                    },
                    onOpenApp = { packageName ->
                        selectedApp = apps.firstOrNull { it.packageName == packageName }
                        selectedTab = 0
                    }
                )
                3 -> UpdateScreen(
                    checking = otaChecking,
                    release = otaRelease,
                    progress = otaProgress,
                    status = otaStatus,
                    onCheck = {
                        scope.launch {
                            otaChecking = true
                            otaRelease = UpdateManager.checkForUpdate()
                            otaChecking = false
                            otaStatus = if (otaRelease == null) "У вас последняя версия" else "Найдено обновление"
                        }
                    },
                    onDownload = {
                        if (otaRelease?.apkUrl != null) {
                            scope.launch {
                                otaStatus = "Скачивание..."
                                otaProgress = 0
                                val file = UpdateManager.downloadApk(context, otaRelease!!.apkUrl!!) { p -> otaProgress = p }
                                if (file != null) {
                                    otaStatus = "Скачано. Открываю установку..."
                                    UpdateManager.installApk(context, file)
                                } else {
                                    otaStatus = "Ошибка скачивания"
                                }
                            }
                        }
                    },
                    onOpenReleases = { UpdateManager.openReleasesPage(context) },
                    onOpenInstallPermission = { PermissionHelper.openInstallUnknownApps(context) }
                )
            }
        }
    }
}

@Composable
fun AppListScreen(apps: List<InstalledApp>, onAppClick: (InstalledApp) -> Unit) {
    if (apps.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Приложения не найдены")
        }
        return
    }
    var query by remember { mutableStateOf("") }
    var onlyRisky by remember { mutableStateOf(false) }

    val filtered = remember(apps, query, onlyRisky) {
        apps.filter { app ->
            val matchesText = query.isBlank() ||
                app.appName.contains(query, ignoreCase = true) ||
                app.packageName.contains(query, ignoreCase = true)
            val matchesRisk = !onlyRisky || riskForApp(app) != RiskLevel.SAFE
            matchesText && matchesRisk
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            placeholder = { Text("Поиск по названию или package") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = onlyRisky,
                onClick = { onlyRisky = !onlyRisky },
                label = { Text("Только с риском") }
            )
            Text(
                "Найдено: ${filtered.size} из ${apps.size}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Ничего не найдено")
            }
            return@Column
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(filtered) { app ->
            val risk = riskForApp(app)
            ListItem(
                headlineContent = { Text(app.appName, fontWeight = FontWeight.Bold) },
                supportingContent = {
                    Column {
                        Text(app.packageName, style = MaterialTheme.typography.bodySmall)
                        Text("${app.permissions.size} разрешений • v${app.versionName ?: "?"}")
                        if (app.hasQueryAllPackages) {
                            Text(
                                "⚠ QUERY_ALL_PACKAGES — видит все приложения!",
                                color = MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                },
                leadingContent = {
                    if (app.icon != null) {
                        AppIcon(icon = app.icon!!)
                    } else {
                        Icon(Icons.Default.Apps, contentDescription = null)
                    }
                },
                trailingContent = {
                    RiskBadge(risk)
                },
                modifier = Modifier.clickable { onAppClick(app) }
            )
            HorizontalDivider()
        }
        }
    }
}

@Composable
fun RiskCounter(label: String, value: Int, color: Color, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.12f))
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("$value", style = MaterialTheme.typography.titleLarge, color = color, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun AppIcon(icon: Drawable) {
    // Растеризация выполняется вне composable-вызова: try/catch вокруг
    // вызова composable-функции запрещён компилятором Compose.
    val bitmap = remember(icon) {
        try {
            icon.toBitmap().asImageBitmap()
        } catch (e: Exception) {
            null
        }
    }
    if (bitmap != null) {
        Image(bitmap = bitmap, contentDescription = null, modifier = Modifier.size(40.dp))
    } else {
        Icon(Icons.Default.Apps, contentDescription = null)
    }
}

@Composable
fun RiskBadge(risk: RiskLevel) {
    val (label, color) = when (risk) {
        RiskLevel.DANGER -> "!" to MaterialTheme.colorScheme.error
        RiskLevel.WARNING -> "?" to MaterialTheme.colorScheme.tertiary
        RiskLevel.SAFE -> "✓" to MaterialTheme.colorScheme.primary
    }
    Surface(
        color = color,
        shape = RoundedCornerShape(50),
        modifier = Modifier.size(28.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun AppDetailScreen(
    app: InstalledApp,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDetails: () -> Unit,
    onPermissionAction: (String, Boolean) -> Unit,
    onCopyAdbFor: (String) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "Назад") }
            Spacer(modifier = Modifier.width(8.dp))
            Text(app.appName, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
        Text(app.packageName)
        Text("Версия: ${app.versionName ?: "?"} • Системное: ${if (app.isSystemApp) "да" else "нет"}")
        Spacer(modifier = Modifier.height(12.dp))

        if (app.hasQueryAllPackages) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("⚠ Запрос информации обо всех пакетах (QUERY_ALL_PACKAGES)", fontWeight = FontWeight.Bold)
                    Text(
                        "Это разрешение позволяет приложению видеть список ВСЕХ установленных приложений. " +
                        "Банковские приложения могут по этому списку определять наличие root, VPN, конкурентов и ограничивать функциональность — как при root-доступе.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row {
                        Button(onClick = { onPermissionAction(PermissionHelper.QUERY_ALL_PACKAGES, false) }) {
                            Text("Отключить")
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        OutlinedButton(onClick = { onPermissionAction(PermissionHelper.QUERY_ALL_PACKAGES, true) }) {
                            Text("Включить")
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row {
                        OutlinedButton(onClick = onOpenDetails, modifier = Modifier.weight(1f)) {
                            Text("Настройки приложения")
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = { onCopyAdbFor(PermissionHelper.QUERY_ALL_PACKAGES) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Скопировать ADB-команду")
                    }
                    Text(
                        "Без root Android не позволяет напрямую отзывать или выдавать это разрешение — " +
                        "откроются настройки. На root-устройстве выполняется pm revoke / pm grant.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        Row {
            Button(onClick = onOpenSettings) { Text("Разрешения") }
            Spacer(modifier = Modifier.width(8.dp))
            OutlinedButton(onClick = onOpenDetails) { Text("Детали приложения") }
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            "Разрешения (${app.permissions.size}) — отзыв и выдача по одному",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        app.permissions.forEach { perm ->
            PermissionCard(
                permission = perm,
                granted = app.isGranted(perm),
                onRevoke = { onPermissionAction(perm, false) },
                onGrant = { onPermissionAction(perm, true) },
                onCopyAdb = { onCopyAdbFor(perm) }
            )
        }
    }
}

/**
 * Карточка одного разрешения: состояние (выдано / не выдано) и кнопки
 * «Отозвать» либо «Разрешить», плюс копирование ADB-команды.
 */
@Composable
fun PermissionCard(
    permission: String,
    granted: Boolean,
    onRevoke: () -> Unit,
    onGrant: () -> Unit,
    onCopyAdb: () -> Unit
) {
    val detail = describePermission(permission)
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        colors = if (granted) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        } else {
            CardDefaults.cardColors()
        }
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(detail.shortName, fontWeight = FontWeight.Bold)
                    Text(
                        if (granted) "✅ Выдано" else "⛔ Не выдано",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                    )
                }
                if (detail.isQueryAllPackages) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = "Опасное разрешение",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
            Text(detail.name, style = MaterialTheme.typography.bodySmall)
            Text(detail.description, style = MaterialTheme.typography.bodySmall)
            if (detail.isDangerous) {
                Text(
                    "Опасное разрешение",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (granted) {
                    OutlinedButton(onClick = onRevoke) { Text("Отозвать") }
                } else {
                    Button(onClick = onGrant) { Text("Разрешить") }
                }
                OutlinedButton(onClick = onCopyAdb) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("ADB")
                }
            }
        }
    }
}

@Composable
fun QueryAllPackagesScreen(apps: List<InstalledApp>, onAppClick: (InstalledApp) -> Unit) {
    val context = LocalContext.current
    val offenders = remember(apps) { AppScanner.findQueryAllPackagesApps(apps) }
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("QUERY_ALL_PACKAGES", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(
            "«Запрос информации обо всех пакетах» — разрешение, которое собирает информацию о том, какие приложения установлены на устройстве. " +
            "Если банковскому приложению не нравится какое-то установленное приложение, оно может ограничить свою функциональность — подобно тому, как банковские приложения не дружат с root-доступом.",
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text("Найдено приложений с этим разрешением: ${offenders.size}", fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(8.dp))
        Button(onClick = { PermissionHelper.openSpecialAccessAllApps(context) }, modifier = Modifier.fillMaxWidth()) {
            Text("Открыть «Специальный доступ» для отключения")
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            "Как отключить: Настройки → Приложения → Специальный доступ → «Видеть все приложения» / «Запрос информации обо всех пакетах» → выберите приложение → Отклонить. " +
            "На Android 11+ это делается в App info → Permissions, либо через ADB: pm revoke <package> android.permission.QUERY_ALL_PACKAGES",
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(modifier = Modifier.height(12.dp))
        offenders.forEach { app ->
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { onAppClick(app) }) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (app.icon != null) AppIcon(icon = app.icon!!)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(app.appName, fontWeight = FontWeight.Bold)
                        Text(app.packageName, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        if (offenders.isEmpty()) {
            Text("Таких приложений не найдено — отлично!")
        }
    }
}

@Composable
fun UpdateScreen(
    checking: Boolean,
    release: OtaRelease?,
    progress: Int,
    status: String,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
    onOpenReleases: () -> Unit,
    onOpenInstallPermission: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Обновление по воздуху (OTA)", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(
            "С момента первой версии приложение проверяет GitHub Releases и обновляется прямо в приложении. " +
            "Источник: github.com/AlfaGideon/MOBILE-Permission/releases",
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(modifier = Modifier.height(12.dp))
        Button(onClick = onCheck, enabled = !checking, modifier = Modifier.fillMaxWidth()) {
            Text(if (checking) "Проверка..." else "Проверить обновления")
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(onClick = onOpenInstallPermission, modifier = Modifier.fillMaxWidth()) {
            Text("Разрешить установку обновлений")
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(onClick = onOpenReleases, modifier = Modifier.fillMaxWidth()) {
            Text("Открыть страницу релизов")
        }
        if (release != null) {
            Spacer(modifier = Modifier.height(16.dp))
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("Новая версия: ${release.tagName}", fontWeight = FontWeight.Bold)
                    Text(release.body.take(500))
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(onClick = onDownload) { Text("Скачать APK и установить") }
                }
            }
        }
        if (progress >= 0) {
            Spacer(modifier = Modifier.height(12.dp))
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            Text("$progress%")
        }
        if (status.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(status)
        }
    }
}
