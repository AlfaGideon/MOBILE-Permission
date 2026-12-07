package com.mobilepermission.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mobilepermission.app.updater.CommandRunner
import kotlinx.coroutines.launch

/**
 * Экран привилегий: объясняет, что нужно, чтобы приложение могло само
 * отзывать «излишние» разрешения, и показывает текущий статус.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivilegesScreen(onRefresh: () -> Unit) {
    val context = LocalContext.current
    var shizukuInstalled by remember { mutableStateOf(false) }
    var shizukuRunning by remember { mutableStateOf(false) }
    var shizukuReady by remember { mutableStateOf(false) }
    var rootAvailable by remember { mutableStateOf(false) }
    var shizukuUid by remember { mutableStateOf(-1) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun refreshStatus() {
        shizukuInstalled = CommandRunner.isShizukuInstalled(context)
        shizukuRunning = CommandRunner.isShizukuRunning()
        shizukuReady = CommandRunner.shizukuReady()
        rootAvailable = CommandRunner.isRootAvailable()
        shizukuUid = CommandRunner.shizukuUid()
    }

    LaunchedEffect(Unit) { refreshStatus() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text("Привилегии", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(12.dp))

        StatusCard(
            title = "Shizuku (рекомендуется)",
            ok = shizukuReady,
            okText = if (shizukuUid >= 0) {
                val kind = if (shizukuUid == 0) "root — нежелательно" else "shell, как у ADB"
                "Доступ есть — команды выполняются с uid $shizukuUid ($kind)"
            } else {
                "Доступ есть — приложение может отзывать разрешения напрямую"
            },
            offText = when {
                !shizukuInstalled -> "Shizuku не установлен"
                !shizukuRunning -> "Shizuku установлен, но сервер не запущен"
                else -> "Shizuku запущен, но разрешение нашему приложению не выдано"
            }
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                CommandRunner.requestShizukuPermission { granted ->
                    message = if (granted) {
                        "Разрешение Shizuku получено — команды выполняются с правами shell"
                    } else {
                        "Разрешение не выдано: подтвердите запрос в приложении Shizuku"
                    }
                    refreshStatus()
                }
            }, modifier = Modifier.weight(1f)) {
                Text("Запросить доступ")
            }
            OutlinedButton(onClick = {
                if (!CommandRunner.openShizuku(context)) {
                    message = "Не удалось открыть Shizuku — возможно, он не установлен"
                }
            }, modifier = Modifier.weight(1f)) {
                Text("Открыть Shizuku")
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(onClick = {
            scope.launch {
                val result = CommandRunner.run(context, "id")
                message = "Проверка выполнения команды (${result.source}):\n${result.output}"
            }
        }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.PlayArrow, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Проверить выполнение команды (id)")
        }

        Spacer(modifier = Modifier.height(16.dp))
        StatusCard(
            title = "Root",
            ok = rootAvailable,
            okText = "Root доступен — команды выполняются через su",
            offText = "Root не найден (и это нормально: банковские приложения его не любят)"
        )

        Spacer(modifier = Modifier.height(16.dp))
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Как включить Shizuku без root", fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "1. Установите приложение Shizuku из Google Play.\n" +
                        "2. На компьютере выполните: adb pair <IP-телефона> <код>\n" +
                        "3. Затем выполните: adb connect <IP-телефона>:5555\n" +
                        "4. В Shizuku нажмите «Запустить».",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "Shizuku даёт обычному приложению права shell (uid 2000) — столько же, " +
                        "сколько у ADB. Это НЕ root: приложение не получает доступ к /system, " +
                        "а банковские приложения не видят никаких следов root-доступа.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "С Shizuku приложение может отзывать обычные «опасные» разрешения (pm revoke) " +
                        "и управлять AppOps-операциями: точные будильники, доступ к уведомлениям, " +
                        "исключение из оптимизации батареи.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "Чего Shizuku не делает: QUERY_ALL_PACKAGES отозвать нельзя — оно действует, " +
                        "пока приложение объявляет его в манифесте, и ни pm revoke, ни AppOps на это не влияют.",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        OutlinedButton(onClick = {
            refreshStatus()
            onRefresh()
        }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.Refresh, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Обновить статус")
        }

        if (message.isNotEmpty()) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun StatusCard(title: String, ok: Boolean, okText: String, offText: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (ok) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            }
        )
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (ok) Icons.Default.CheckCircle else Icons.Default.Info,
                contentDescription = null,
                tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(title, fontWeight = FontWeight.Bold)
                Text(if (ok) okText else offText, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
