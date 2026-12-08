package com.mobilepermission.app.ui

import android.widget.Toast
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.mobilepermission.app.data.*
import com.mobilepermission.app.permission.AppStateResult
import com.mobilepermission.app.permission.PermissionActionResult
import com.mobilepermission.app.permission.PermissionExecutor
import com.mobilepermission.app.updater.CommandRunner
import com.mobilepermission.app.updater.UpdateManager
import com.mobilepermission.app.utils.AppScanner
import com.mobilepermission.app.utils.PermissionHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    var actionResult by remember { mutableStateOf("") }
    /** Идёт операция с проверкой результата — повторные нажатия блокируются. */
    var actionBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        isLoading = true
        apps = AppScanner.scanInstalledApps(context)
        isLoading = false
        // Активный пользователь нужен для команд с --user и ручных ADB-команд.
        scope.launch { PermissionExecutor.activeUser(context) }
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
                                        val install = UpdateManager.installApk(context, file)
                                        otaStatus = if (install.ok) {
                                            "Скачано, открываю установщик..."
                                        } else {
                                            "Скачано, но установщик не открылся: ${install.message}"
                                        }
                                        actionResult = install.message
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
            if (actionBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (actionResult.isNotEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Box(
                            modifier = Modifier
                                .heightIn(max = 320.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            Text(
                                actionResult,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "Нажмите, чтобы скрыть",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.clickable { actionResult = "" }
                        )
                    }
                }
            }
            TabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Приложения") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("QUERY_ALL_PACKAGES") })
                Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text("Разрешения") })
                Tab(selected = selectedTab == 3, onClick = { selectedTab = 3 }, text = { Text("Обновления") })
                Tab(selected = selectedTab == 4, onClick = { selectedTab = 4 }, text = { Text("Привилегии") })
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
                                val isRuntime = selectedApp!!.isRuntime(permission)
                                val detail = describePermission(permission, isRuntime)
                                if (!detail.kind.supportsShellCommand) {
                                    // Отозвать нельзя — ведём на экран, где есть переключатель
                                    PermissionHelper.openPermissionSettings(context, pkg, permission)
                                } else {
                                    scope.launch {
                                        if (actionBusy) return@launch
                                        actionBusy = true
                                        try {
                                            val result = PermissionExecutor.perform(
                                                context, pkg, permission, grant, isRuntime
                                            )
                                            actionResult = formatActionResult(result)
                                            Toast.makeText(context, result.title, Toast.LENGTH_SHORT).show()
                                            // Состояние берём из подтверждения платформы:
                                            // кэш PackageManager обновляется не сразу,
                                            // и повторное сканирование вернуло бы старое.
                                            apps = applyVerifiedGrants(apps, pkg, result.verifiedGrants)
                                            selectedApp = apps.firstOrNull { it.packageName == pkg }
                                        } finally {
                                            actionBusy = false
                                        }
                                    }
                                }
                            },
                            onInspectPermission = { permission ->
                                val pkg = selectedApp!!.packageName
                                val command = PermissionHelper.inspectCommand(
                                    pkg, permission, selectedApp!!.isRuntime(permission)
                                )
                                scope.launch {
                                    val result = CommandRunner.run(context, command)
                                    actionResult = "Проверка (${result.source}):\n${result.output}"
                                }
                            },
                            onCopyAdbFor = { permission ->
                                val pkg = selectedApp!!.packageName
                                val granted = selectedApp!!.isGranted(permission)
                                PermissionHelper.copyToClipboard(
                                    context,
                                    "ADB",
                                    PermissionHelper.adbCommandFor(
                                        pkg,
                                        permission,
                                        granted,
                                        selectedApp!!.isRuntime(permission),
                                        PermissionExecutor.lastKnownUserId
                                    )
                                )
                            },
                            onOpenPermissionSettings = { permission ->
                                PermissionHelper.openPermissionSettings(
                                    context, selectedApp!!.packageName, permission
                                )
                            },
                            onInspectAppOps = {
                                val pkg = selectedApp!!.packageName
                                val command = PermissionHelper.appOpsListCommand(pkg)
                                scope.launch {
                                    val result = CommandRunner.run(context, command)
                                    actionResult =
                                        "Системные возможности (${result.source}):\n${result.output}"
                                }
                            },
                            onToggleAppEnabled = {
                                val pkg = selectedApp!!.packageName
                                val wasEnabled = selectedApp!!.isEnabled
                                scope.launch {
                                    if (actionBusy) return@launch
                                    actionBusy = true
                                    try {
                                        val result = PermissionExecutor.performAppEnabled(
                                            context, pkg, enable = !wasEnabled
                                        )
                                        actionResult = formatAppStateResult(result)
                                        Toast.makeText(context, result.title, Toast.LENGTH_SHORT).show()
                                        apps = apps.map {
                                            if (it.packageName == pkg) {
                                                it.copy(isEnabled = result.enabled ?: it.isEnabled)
                                            } else {
                                                it
                                            }
                                        }
                                        selectedApp = apps.firstOrNull { it.packageName == pkg }
                                    } finally {
                                        actionBusy = false
                                    }
                                }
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
                    onAction = { packageName, permission, grant, isRuntime ->
                        val detail = describePermission(permission, isRuntime)
                        if (!detail.kind.supportsShellCommand) {
                            PermissionHelper.openPermissionSettings(context, packageName, permission)
                        } else {
                            scope.launch {
                                if (actionBusy) return@launch
                                actionBusy = true
                                try {
                                    val result = PermissionExecutor.perform(
                                        context, packageName, permission, grant, isRuntime
                                    )
                                    actionResult = formatActionResult(result)
                                    Toast.makeText(context, result.title, Toast.LENGTH_SHORT).show()
                                    apps = applyVerifiedGrants(
                                        apps, packageName, result.verifiedGrants
                                    )
                                } finally {
                                    actionBusy = false
                                }
                            }
                        }
                    },
                    onInspect = { packageName, permission, isRuntime ->
                        val command = PermissionHelper.inspectCommand(packageName, permission, isRuntime)
                        scope.launch {
                            val result = CommandRunner.run(context, command)
                            actionResult = "Проверка (${result.source}):\n${result.output}"
                        }
                    },
                    onCopyAdb = { packageName, permission, granted, isRuntime ->
                        PermissionHelper.copyToClipboard(
                            context,
                            "ADB",
                            PermissionHelper.adbCommandFor(
                                packageName,
                                permission,
                                granted,
                                isRuntime,
                                PermissionExecutor.lastKnownUserId
                            )
                        )
                    },
                    onOpenApp = { packageName ->
                        selectedApp = apps.firstOrNull { it.packageName == packageName }
                        selectedTab = 0
                    },
                    onOpenPermissionSettings = { packageName, permission ->
                        PermissionHelper.openPermissionSettings(context, packageName, permission)
                    }
                )
                4 -> PrivilegesScreen(onRefresh = {
                    scope.launch {
                        apps = AppScanner.scanInstalledApps(context)
                    }
                })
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
                                    val install = UpdateManager.installApk(context, file)
                                    otaStatus = if (install.ok) {
                                        "Скачано, открываю установщик..."
                                    } else {
                                        "Скачано, но установщик не открылся: ${install.message}"
                                    }
                                    actionResult = install.message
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
                    AppIcon(packageName = app.packageName)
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

/**
 * Иконка приложения грузится лениво и в фоновом потоке.
 *
 * Если тянуть иконки всех установленных приложений во время сканирования,
 * главный поток замирал на несколько секунд — Android показывал диалог
 * «Приложение не отвечает». Теперь иконка нужна только для видимых строк.
 */
@Composable
fun AppIcon(packageName: String, sizeDp: Int = 40) {
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(null, packageName) {
        value = withContext(Dispatchers.IO) {
            try {
                context.packageManager.getApplicationIcon(packageName).toBitmap().asImageBitmap()
            } catch (e: Exception) {
                null
            }
        }
    }
    if (image != null) {
        Image(
            bitmap = image!!,
            contentDescription = null,
            modifier = Modifier.size(sizeDp.dp)
        )
    } else {
        Icon(
            Icons.Default.Apps,
            contentDescription = null,
            modifier = Modifier.size(sizeDp.dp)
        )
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
    onInspectPermission: (String) -> Unit,
    onCopyAdbFor: (String) -> Unit,
    onOpenPermissionSettings: (String) -> Unit,
    onInspectAppOps: () -> Unit,
    onToggleAppEnabled: () -> Unit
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
                    Text(
                        "Важно: отозвать это разрешение нельзя. Оно действует, пока объявлено в манифесте приложения. " +
                        "pm revoke для него не работает — платформа отвечает «is not a changeable permission type», " +
                        "а режим AppOps (allow/ignore) на видимость пакетов не влияет. " +
                        "Помогает только обновление приложения или его удаление.",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onInspectPermission(PermissionHelper.QUERY_ALL_PACKAGES) }) {
                            Text("Проверить режим")
                        }
                        OutlinedButton(onClick = onOpenDetails) {
                            Text("Настройки приложения")
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = { onCopyAdbFor(PermissionHelper.QUERY_ALL_PACKAGES) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Скопировать ADB-команду")
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text("Системные возможности приложения", fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Часть разрешений выдаётся при установке без согласия пользователя (уровень normal/signature) — " +
                        "их нельзя отозвать через pm revoke. Но можно ограничить саму операцию через AppOps " +
                        "и полностью отключить приложение.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onInspectAppOps, modifier = Modifier.weight(1f)) {
                        Text("Список AppOps")
                    }
                    Button(
                        onClick = onToggleAppEnabled,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (app.isEnabled) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            }
                        )
                    ) {
                        Text(if (app.isEnabled) "Отключить" else "Включить")
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    if (app.isEnabled) {
                        "«Отключить» останавливает приложение и убирает все его возможности, включая выданные при установке. Действие обратимо."
                    } else {
                        "Приложение отключено: оно не запускается и не имеет доступа ни к камере, ни к геолокации, ни к списку пакетов."
                    },
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        Spacer(modifier = Modifier.height(12.dp))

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
                isRuntime = app.isRuntime(perm),
                onRevoke = { onPermissionAction(perm, false) },
                onGrant = { onPermissionAction(perm, true) },
                onInspect = { onInspectPermission(perm) },
                onCopyAdb = { onCopyAdbFor(perm) },
                onOpenSettings = { onOpenPermissionSettings(perm) }
            )
        }
    }
}

/**
 * Карточка одного разрешения: состояние (выдано / не выдано), тип разрешения
 * и кнопки действия, подходящие именно для этого типа.
 */
@Composable
fun PermissionCard(
    permission: String,
    granted: Boolean,
    isRuntime: Boolean = false,
    onRevoke: () -> Unit,
    onGrant: () -> Unit,
    onInspect: (() -> Unit)? = null,
    onCopyAdb: () -> Unit,
    onOpenSettings: (() -> Unit)? = null
) {
    val detail = describePermission(permission, isRuntime)
    val kind = detail.kind
    val canAct = kind.supportsShellCommand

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
                    Text(
                        kind.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
            if (kind == PermissionKind.MANIFEST) {
                Text(
                    "Отозвать нельзя: действует, пока объявлено в манифесте. Поможет обновление или удаление приложения.",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (detail.isDangerous) {
                Text(
                    "Опасное разрешение",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (canAct) {
                    if (granted) {
                        Button(onClick = onRevoke) { Text("Отозвать") }
                    } else {
                        Button(onClick = onGrant) { Text("Разрешить") }
                    }
                    if (onOpenSettings != null) {
                        OutlinedButton(onClick = onOpenSettings) { Text("В настройки") }
                    }
                } else if (kind == PermissionKind.MANIFEST) {
                    if (onInspect != null) {
                        Button(onClick = onInspect) { Text("Проверить режим") }
                    }
                    OutlinedButton(onClick = onOpenSettings ?: {}) { Text("В настройки") }
                } else {
                    OutlinedButton(onClick = onOpenSettings ?: {}) { Text("Открыть в настройках") }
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
            Text("Открыть «Видеть все приложения»")
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            "Как это работает на самом деле: QUERY_ALL_PACKAGES действует, пока приложение объявляет его в манифесте. " +
            "Платформа отклоняет pm revoke для этого разрешения («is not a changeable permission type»), " +
            "а режим AppOps (allow/ignore) на видимость пакетов не влияет — её определяет объявление в манифесте.",
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "Реальные способы: 1) обновить приложение — если разработчик убрал запрос; " +
            "2) отключить или удалить приложение; " +
            "3) у части OEM есть экран «Настройки → Приложения → Специальный доступ → Видеть все приложения».",
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(modifier = Modifier.height(12.dp))
        offenders.forEach { app ->
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { onAppClick(app) }) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(packageName = app.packageName)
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


/**
 * Применяет подтверждённое платформой состояние разрешений к списку приложений.
 *
 * Кэш PackageManager инвалидируется не сразу после `pm grant/revoke`,
 * поэтому повторное сканирование могло бы вернуть старое состояние.
 */
private fun applyVerifiedGrants(
    apps: List<InstalledApp>,
    packageName: String,
    verified: Map<String, Boolean>
): List<InstalledApp> =
    if (verified.isEmpty()) {
        apps
    } else {
        apps.map { if (it.packageName == packageName) it.withVerifiedGrants(verified) else it }
    }

/** Текст результата операции над разрешением. */
private fun formatActionResult(result: PermissionActionResult): String = buildString {
    appendLine(result.title)
    appendLine(result.message)
    if (result.details.isNotEmpty()) {
        appendLine()
        append(result.details)
    }
}

/** Текст результата включения/отключения приложения. */
private fun formatAppStateResult(result: AppStateResult): String = buildString {
    appendLine(result.title)
    appendLine(result.message)
    if (result.details.isNotEmpty()) {
        appendLine()
        append(result.details)
    }
}
