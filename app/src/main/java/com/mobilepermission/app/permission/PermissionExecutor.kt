package com.mobilepermission.app.permission

import android.content.Context
import com.mobilepermission.app.data.PermissionKind
import com.mobilepermission.app.data.describePermission
import com.mobilepermission.app.data.title
import com.mobilepermission.app.updater.CommandRunner
import com.mobilepermission.app.utils.PermissionHelper

/**
 * Итог включения/отключения приложения.
 *
 * Отдельный тип от [PermissionActionResult]: здесь меняется не разрешение,
 * а состояние самого пакета.
 */
data class AppStateResult(
    val outcome: ActionOutcome,
    val title: String,
    val message: String,
    val details: String,
    /** Подтверждённое состояние: true — приложение включено. */
    val enabled: Boolean?
) {
    val succeeded: Boolean get() = outcome == ActionOutcome.SUCCESS
}

/**
 * Выполнение операций над разрешениями с независимой проверкой результата.
 *
 * Главное правило: **команда без проверки состояния — это не результат**.
 *
 * `pm grant`/`pm revoke` умеют завершаться с кодом 0 и при этом ничего
 * не делать: неизвестный пакет, targetSdk ниже 23, повторный отзыв — это
 * тихие no-op внутри платформы (AOSP PackageManagerServiceImpl). Поэтому
 * после команды состояние читается заново — из `dumpsys package`, который
 * не зависит от кэша PackageManager — и только тогда показывается успех.
 *
 * Вторая важная деталь: `pm grant`/`pm revoke` без `--user` работают
 * с пользователем 0. Если активен другой пользователь (рабочий профиль),
 * такая команда меняет не то состояние. Поэтому пользователь определяется
 * явно (`am get-current-user`) и передаётся в команду.
 */
object PermissionExecutor {

    /**
     * Последний известный активный пользователь.
     *
     * Нужен для ручных ADB-команд: `adb shell pm revoke …` тоже работает
     * с user 0, если не указать `--user`.
     */
    @Volatile
    var lastKnownUserId: Int? = null
        private set

    /**
     * Выполняет операцию и возвращает честный результат.
     *
     * @param grant true — выдать, false — отозвать
     */
    suspend fun perform(
        context: Context,
        packageName: String,
        permission: String,
        grant: Boolean,
        isRuntime: Boolean
    ): PermissionActionResult {
        val detail = describePermission(permission, isRuntime)
        return when (detail.kind) {
            PermissionKind.RUNTIME -> performRuntime(context, packageName, permission, grant)
            PermissionKind.APP_OP -> performAppOp(context, packageName, detail.appOp, grant)
            PermissionKind.BATTERY -> performBattery(context, packageName, grant)
            PermissionKind.SPECIAL_ACCESS,
            PermissionKind.MANIFEST,
            PermissionKind.NORMAL -> unsupported(detail.kind, grant)
        }
    }

    /**
     * Активный пользователь — числом.
     *
     * Публичного API для этого нет: `UserHandle.getIdentifier()` помечен
     * @SystemApi, поэтому приложение его не видит. Надёжный источник —
     * команда `am get-current-user`, которая печатает идентификатор
     * текущего пользователя (AOSP ActivityManagerShellCommand).
     */
    suspend fun activeUser(context: Context): Int? {
        val run = CommandRunner.run(context, CURRENT_USER_COMMAND)
        if (!run.ok) return null
        val user = PermissionStateParser.parseCurrentUser(run.output)
        if (user != null) lastKnownUserId = user
        return user
    }

    // ---------------------------------------------------------------- runtime

    private suspend fun performRuntime(
        context: Context,
        packageName: String,
        permission: String,
        grant: Boolean
    ): PermissionActionResult {
        val userRun = CommandRunner.run(context, CURRENT_USER_COMMAND)
        val userId = if (userRun.ok) {
            PermissionStateParser.parseCurrentUser(userRun.output)
        } else {
            null
        }

        if (userId == null) {
            // Без явного пользователя команда ушла бы в user 0 — это может быть
            // не тот пользователь, ради которого всё и делается. Лучше не делать
            // ничего, чем сделать не то и сообщить об успехе.
            return PermissionActionResult(
                outcome = if (userRun.ok) ActionOutcome.UNVERIFIED else ActionOutcome.FAILED,
                kind = PermissionKind.RUNTIME,
                state = PermissionState.UNKNOWN,
                title = if (userRun.ok) "Пользователь не определён" else "Ошибка",
                message = if (userRun.ok) {
                    "Операция не выполнена: не удалось определить активного пользователя. " +
                        "pm grant/revoke без --user работают с user 0 — это может быть не тот " +
                        "пользователь, поэтому команда не запускалась."
                } else {
                    "Не удалось определить активного пользователя — команда не запускалась."
                },
                details = "Команда: $CURRENT_USER_COMMAND\n${userRun.output}"
            )
        }
        lastKnownUserId = userId

        // Состояние до операции — чтобы отличить «изменилось» от «уже было так».
        val beforeDump = dumpPackage(context, packageName)
        val before = PermissionStateParser.parseRuntimeGrant(
            beforeDump, userId, permission, packageName
        ) ?: PermissionState.UNKNOWN

        val command = if (grant) {
            PermissionHelper.runtimeGrantCommand(packageName, permission, userId)
        } else {
            PermissionHelper.runtimeRevokeCommand(packageName, permission, userId)
        }
        val run = CommandRunner.run(context, command)

        // Состояние после операции — единственный источник истины.
        val afterDump = dumpPackage(context, packageName)
        val after = PermissionStateParser.parseRuntimeGrant(
            afterDump, userId, permission, packageName
        ) ?: PermissionState.UNKNOWN
        val verified = PermissionStateParser.parseRuntimeGrants(afterDump, userId, packageName)

        val decision = PermissionActionLogic.decide(grant, before, after, run.ok)

        return PermissionActionResult(
            outcome = decision.outcome,
            kind = PermissionKind.RUNTIME,
            state = after,
            title = titleFor(decision, grant),
            message = messageFor(decision, grant),
            details = buildDetails(
                command = command,
                source = run.source,
                commandOk = run.ok,
                output = run.output,
                userId = userId,
                before = before,
                after = after
            ),
            verifiedGrants = verified,
            userId = userId
        )
    }

    // ---------------------------------------------------------------- appops

    private suspend fun performAppOp(
        context: Context,
        packageName: String,
        op: String?,
        grant: Boolean
    ): PermissionActionResult {
        if (op == null) {
            return unsupported(PermissionKind.APP_OP, grant)
        }

        val userRun = CommandRunner.run(context, CURRENT_USER_COMMAND)
        val userId = if (userRun.ok) {
            PermissionStateParser.parseCurrentUser(userRun.output)
        } else {
            null
        }
        if (userId != null) lastKnownUserId = userId

        val before = readAppOpState(context, packageName, op, userId)
        val command = PermissionHelper.appOpCommand(packageName, op, grant, userId)
        val run = CommandRunner.run(context, command)
        val after = readAppOpState(context, packageName, op, userId)

        val decision = PermissionActionLogic.decide(grant, before, after, run.ok)

        return PermissionActionResult(
            outcome = decision.outcome,
            kind = PermissionKind.APP_OP,
            state = after,
            title = titleFor(decision, grant),
            message = messageFor(decision, grant),
            details = buildDetails(
                command = command,
                source = run.source,
                commandOk = run.ok,
                output = run.output,
                userId = userId,
                before = before,
                after = after
            ),
            userId = userId
        )
    }

    /** Режим AppOps как состояние: allow — выдано, ignore/error — запрещено. */
    private suspend fun readAppOpState(
        context: Context,
        packageName: String,
        op: String,
        userId: Int?
    ): PermissionState {
        val check = CommandRunner.run(
            context,
            PermissionHelper.appOpGetCommand(packageName, op, userId)
        )
        if (!check.ok) return PermissionState.UNKNOWN
        val mode = PermissionStateParser.parseAppOpMode(check.output, op) ?: return PermissionState.UNKNOWN
        return when (mode) {
            "allow" -> PermissionState.GRANTED
            "ignore", "error", "deny" -> PermissionState.DENIED
            else -> PermissionState.UNKNOWN
        }
    }

    // --------------------------------------------------------------- батарея

    private suspend fun performBattery(
        context: Context,
        packageName: String,
        grant: Boolean
    ): PermissionActionResult {
        val userRun = CommandRunner.run(context, CURRENT_USER_COMMAND)
        val userId = if (userRun.ok) {
            PermissionStateParser.parseCurrentUser(userRun.output)
        } else {
            null
        }
        if (userId != null) lastKnownUserId = userId

        val before = readBatteryState(context, packageName)
        val command = PermissionHelper.batteryCommand(packageName, grant)
        val run = CommandRunner.run(context, command)
        val after = readBatteryState(context, packageName)

        val decision = PermissionActionLogic.decide(grant, before, after, run.ok)

        return PermissionActionResult(
            outcome = decision.outcome,
            kind = PermissionKind.BATTERY,
            state = after,
            title = titleFor(decision, grant),
            message = messageFor(decision, grant),
            details = buildDetails(
                command = command,
                source = run.source,
                commandOk = run.ok,
                output = run.output,
                userId = userId,
                before = before,
                after = after
            ),
            userId = userId
        )
    }

    /** Есть ли пакет в белом списке оптимизации батареи. */
    private suspend fun readBatteryState(
        context: Context,
        packageName: String
    ): PermissionState {
        val check = CommandRunner.run(context, PermissionHelper.batteryListCommand())
        if (!check.ok) return PermissionState.UNKNOWN
        val listed = PermissionStateParser.containsPackage(check.output, packageName)
        return if (listed) PermissionState.GRANTED else PermissionState.DENIED
    }

    // ------------------------------------------------- состояние приложения

    /**
     * Включение и отключение приложения для активного пользователя.
     *
     * Здесь меняется не разрешение, а состояние пакета, поэтому у результата
     * свой тип. Проверка та же: код возврата не доказывает результат —
     * состояние читается из `dumpsys package` после команды.
     */
    suspend fun performAppEnabled(
        context: Context,
        packageName: String,
        enable: Boolean
    ): AppStateResult {
        val userRun = CommandRunner.run(context, CURRENT_USER_COMMAND)
        val userId = if (userRun.ok) {
            PermissionStateParser.parseCurrentUser(userRun.output)
        } else {
            null
        }
        if (userId == null) {
            return AppStateResult(
                outcome = if (userRun.ok) ActionOutcome.UNVERIFIED else ActionOutcome.FAILED,
                title = if (userRun.ok) "Пользователь не определён" else "Ошибка",
                message = "Операция не выполнена: активный пользователь неизвестен, " +
                    "а pm без --user работает с user 0.",
                details = "Команда: $CURRENT_USER_COMMAND\n${userRun.output}",
                enabled = null
            )
        }
        lastKnownUserId = userId

        val before = readEnabledState(context, packageName, userId)
        val command = if (enable) {
            PermissionHelper.enableAppCommand(packageName, userId)
        } else {
            PermissionHelper.disableAppCommand(packageName, userId)
        }
        val run = CommandRunner.run(context, command)
        val after = readEnabledState(context, packageName, userId)

        val decision = PermissionActionLogic.decide(enable, before, after, run.ok)
        return AppStateResult(
            outcome = decision.outcome,
            title = appStateTitle(decision, enable),
            message = appStateMessage(decision, enable),
            details = buildDetails(
                command = command,
                source = run.source,
                commandOk = run.ok,
                output = run.output,
                userId = userId,
                before = before,
                after = after
            ),
            enabled = when (after) {
                PermissionState.GRANTED -> true
                PermissionState.DENIED -> false
                PermissionState.UNKNOWN -> null
            }
        )
    }

    /** Состояние пакета по данным платформы: включено или отключено. */
    private suspend fun readEnabledState(
        context: Context,
        packageName: String,
        userId: Int
    ): PermissionState {
        val dump = dumpPackage(context, packageName)
        val state = PermissionStateParser.parseEnabledState(dump, userId, packageName)
            ?: return PermissionState.UNKNOWN
        return when (state) {
            // COMPONENT_ENABLED_STATE_ENABLED(0) и DEFAULT(4) — приложение работает.
            0, 4 -> PermissionState.GRANTED
            else -> PermissionState.DENIED
        }
    }

    private fun appStateTitle(decision: Decision, enable: Boolean): String = when (decision.outcome) {
        ActionOutcome.SUCCESS -> if (enable) "Приложение включено" else "Приложение отключено"
        ActionOutcome.NOT_CHANGED -> "Не изменено"
        ActionOutcome.FAILED -> "Ошибка"
        ActionOutcome.UNVERIFIED -> "Не удалось подтвердить"
        ActionOutcome.UNSUPPORTED -> "Недоступно"
    }

    private fun appStateMessage(decision: Decision, enable: Boolean): String = when (decision.reason) {
        ActionReason.APPLIED ->
            if (enable) "Платформа подтвердила: приложение включено."
            else "Платформа подтвердила: приложение отключено."
        ActionReason.ALREADY_IN_STATE ->
            if (enable) "Приложение уже было включено — команда ничего не меняла."
            else "Приложение уже было отключено — команда ничего не меняла."
        ActionReason.STATE_CONFIRMED ->
            "Состояние подтверждено платформой, но до операции оно было неизвестно."
        ActionReason.STILL_GRANTED ->
            "Отключение не сработало: приложение всё ещё включено."
        ActionReason.NOT_GRANTED ->
            "Включение не сработало: приложение всё ещё отключено."
        ActionReason.NOTHING_TO_REVOKE ->
            "Отключать было нечего: приложение и так отключено."
        ActionReason.COMMAND_FAILED ->
            "Команда завершилась ошибкой — причина в выводе команды ниже."
        ActionReason.STATE_UNKNOWN ->
            "Состояние приложения прочитать не удалось, поэтому результат не подтверждён."
        ActionReason.NOT_SUPPORTED ->
            "Операция недоступна."
    }

    // ----------------------------------------------------------------- общее

    private suspend fun dumpPackage(context: Context, packageName: String): String {
        val run = CommandRunner.run(context, "dumpsys package $packageName")
        return if (run.ok) run.output else ""
    }

    private fun unsupported(kind: PermissionKind, grant: Boolean): PermissionActionResult =
        PermissionActionResult(
            outcome = ActionOutcome.UNSUPPORTED,
            kind = kind,
            state = PermissionState.UNKNOWN,
            title = "Недоступно",
            message = if (grant) {
                "Это разрешение нельзя выдать командой — откройте настройки приложения."
            } else {
                "Это разрешение нельзя отозвать командой — откройте настройки приложения."
            },
            details = kind.title
        )

    private fun titleFor(decision: Decision, grant: Boolean): String = when (decision.outcome) {
        ActionOutcome.SUCCESS -> if (grant) "Выдано" else "Отозвано"
        ActionOutcome.NOT_CHANGED -> "Не изменено"
        ActionOutcome.FAILED -> "Ошибка"
        ActionOutcome.UNVERIFIED -> "Не удалось подтвердить"
        ActionOutcome.UNSUPPORTED -> "Недоступно"
    }

    private fun messageFor(decision: Decision, grant: Boolean): String = when (decision.reason) {
        ActionReason.APPLIED ->
            if (grant) "Платформа подтвердила: разрешение выдано."
            else "Платформа подтвердила: разрешение отозвано."
        ActionReason.ALREADY_IN_STATE ->
            if (grant) "Разрешение уже было выдано — команда ничего не меняла."
            else "Разрешение уже было отозвано — команда ничего не меняла."
        ActionReason.STATE_CONFIRMED ->
            "Состояние подтверждено платформой. До операции оно было неизвестно, " +
                "поэтому сказать, изменилось ли оно, нельзя."
        ActionReason.STILL_GRANTED ->
            "Отзыв не сработал: разрешение всё ещё выдано."
        ActionReason.NOT_GRANTED ->
            "Выдача не сработала: разрешение не выдано."
        ActionReason.NOTHING_TO_REVOKE ->
            "Отзывать было нечего: платформа и так считает разрешение невыданным."
        ActionReason.COMMAND_FAILED ->
            "Команда завершилась ошибкой — причина в выводе команды ниже."
        ActionReason.STATE_UNKNOWN ->
            "Состояние разрешения прочитать не удалось, поэтому результат не подтверждён."
        ActionReason.NOT_SUPPORTED ->
            "Для этого разрешения операция недоступна."
    }

    private fun buildDetails(
        command: String,
        source: String,
        commandOk: Boolean,
        output: String,
        userId: Int?,
        before: PermissionState,
        after: PermissionState
    ): String = buildString {
        appendLine("Команда: $command")
        appendLine("Источник привилегий: $source")
        appendLine("Команда выполнена: ${if (commandOk) "да" else "нет"}")
        if (userId != null) appendLine("Пользователь: $userId")
        appendLine("Состояние до операции: ${before.name}")
        appendLine("Состояние после операции: ${after.name}")
        if (output.isNotEmpty()) {
            appendLine("Вывод команды:")
            append(output)
        }
    }

    /** Команда, возвращающая идентификатор активного пользователя. */
    const val CURRENT_USER_COMMAND = "am get-current-user"
}
