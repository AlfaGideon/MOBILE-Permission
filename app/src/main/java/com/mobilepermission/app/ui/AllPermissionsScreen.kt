package com.mobilepermission.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mobilepermission.app.data.AppPermission
import com.mobilepermission.app.data.describePermission
import com.mobilepermission.app.utils.PermissionHelper

/**
 * Глобальный список разрешений: видно, какое разрешение какому приложению
 * выдано, и каждое можно отозвать или выдать по отдельности.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AllPermissionsScreen(
    permissions: List<AppPermission>,
    onAction: (packageName: String, permission: String, grant: Boolean, isRuntime: Boolean) -> Unit,
    onInspect: (packageName: String, permission: String, isRuntime: Boolean) -> Unit,
    onCopyAdb: (packageName: String, permission: String, grant: Boolean, isRuntime: Boolean) -> Unit,
    onOpenApp: (packageName: String) -> Unit,
    onOpenPermissionSettings: (packageName: String, permission: String) -> Unit
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var onlyGranted by remember { mutableStateOf(true) }
    var onlyDangerous by remember { mutableStateOf(false) }
    var expandedApp by remember { mutableStateOf<String?>(null) }

    val filtered = remember(permissions, query, onlyGranted, onlyDangerous) {
        permissions.filter { row ->
            val matchesQuery = query.isBlank() ||
                row.appName.contains(query, ignoreCase = true) ||
                row.packageName.contains(query, ignoreCase = true) ||
                row.permission.contains(query, ignoreCase = true)
            val matchesGranted = !onlyGranted || row.granted
            val matchesDanger = !onlyDangerous || describePermission(row.permission, row.isRuntime).isDangerous
            matchesQuery && matchesGranted && matchesDanger
        }
    }

    // Группируем по приложению — так список остаётся читаемым
    val grouped: List<Pair<Pair<String, String>, List<AppPermission>>> = remember(filtered) {
        filtered.groupBy { it.packageName to it.appName }
            .toList()
            .sortedWith(
                compareByDescending<Pair<Pair<String, String>, List<AppPermission>>> { entry ->
                    entry.second.any { row -> describePermission(row.permission).isQueryAllPackages }
                }.thenBy { entry -> entry.first.second.lowercase() }
            )
    }

    val grantedCount = remember(permissions) { permissions.count { it.granted } }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(
                "Выдано разрешений: $grantedCount из ${permissions.size}",
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Поиск: приложение или разрешение") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = onlyGranted,
                    onClick = { onlyGranted = !onlyGranted },
                    label = { Text("Только выданные") }
                )
                FilterChip(
                    selected = onlyDangerous,
                    onClick = { onlyDangerous = !onlyDangerous },
                    label = { Text("Только опасные") }
                )
            }
            Text(
                "Найдено: ${filtered.size}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        HorizontalDivider()

        if (grouped.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Ничего не найдено")
            }
            return@Column
        }

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(grouped) { (key, rows) ->
                val (packageName, appName) = key
                val isOpen = expandedApp == packageName
                val appGranted = rows.count { it.granted }
                val hasQuery = rows.any { describePermission(it.permission).isQueryAllPackages }

                ListItem(
                    headlineContent = {
                        Text(appName, fontWeight = FontWeight.Bold)
                    },
                    supportingContent = {
                        Column {
                            Text(packageName, style = MaterialTheme.typography.bodySmall)
                            Text(
                                "Выдано: $appGranted из ${rows.size}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            if (hasQuery) {
                                Text(
                                    "⚠ Запрос информации обо всех пакетах",
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    },
                    leadingContent = {
                        if (hasQuery) {
                            Icon(
                                Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                        } else {
                            Icon(Icons.Default.Apps, contentDescription = null)
                        }
                    },
                    trailingContent = {
                        IconButton(onClick = { expandedApp = if (isOpen) null else packageName }) {
                            Icon(
                                if (isOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = "Развернуть"
                            )
                        }
                    },
                    modifier = Modifier.clickable {
                        expandedApp = if (isOpen) null else packageName
                    }
                )
                HorizontalDivider()

                if (isOpen) {
                    rows.sortedWith(
                        compareByDescending<AppPermission> { describePermission(it.permission, it.isRuntime).isDangerous }
                            .thenBy { it.permission }
                    ).forEach { row ->
                        PermissionCard(
                            permission = row.permission,
                            granted = row.granted,
                            isRuntime = row.isRuntime,
                            onRevoke = { onAction(row.packageName, row.permission, false, row.isRuntime) },
                            onGrant = { onAction(row.packageName, row.permission, true, row.isRuntime) },
                            onInspect = { onInspect(row.packageName, row.permission, row.isRuntime) },
                            onCopyAdb = {
                                onCopyAdb(row.packageName, row.permission, row.granted, row.isRuntime)
                            },
                            onOpenSettings = { onOpenPermissionSettings(row.packageName, row.permission) }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(onClick = { onOpenApp(packageName) }, modifier = Modifier.weight(1f)) {
                            Text("Карточка приложения")
                        }
                        OutlinedButton(
                            onClick = { PermissionHelper.openAppPermissions(context, packageName) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Системные настройки")
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}
