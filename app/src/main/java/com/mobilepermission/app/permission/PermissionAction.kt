package com.mobilepermission.app.permission

import com.mobilepermission.app.data.PermissionKind

/**
 * Фактическое состояние разрешения по данным платформы.
 *
 * Различать «выдано» и «не выдано» нужно не по коду возврата команды,
 * а по состоянию, которое платформа сообщает после операции.
 */
enum class PermissionState {
    /** Разрешение выдано. */
    GRANTED,

    /** Разрешение не выдано (или операция заблокирована). */
    DENIED,

    /** Состояние определить не удалось. */
    UNKNOWN
}

/** Итог операции над разрешением. */
enum class ActionOutcome {
    /** Состояние подтверждено платформой и соответствует намерению. */
    SUCCESS,

    /** Команда выполнена, но состояние не изменилось. */
    NOT_CHANGED,

    /** Команда завершилась ошибкой. */
    FAILED,

    /** Состояние не удалось подтвердить. */
    UNVERIFIED,

    /** Для этого типа разрешения операция недоступна. */
    UNSUPPORTED
}

/** Почему получился именно такой итог. */
enum class ActionReason {
    /** Операция выполнена, состояние изменилось и подтверждено. */
    APPLIED,

    /** Состояние уже было таким — команда ничего не меняла. */
    ALREADY_IN_STATE,

    /** Состояние подтверждено платформой, но до операции оно было неизвестно. */
    STATE_CONFIRMED,

    /** Отзыв не сработал: разрешение всё ещё выдано. */
    STILL_GRANTED,

    /** Выдача не сработала: разрешение не выдано. */
    NOT_GRANTED,

    /** Отзывать было нечего: платформа и так считает разрешение невыданным. */
    NOTHING_TO_REVOKE,

    /** Команда завершилась ошибкой. */
    COMMAND_FAILED,

    /** Состояние прочитать не удалось. */
    STATE_UNKNOWN,

    /** Операция для этого типа разрешения недоступна. */
    NOT_SUPPORTED
}

/** Решение по фактическому состоянию — чистая логика без Android API. */
data class Decision(
    val outcome: ActionOutcome,
    /** Изменилось ли состояние на самом деле (неизвестно → false). */
    val changed: Boolean,
    val reason: ActionReason
)

/** Итог операции, готовый для показа пользователю. */
data class PermissionActionResult(
    val outcome: ActionOutcome,
    val kind: PermissionKind,
    /** Состояние после операции; для runtime-разрешений это подтверждённое значение. */
    val state: PermissionState,
    val title: String,
    val message: String,
    val details: String,
    /**
     * Подтверждённые состояния runtime-разрешений пакета.
     *
     * Приходят из `dumpsys package` — источника истины, который не зависит
     * от кэша PackageManager. Нужны, чтобы галочка «выдано» исчезла сразу
     * после успешного отзыва: кэш PackageManager инвалидируется не сразу,
     * и повторное сканирование могло бы вернуть старое состояние.
     */
    val verifiedGrants: Map<String, Boolean> = emptyMap(),
    /** Пользователь, для которого выполнялась операция. */
    val userId: Int? = null
) {
    /** Удалось ли подтвердить, что состояние соответствует намерению. */
    val succeeded: Boolean get() = outcome == ActionOutcome.SUCCESS

    /**
     * Подтверждённое состояние выдачи — применяется к списку разрешений.
     *
     * Для AppOps и батареи null: там блокируется операция, а не разрешение,
     * поэтому «выдано/не выдано» менять нельзя.
     */
    val confirmedGranted: Boolean?
        get() = if (kind == PermissionKind.RUNTIME && state != PermissionState.UNKNOWN) {
            state == PermissionState.GRANTED
        } else {
            null
        }
}

/**
 * Решение о том, чем закончилась операция.
 *
 * Главное правило: **успех возможен только при подтверждённом состоянии**.
 * Код возврата 0 сам по себе ничего не доказывает — платформа может
 * принять команду и при этом не изменить состояние разрешения.
 */
object PermissionActionLogic {

    /**
     * @param before состояние до операции (UNKNOWN, если прочитать не удалось)
     * @param after  состояние после операции, прочитанное из платформы
     * @param commandOk завершилась ли команда без ошибки
     */
    fun decide(
        grant: Boolean,
        before: PermissionState,
        after: PermissionState,
        commandOk: Boolean
    ): Decision {
        // Команда упала — платформа объяснит почему в выводе команды.
        // Это первичная причина, даже если состояние потом прочитать не удалось.
        if (!commandOk) {
            return Decision(ActionOutcome.FAILED, false, ActionReason.COMMAND_FAILED)
        }
        // Состояние прочитать не удалось — подтвердить результат нечем.
        if (after == PermissionState.UNKNOWN) {
            return Decision(ActionOutcome.UNVERIFIED, false, ActionReason.STATE_UNKNOWN)
        }
        return if (grant) {
            if (after == PermissionState.GRANTED) {
                when (before) {
                    PermissionState.GRANTED ->
                        Decision(ActionOutcome.SUCCESS, false, ActionReason.ALREADY_IN_STATE)
                    PermissionState.DENIED ->
                        Decision(ActionOutcome.SUCCESS, true, ActionReason.APPLIED)
                    else ->
                        Decision(ActionOutcome.SUCCESS, false, ActionReason.STATE_CONFIRMED)
                }
            } else {
                Decision(ActionOutcome.NOT_CHANGED, false, ActionReason.NOT_GRANTED)
            }
        } else {
            when {
                after == PermissionState.GRANTED ->
                    Decision(ActionOutcome.NOT_CHANGED, false, ActionReason.STILL_GRANTED)
                before == PermissionState.DENIED ->
                    Decision(ActionOutcome.NOT_CHANGED, false, ActionReason.NOTHING_TO_REVOKE)
                before == PermissionState.GRANTED ->
                    Decision(ActionOutcome.SUCCESS, true, ActionReason.APPLIED)
                else ->
                    Decision(ActionOutcome.SUCCESS, false, ActionReason.STATE_CONFIRMED)
            }
        }
    }
}

/**
 * Разбор системного вывода — чистые функции, их можно покрыть тестами.
 *
 * Формат `dumpsys package <pkg>` (AOSP services/core/.../pm/Settings.java):
 *
 * ```
 *   User 0: ceDataInode=… installed=true …
 *       gids=3003
 *       runtime permissions:
 *         android.permission.CAMERA: granted=true, flags=[ GRANTED ]
 *   User 10: ceDataInode=… installed=true …
 *       runtime permissions:
 *         android.permission.CAMERA: granted=false, flags=[ REVOKED ]
 * ```
 *
 * Секции пользователей идут подряд, поэтому состояние нужно искать
 * в секции нужного `User N` — иначе ответом станет состояние другого
 * пользователя (например, рабочего профиля).
 */
object PermissionStateParser {

    /** Заголовок секции пользователя: «  User 0: ceDataInode=…». */
    private val USER_HEADER = Regex("^\\s*User\\s+(\\d+):")

    /** Заголовок секции: «runtime permissions:», «install permissions:». */
    private val SECTION_HEADER = Regex("^\\s*([A-Za-z][A-Za-z ]*?)\\s*:\\s*$")

    /** Строка разрешения: «android.permission.CAMERA: granted=true, flags=[ … ]». */
    private val PERMISSION_LINE = Regex("^\\s*([\\w.]+):\\s*granted=(true|false)")

    /** Поле состояния в строке пользователя: «… notLaunched=false enabled=0 …». */
    private val ENABLED_FIELD = Regex("\\senabled=(\\d+)")

    /** Заголовок блока пакета: «  Package [com.example.app] (a1b2c3):». */
    private val PACKAGE_HEADER = Regex("^\\s*Package \\[([^\\]]+)\\]")

    /** Заголовок секции общих uid: «Shared users:». */
    private val SHARED_USERS_HEADER = Regex("^\\s*Shared users:")

    /**
     * Блок конкретного пакета в выводе `dumpsys package`.
     *
     * В дампе рядом есть секция «Shared users» — разрешения **всех** пакетов
     * общего uid. Она печатается после блоков пакетов, поэтому без явного
     * ограничения состояние нужного разрешения перемешалось бы с чужим.
     *
     * Пустой результат — блок не найден: данных о состоянии нет.
     */
    private fun packageBlock(dump: String, packageName: String?): List<String> {
        val lines = dump.lines()
        var start = -1
        for ((index, line) in lines.withIndex()) {
            val match = PACKAGE_HEADER.find(line) ?: continue
            if (packageName == null || match.groupValues[1] == packageName) {
                start = index
                break
            }
        }
        if (start < 0) return emptyList()

        var end = lines.size
        for (index in start + 1 until lines.size) {
            val line = lines[index]
            if (PACKAGE_HEADER.containsMatchIn(line) ||
                SHARED_USERS_HEADER.containsMatchIn(line)
            ) {
                end = index
                break
            }
        }
        return lines.subList(start, end)
    }

    /**
     * Идентификатор активного пользователя из вывода `am get-current-user`.
     *
     * Команда печатает одно число — идентификатор текущего пользователя.
     */
    fun parseCurrentUser(output: String): Int? {
        for (raw in output.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val value = line.toIntOrNull() ?: continue
            if (value >= 0) return value
        }
        return null
    }

    /**
     * Состояния всех runtime-разрешений конкретного пользователя.
     *
     * Берётся именно секция `User N` — состояния других пользователей
     * (например, рабочего профиля) игнорируются.
     */
    fun parseRuntimeGrants(
        dump: String,
        userId: Int,
        packageName: String? = null
    ): Map<String, Boolean> {
        val result = mutableMapOf<String, Boolean>()
        var currentUser: Int? = null
        var inRuntimeSection = false

        for (raw in packageBlock(dump, packageName)) {
            val user = USER_HEADER.find(raw)
            if (user != null) {
                currentUser = user.groupValues[1].toIntOrNull()
                inRuntimeSection = false
                continue
            }
            if (currentUser != userId) continue

            val section = SECTION_HEADER.find(raw)
            if (section != null) {
                inRuntimeSection = section.groupValues[1].trim()
                    .equals("runtime permissions", ignoreCase = true)
                continue
            }
            if (!inRuntimeSection) continue

            val line = PERMISSION_LINE.find(raw) ?: continue
            result[line.groupValues[1]] = line.groupValues[2] == "true"
        }
        return result
    }

    /**
     * Состояние конкретного runtime-разрешения у конкретного пользователя.
     *
     * null — разрешение в дампе не найдено (нет секции пользователя,
     * разрешение не запрашивалось или дамп не прочитан).
     */
    fun parseRuntimeGrant(
        dump: String,
        userId: Int,
        permission: String,
        packageName: String? = null
    ): PermissionState? {
        val value = parseRuntimeGrants(dump, userId, packageName)[permission] ?: return null
        return if (value) PermissionState.GRANTED else PermissionState.DENIED
    }

    /**
     * Состояние «включено/отключено» приложения у конкретного пользователя.
     *
     * В строке секции `User N:` платформа печатает `enabled=<int>`:
     * 0 — включено, 1 — отключено, 2 — отключено для пользователя,
     * 4 — состояние по умолчанию (то есть включено).
     *
     * null — секции пользователя в дампе нет.
     */
    fun parseEnabledState(
        dump: String,
        userId: Int,
        packageName: String? = null
    ): Int? {
        for (raw in packageBlock(dump, packageName)) {
            val user = USER_HEADER.find(raw) ?: continue
            if (user.groupValues[1].toIntOrNull() != userId) continue
            val match = ENABLED_FIELD.find(raw) ?: return null
            return match.groupValues[1].toIntOrNull()
        }
        return null
    }

    /**
     * Достаёт режим операции AppOps из вывода `appops get` или `dumpsys appops`.
     *
     * Поддерживаются форматы: `CAMERA: ignore`, `CAMERA: mode=ignore`
     * и сводный `Op mode: ignore`.
     */
    fun parseAppOpMode(output: String, op: String): String? {
        val byOp = Regex(
            "(?im)^\\s*" + Regex.escape(op) + "\\s*:\\s*(?:mode=)?([a-z_]+)"
        ).find(output)
        if (byOp != null) return byOp.groupValues[1].lowercase()

        val byMode = Regex(
            "(?im)^\\s*(?:op|uid|package)\\s+mode\\s*:\\s*([a-z_]+)"
        ).find(output)
        return byMode?.groupValues?.get(1)?.lowercase()
    }

    /** Разбирает список пакетов из вывода `cmd deviceidle whitelist`. */
    fun parseWhitelistedPackages(output: String): Set<String> {
        val result = mutableSetOf<String>()
        for (raw in output.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            // Формат: «com.example.app» или «com.example.app,10123».
            val name = line.substringBefore(',').trim()
            if (name.isNotEmpty() && !name.contains(' ')) result.add(name)
        }
        return result
    }

    /**
     * Есть ли пакет в выводе списка — грубая, но устойчивая к формату проверка.
     */
    fun containsPackage(output: String, packageName: String): Boolean {
        val pattern = Regex("(?<![\\w.])" + Regex.escape(packageName) + "(?![\\w.])")
        return pattern.containsMatchIn(output)
    }
}
