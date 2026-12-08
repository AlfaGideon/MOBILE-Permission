package com.mobilepermission.app

import com.mobilepermission.app.data.InstalledApp
import com.mobilepermission.app.permission.ActionOutcome
import com.mobilepermission.app.permission.ActionReason
import com.mobilepermission.app.permission.PermissionActionLogic
import com.mobilepermission.app.permission.PermissionState
import com.mobilepermission.app.permission.PermissionStateParser
import com.mobilepermission.app.utils.PermissionHelper
import com.mobilepermission.app.utils.REQUESTED_PERMISSION_GRANTED_FLAG
import com.mobilepermission.app.utils.REQUESTED_PERMISSION_REQUIRED_FLAG
import com.mobilepermission.app.utils.isGrantedByFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Проверка честного результата операций над разрешениями.
 *
 * Основа — выводы аудита AOSP:
 *  - `pm grant/revoke` без `--user` работают с user 0, а активный пользователь
 *    определяется командой `am get-current-user`;
 *  - команда может завершиться с кодом 0 и ничего не изменить (тихие no-op
 *    в PackageManagerServiceImpl), поэтому успех подтверждается только
 *    повторным чтением состояния;
 *  - формат `dumpsys package` — секция `User N:` → `runtime permissions:` →
 *    `<permission>: granted=true|false, flags=[…]`.
 */
class PermissionActionTest {

    /**
     * Реальный фрагмент `dumpsys package com.example.app`.
     *
     * Формат взят из AOSP (services/core/java/com/android/server/pm/Settings.java):
     * секция `User N:` → `runtime permissions:` → `<permission>: granted=…`.
     * Два пользователя — чтобы было видно, что секции не смешиваются.
     */
    private val dump = """
        Packages:
          Package [com.example.app] (a1b2c3):
            userId=10123
            pkg=Package{1a2b3c com.example.app}
            codePath=/data/app/~~xyz==/com.example.app-1
            versionName=1.0
            requested permissions:
              android.permission.CAMERA
              android.permission.RECORD_AUDIO
              android.permission.INTERNET
            install permissions:
              android.permission.INTERNET: granted=true, flags=[ GRANTED ]
            User 0: ceDataInode=111 deDataInode=222 installed=true hidden=false suspended=false distractionFlags=0 stopped=false notLaunched=false enabled=0 instant=false virtual=false quarantined=false
              installReason=0
              dataDir=/data/user/0/com.example.app
              gids=3003
              runtime permissions:
                android.permission.CAMERA: granted=true, flags=[ GRANTED ]
                android.permission.RECORD_AUDIO: granted=false, flags=[ REVOKED ]
            User 10: ceDataInode=333 deDataInode=444 installed=true hidden=false suspended=false distractionFlags=0 stopped=false notLaunched=false enabled=2 instant=false virtual=false quarantined=false
              installReason=0
              dataDir=/data/user/10/com.example.app
              gids=3003
              runtime permissions:
                android.permission.CAMERA: granted=false, flags=[ REVOKED ]
                android.permission.RECORD_AUDIO: granted=true, flags=[ GRANTED ]
    """.trimIndent()

    /** Имя пакета, к которому относится дамп выше. */
    private val PACKAGE = "com.example.app"

    // ---------------------------------------------------------------- парсер

    @Test
    fun currentUserIsReadFromCommandOutput() {
        assertEquals(0, PermissionStateParser.parseCurrentUser("0") ?: -1)
        assertEquals(10, PermissionStateParser.parseCurrentUser("10\n") ?: -1)
        assertEquals(11, PermissionStateParser.parseCurrentUser("  11  \n") ?: -1)
    }

    @Test
    fun currentUserIsNotGuessedFromUnexpectedOutput() {
        assertNull(PermissionStateParser.parseCurrentUser("Error: Current user not set"))
        assertNull(PermissionStateParser.parseCurrentUser(""))
    }

    @Test
    fun runtimeGrantsAreReadForTheRequestedUserOnly() {
        val forUser0 = PermissionStateParser.parseRuntimeGrants(dump, 0, PACKAGE)
        assertEquals(true, forUser0["android.permission.CAMERA"] ?: false)
        assertEquals(false, forUser0["android.permission.RECORD_AUDIO"] ?: true)

        val forUser10 = PermissionStateParser.parseRuntimeGrants(dump, 10, PACKAGE)
        assertEquals(false, forUser10["android.permission.CAMERA"] ?: true)
        assertEquals(true, forUser10["android.permission.RECORD_AUDIO"] ?: false)
    }

    @Test
    fun installPermissionsAreNotMistakenForRuntimeOnes() {
        // android.permission.INTERNET есть в секции install permissions —
        // в runtime-разрешения он попасть не должен.
        val grants = PermissionStateParser.parseRuntimeGrants(dump, 0, PACKAGE)
        assertFalse(grants.containsKey("android.permission.INTERNET"))
    }

    @Test
    fun singlePermissionStateIsReadForTheGivenUser() {
        assertEquals(
            PermissionState.GRANTED,
            PermissionStateParser.parseRuntimeGrant(dump, 0, "android.permission.CAMERA", PACKAGE)
        )
        assertEquals(
            PermissionState.DENIED,
            PermissionStateParser.parseRuntimeGrant(dump, 0, "android.permission.RECORD_AUDIO", PACKAGE)
        )
        assertEquals(
            PermissionState.DENIED,
            PermissionStateParser.parseRuntimeGrant(dump, 10, "android.permission.CAMERA", PACKAGE)
        )
    }

    @Test
    fun unknownUserOrPermissionGivesNoState() {
        assertNull(
            PermissionStateParser.parseRuntimeGrant(dump, 11, "android.permission.CAMERA", PACKAGE)
        )
        assertNull(
            PermissionStateParser.parseRuntimeGrant(dump, 0, "android.permission.CAMERA_X", PACKAGE)
        )
        assertNull(
            PermissionStateParser.parseRuntimeGrant("", 0, "android.permission.CAMERA", PACKAGE)
        )
    }

    @Test
    fun enabledStateIsReadFromUserSection() {
        assertEquals(0, PermissionStateParser.parseEnabledState(dump, 0, PACKAGE) ?: -1)
        assertEquals(2, PermissionStateParser.parseEnabledState(dump, 10, PACKAGE) ?: -1)
        assertNull(PermissionStateParser.parseEnabledState(dump, 11, PACKAGE))
    }

    @Test
    fun appOpModeIsReadFromBothFormats() {
        assertEquals("ignore", PermissionStateParser.parseAppOpMode("  CAMERA: ignore", "CAMERA"))
        assertEquals("allow", PermissionStateParser.parseAppOpMode("  CAMERA: mode=allow", "CAMERA"))
        assertEquals("ignore", PermissionStateParser.parseAppOpMode("  CAMERA: ignore; time=+1d", "CAMERA"))
        assertEquals("allow", PermissionStateParser.parseAppOpMode("  Op mode: allow", "CAMERA"))
        assertNull(PermissionStateParser.parseAppOpMode("  RECORD_AUDIO: ignore", "CAMERA"))
    }

    @Test
    fun whitelistIsSearchedByWholePackageName() {
        assertTrue(PermissionStateParser.containsPackage("  com.example.app\n", "com.example.app"))
        assertTrue(PermissionStateParser.containsPackage("  com.example.app,10123\n", "com.example.app"))
        assertFalse(PermissionStateParser.containsPackage("  com.example.application\n", "com.example.app"))
    }

    /**
     * Дамп пакета из общего uid: секция «Shared users» печатается платформой
     * ПОСЛЕ блока пакета и содержит разрешения всех пакетов этого uid.
     */
    private val dumpWithSharedUsers = """
        Packages:
          Package [com.example.app] (a1b2c3):
            userId=10123
            User 0: ceDataInode=111 deDataInode=222 installed=true hidden=false suspended=false distractionFlags=0 stopped=false notLaunched=false enabled=0 instant=false virtual=false quarantined=false
              runtime permissions:
                android.permission.CAMERA: granted=true, flags=[ GRANTED ]
        Shared users:
          suid=10123,com.android.phone:
            userId=10123
            User 0:
              gids=3003
              runtime permissions:
                android.permission.CAMERA: granted=false, flags=[ REVOKED ]
                android.permission.READ_SMS: granted=true, flags=[ GRANTED ]
    """.trimIndent()

    @Test
    fun sharedUserSectionDoesNotOverridePackageState() {
        // В общем uid у другого пакета CAMERA отозвана — состояние нашего
        // пакета от этого меняться не должно.
        val grants = PermissionStateParser.parseRuntimeGrants(
            dumpWithSharedUsers, 0, PACKAGE
        )
        assertEquals(true, grants["android.permission.CAMERA"] ?: false)
        assertFalse(grants.containsKey("android.permission.READ_SMS"))
    }

    @Test
    fun stateOfAnotherPackageIsNotUsed() {
        assertTrue(
            PermissionStateParser.parseRuntimeGrants(dump, 0, "com.other.app").isEmpty()
        )
    }

    @Test
    fun whitelistOutputIsParsed() {
        val parsed = PermissionStateParser.parseWhitelistedPackages(
            "Whitelisted packages:\n  com.example.app\n  com.other.app,10123\n"
        )
        assertTrue(parsed.contains("com.example.app"))
        assertTrue(parsed.contains("com.other.app"))
        assertEquals(2, parsed.size)
    }

    // ------------------------------------------------------- решение по итогу

    @Test
    fun commandFailureIsNeverSuccess() {
        val decision = PermissionActionLogic.decide(
            grant = true,
            before = PermissionState.DENIED,
            after = PermissionState.GRANTED,
            commandOk = false
        )
        assertEquals(ActionOutcome.FAILED, decision.outcome)
        assertEquals(ActionReason.COMMAND_FAILED, decision.reason)
        assertFalse(decision.changed)
    }

    @Test
    fun unverifiedStateIsNeverSuccess() {
        val decision = PermissionActionLogic.decide(
            grant = true,
            before = PermissionState.DENIED,
            after = PermissionState.UNKNOWN,
            commandOk = true
        )
        assertEquals(ActionOutcome.UNVERIFIED, decision.outcome)
        assertEquals(ActionReason.STATE_UNKNOWN, decision.reason)
    }

    @Test
    fun confirmedGrantIsSuccess() {
        val decision = PermissionActionLogic.decide(
            grant = true,
            before = PermissionState.DENIED,
            after = PermissionState.GRANTED,
            commandOk = true
        )
        assertEquals(ActionOutcome.SUCCESS, decision.outcome)
        assertEquals(ActionReason.APPLIED, decision.reason)
        assertTrue(decision.changed)
    }

    @Test
    fun grantOfAlreadyGrantedPermissionChangesNothing() {
        val decision = PermissionActionLogic.decide(
            grant = true,
            before = PermissionState.GRANTED,
            after = PermissionState.GRANTED,
            commandOk = true
        )
        assertEquals(ActionOutcome.SUCCESS, decision.outcome)
        assertEquals(ActionReason.ALREADY_IN_STATE, decision.reason)
        assertFalse(decision.changed)
    }

    @Test
    fun grantThatDidNotWorkIsNotSuccess() {
        val decision = PermissionActionLogic.decide(
            grant = true,
            before = PermissionState.DENIED,
            after = PermissionState.DENIED,
            commandOk = true
        )
        assertEquals(ActionOutcome.NOT_CHANGED, decision.outcome)
        assertEquals(ActionReason.NOT_GRANTED, decision.reason)
    }

    @Test
    fun confirmedRevokeIsSuccess() {
        val decision = PermissionActionLogic.decide(
            grant = false,
            before = PermissionState.GRANTED,
            after = PermissionState.DENIED,
            commandOk = true
        )
        assertEquals(ActionOutcome.SUCCESS, decision.outcome)
        assertEquals(ActionReason.APPLIED, decision.reason)
        assertTrue(decision.changed)
    }

    @Test
    fun revokeThatDidNotWorkIsNotSuccess() {
        val decision = PermissionActionLogic.decide(
            grant = false,
            before = PermissionState.GRANTED,
            after = PermissionState.GRANTED,
            commandOk = true
        )
        assertEquals(ActionOutcome.NOT_CHANGED, decision.outcome)
        assertEquals(ActionReason.STILL_GRANTED, decision.reason)
    }

    @Test
    fun revokeOfNotGrantedPermissionIsNotSuccess() {
        val decision = PermissionActionLogic.decide(
            grant = false,
            before = PermissionState.DENIED,
            after = PermissionState.DENIED,
            commandOk = true
        )
        assertEquals(ActionOutcome.NOT_CHANGED, decision.outcome)
        assertEquals(ActionReason.NOTHING_TO_REVOKE, decision.reason)
    }

    @Test
    fun confirmedStateWithoutKnownBeforeIsSuccessButNotChanged() {
        val decision = PermissionActionLogic.decide(
            grant = false,
            before = PermissionState.UNKNOWN,
            after = PermissionState.DENIED,
            commandOk = true
        )
        assertEquals(ActionOutcome.SUCCESS, decision.outcome)
        assertEquals(ActionReason.STATE_CONFIRMED, decision.reason)
        assertFalse(decision.changed)
    }

    // ------------------------------------------------------------- команды

    @Test
    fun runtimeCommandsCarryExplicitUser() {
        assertEquals(
            "pm grant --user 10 com.example.app android.permission.CAMERA",
            PermissionHelper.runtimeGrantCommand("com.example.app", "android.permission.CAMERA", 10)
        )
        assertEquals(
            "pm revoke --user 10 com.example.app android.permission.CAMERA",
            PermissionHelper.runtimeRevokeCommand("com.example.app", "android.permission.CAMERA", 10)
        )
    }

    @Test
    fun runtimeCommandsWithoutUserKeepPlainForm() {
        assertEquals(
            "pm grant com.example.app android.permission.CAMERA",
            PermissionHelper.runtimeGrantCommand("com.example.app", "android.permission.CAMERA")
        )
    }

    @Test
    fun appOpsCommandsCarryExplicitUser() {
        assertEquals(
            "appops set --user 10 com.example.app CAMERA ignore",
            PermissionHelper.appOpCommand("com.example.app", "CAMERA", grant = false, userId = 10)
        )
        assertEquals(
            "appops get --user 10 com.example.app CAMERA",
            PermissionHelper.appOpGetCommand("com.example.app", "CAMERA", 10)
        )
    }

    @Test
    fun adbCommandKeepsExplicitUser() {
        val text = PermissionHelper.adbCommandFor(
            "com.example.app",
            "android.permission.CAMERA",
            currentlyGranted = true,
            isRuntime = true,
            userId = 10
        )
        assertEquals("adb shell pm revoke --user 10 com.example.app android.permission.CAMERA", text)
    }

    @Test
    fun enableAndDisableUseGivenUser() {
        assertEquals(
            "pm disable-user --user 10 com.example.app",
            PermissionHelper.disableAppCommand("com.example.app", 10)
        )
        assertEquals(
            "pm enable --user 10 com.example.app",
            PermissionHelper.enableAppCommand("com.example.app", 10)
        )
    }

    // -------------------------------------------------------------- флаги

    @Test
    fun requiredFlagIsNotTreatedAsGranted() {
        // REQUESTED_PERMISSION_REQUIRED = 1 выставляется для каждого
        // запрошенного разрешения — по нему выдачу определить нельзя.
        assertFalse(isGrantedByFlags(REQUESTED_PERMISSION_REQUIRED_FLAG))
        assertFalse(isGrantedByFlags(0))
    }

    @Test
    fun grantedFlagIsRecognised() {
        // REQUESTED_PERMISSION_GRANTED = 1 shl 1 = 2
        assertTrue(isGrantedByFlags(REQUESTED_PERMISSION_GRANTED_FLAG))
        // REQUIRED | GRANTED
        assertTrue(isGrantedByFlags(REQUESTED_PERMISSION_REQUIRED_FLAG or REQUESTED_PERMISSION_GRANTED_FLAG))
    }

    // ------------------------------------------------------- модель состояния

    @Test
    fun verifiedGrantsReplaceScannedState() {
        val app = InstalledApp(
            packageName = "com.example.app",
            appName = "Example",
            icon = null,
            versionName = "1.0",
            permissions = listOf("android.permission.CAMERA", "android.permission.RECORD_AUDIO"),
            hasQueryAllPackages = false,
            isSystemApp = false,
            isEnabled = true,
            grantedPermissions = setOf("android.permission.CAMERA"),
            deniedPermissions = setOf("android.permission.RECORD_AUDIO")
        )
        val updated = app.withVerifiedGrants(
            mapOf(
                "android.permission.CAMERA" to false,
                "android.permission.RECORD_AUDIO" to true
            )
        )
        assertFalse(updated.isGranted("android.permission.CAMERA"))
        assertTrue(updated.isGranted("android.permission.RECORD_AUDIO"))
    }

    @Test
    fun emptyVerifiedMapKeepsState() {
        val app = InstalledApp(
            packageName = "com.example.app",
            appName = "Example",
            icon = null,
            versionName = "1.0",
            permissions = listOf("android.permission.CAMERA"),
            hasQueryAllPackages = false,
            isSystemApp = false,
            isEnabled = true,
            grantedPermissions = setOf("android.permission.CAMERA")
        )
        assertEquals(app, app.withVerifiedGrants(emptyMap()))
    }
}
