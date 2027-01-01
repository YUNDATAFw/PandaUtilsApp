@file:OptIn(ExperimentalRootAdminApi::class)

package cn.panda.utils.library.rootadmin.root

import cn.panda.utils.library.rootadmin.core.RootAdminErrorCode
import cn.panda.utils.library.rootadmin.core.RootAdminResult
import cn.panda.utils.library.rootadmin.root.internal.Base64Codec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private class RecordingExecutor(
    private val responder: (String) -> RootCommandResult = { RootCommandResult(it, exitCode = 0) }
) : RootCommandExecutor {
    val commands = mutableListOf<String>()
    override fun execute(command: String, timeoutMs: Long): RootCommandResult {
        commands.add(command)
        return responder(command)
    }
}

private fun ok(stdout: String = "", stderr: String = "", exitCode: Int = 0) =
    RootCommandResult("", exitCode = exitCode, stdout = stdout, stderr = stderr)

private fun <T> RootAdminResult<T>.value(): T = when (this) {
    is RootAdminResult.Success -> value
    is RootAdminResult.Failure -> throw AssertionError("期望成功但失败：[$code] $message ($detail)")
}

private fun RootAdminResult<*>.failure(): RootAdminResult.Failure = when (this) {
    is RootAdminResult.Failure -> this
    is RootAdminResult.Success -> throw AssertionError("期望失败但成功：$value")
}

class RootFileManagerTest {

    @Test
    fun statListExistsParseOutputs() {
        val executor = RecordingExecutor { command ->
            when {
                command.startsWith("test -e") -> ok(exitCode = 0)
                command.startsWith("test -d") -> ok(exitCode = 1)
                command.startsWith("stat ") -> ok("42|644|0|0|regular file\n")
                command.startsWith("ls ") -> ok("a\nb c\n")
                else -> ok()
            }
        }
        val files = RootFileManager(executor)
        assertTrue(files.exists("/system/build.prop").value())
        assertFalse(files.isDirectory("/system/build.prop").value())
        val stat = files.stat("/system/build.prop").value()
        assertEquals(42L, stat.size)
        assertEquals("644", stat.mode)
        assertTrue(stat.isFile)
        assertEquals(listOf("a", "b c"), files.list("/system").value())
    }

    @Test
    fun readTextDecodesBase64AndRespectsMaxBytes() {
        val executor = RecordingExecutor { command ->
            when (command) {
                "base64 '/data/local/tmp/a.txt'" ->
                    ok(Base64Codec.encode("hello 世界".toByteArray()))
                else -> ok()
            }
        }
        val files = RootFileManager(executor)
        assertEquals("hello 世界", files.readText("/data/local/tmp/a.txt").value())
        val tooLarge = files.readText("/data/local/tmp/a.txt", maxBytes = 4).failure()
        assertEquals(RootAdminErrorCode.PAYLOAD_TOO_LARGE, tooLarge.code)
    }

    @Test
    fun writeTextRunsAtomicReplacePipeline() {
        val executor = RecordingExecutor()
        val files = RootFileManager(executor)
        val data = "panda-root-admin".toByteArray()
        files.writeBytes(
            "/data/local/tmp/dir/file.txt",
            data,
            createParents = true,
            mode = "600",
            owner = "root:system"
        ).value()
        assertTrue(executor.commands[0].startsWith("mkdir -p '/data/local/tmp/dir'"))
        assertTrue(executor.commands[1].startsWith(": > '/data/local/tmp/dir/file.txt.panda_tmp_"))
        assertTrue(executor.commands[2].startsWith("printf '%s' '"))
        assertTrue(executor.commands[2].contains("| base64 -d >> "))
        assertTrue(executor.commands[3].startsWith("chmod '600' '/data/local/tmp/dir/file.txt.panda_tmp_"))
        assertTrue(executor.commands[4].startsWith("chown 'root:system' '/data/local/tmp/dir/file.txt.panda_tmp_"))
        assertTrue(executor.commands[5].startsWith("mv -f '/data/local/tmp/dir/file.txt.panda_tmp_"))
        assertTrue(executor.commands[5].endsWith("'/data/local/tmp/dir/file.txt'"))
    }

    @Test
    fun writeBytesEmptyDataOnlyCreatesTempAndMoves() {
        val executor = RecordingExecutor()
        val files = RootFileManager(executor)
        files.writeBytes("/data/local/tmp/empty", ByteArray(0), createParents = false).value()
        assertEquals(2, executor.commands.size)
        assertTrue(executor.commands[0].startsWith(": > '/data/local/tmp/empty.panda_tmp_"))
        assertTrue(executor.commands[1].startsWith("mv -f '/data/local/tmp/empty.panda_tmp_"))
    }

    @Test
    fun failedAppendCleansUpTempFile() {
        var appendSeen = false
        val executor = RecordingExecutor { command ->
            if (command.startsWith("printf '%s'")) {
                appendSeen = true
                ok(stderr = "disk full", exitCode = 1)
            } else {
                ok()
            }
        }
        val files = RootFileManager(executor)
        val failure = files.writeText("/data/local/tmp/x", "abc").failure()
        assertEquals(RootAdminErrorCode.COMMAND_FAILED, failure.code)
        assertTrue(appendSeen)
        assertTrue(executor.commands.last().startsWith("rm -f '/data/local/tmp/x.panda_tmp_"))
    }

    @Test
    fun copyMoveDeleteMkdirChmodChownBuildExpectedCommands() {
        val executor = RecordingExecutor { command ->
            if (command.startsWith("test -e")) ok(exitCode = 1) else ok()
        }
        val files = RootFileManager(executor)
        files.copy("/a/b", "/c/d", recursive = true, overwrite = false).value()
        assertTrue(executor.commands[0].startsWith("test -e '/c/d'"))
        assertTrue(executor.commands[1] == "mkdir -p '/c'")
        assertEquals("cp -R '/a/b' '/c/d'", executor.commands[2])

        executor.commands.clear()
        files.move("/a/b", "/c/d").value()
        assertEquals("mkdir -p '/c'", executor.commands[0])
        assertEquals("mv -f '/a/b' '/c/d'", executor.commands[1])

        executor.commands.clear()
        files.delete("/a/b").value()
        assertEquals("rm -f '/a/b'", executor.commands[0])
        files.delete("/a/b", recursive = true).value()
        assertEquals("rm -rf '/a/b'", executor.commands[1])

        executor.commands.clear()
        files.mkdirs("/a/b", mode = "755").value()
        assertEquals("mkdir -p '/a/b'", executor.commands[0])
        assertEquals("chmod '755' '/a/b'", executor.commands[1])

        executor.commands.clear()
        files.chmod("/a/b", "644", recursive = true).value()
        assertEquals("chmod -R '644' '/a/b'", executor.commands[0])

        executor.commands.clear()
        files.chown("/a/b", "root:root", recursive = true).value()
        assertEquals("chown -R 'root:root' '/a/b'", executor.commands[0])
    }

    @Test
    fun sha256ParsesDigest() {
        val digest = "0123456789abcdef".repeat(4)
        val executor = RecordingExecutor { ok("$digest  /system/build.prop\n") }
        assertEquals(digest, RootFileManager(executor).sha256("/system/build.prop").value())
    }

    @Test
    fun rejectsRelativePathsAndRootDeletion() {
        val executor = RecordingExecutor()
        val files = RootFileManager(executor)
        assertEquals(RootAdminErrorCode.INVALID_ARGUMENT, files.stat("relative").failure().code)
        assertEquals(RootAdminErrorCode.INVALID_ARGUMENT, files.delete("/").failure().code)
        assertEquals(RootAdminErrorCode.INVALID_ARGUMENT, files.writeText("/", "x").failure().code)
        assertEquals(RootAdminErrorCode.INVALID_ARGUMENT, files.writeText("/a", "x", mode = "999").failure().code)
        assertEquals(RootAdminErrorCode.INVALID_ARGUMENT, files.chown("/a", "bad owner").failure().code)
        assertTrue(executor.commands.isEmpty())
    }

    @Test
    fun mapsTimeoutAndUnavailableErrors() {
        val timeoutExecutor = RecordingExecutor {
            RootCommandResult("", exitCode = -1, timedOut = true)
        }
        assertEquals(
            RootAdminErrorCode.TIMEOUT,
            RootFileManager(timeoutExecutor).list("/system").failure().code
        )
        val missingExecutor = RecordingExecutor {
            RootCommandResult("", exitCode = -1, error = "Cannot run program \"su\": No such file or directory")
        }
        assertEquals(
            RootAdminErrorCode.ROOT_UNAVAILABLE,
            RootFileManager(missingExecutor).list("/system").failure().code
        )
    }

    @Test
    fun copyWithoutOverwriteFailsWhenTargetExists() {
        val executor = RecordingExecutor { ok(exitCode = 0) }
        val files = RootFileManager(executor)
        val failure = files.copy("/a", "/b", overwrite = false).failure()
        assertEquals(RootAdminErrorCode.COMMAND_FAILED, failure.code)
        assertTrue(failure.message.contains("目标已存在"))
    }
}

class RootAppManagerTest {

    @Test
    fun installApkAndUninstallBuildExpectedCommands() {
        val executor = RecordingExecutor { ok("Success\n") }
        val apps = RootAppManager(executor)
        apps.installApk("/data/local/tmp/a.apk", reinstall = true, grantPermissions = true, downgrade = true).value()
        assertEquals("pm install -r -g -d '/data/local/tmp/a.apk'", executor.commands.last())

        apps.uninstall("com.example.app", keepData = true, userId = 10).value()
        assertEquals("pm uninstall -k --user 10 'com.example.app'", executor.commands.last())

        apps.clearData("com.example.app").value()
        assertEquals("pm clear 'com.example.app'", executor.commands.last())
    }

    @Test
    fun installRequiresSuccessWord() {
        val executor = RecordingExecutor { ok("Failure [INSTALL_FAILED]\n") }
        val failure = RootAppManager(executor).installApk("/data/local/tmp/a.apk").failure()
        assertEquals(RootAdminErrorCode.COMMAND_FAILED, failure.code)
        assertTrue(failure.detail!!.contains("Failure"))
    }

    @Test
    fun enableDisableForceStopPermissionCommands() {
        val executor = RecordingExecutor { ok() }
        val apps = RootAppManager(executor)
        apps.setEnabled("com.example.app", enabled = false, userId = 0).value()
        assertEquals("pm disable-user --user 0 'com.example.app'", executor.commands.last())
        apps.setEnabled("com.example.app", enabled = true).value()
        assertEquals("pm enable 'com.example.app'", executor.commands.last())
        apps.forceStop("com.example.app").value()
        assertEquals("am force-stop 'com.example.app'", executor.commands.last())
        apps.grantPermission("com.example.app", "android.permission.CAMERA", userId = 0).value()
        assertEquals("pm grant --user 0 'com.example.app' 'android.permission.CAMERA'", executor.commands.last())
        apps.revokePermission("com.example.app", "android.permission.CAMERA").value()
        assertEquals("pm revoke 'com.example.app' 'android.permission.CAMERA'", executor.commands.last())
    }

    @Test
    fun appOpsSetAndGet() {
        val executor = RecordingExecutor { command ->
            if (command.startsWith("cmd appops get")) {
                ok("android:coarse_location: ignore; time=+1s\n")
            } else {
                ok()
            }
        }
        val apps = RootAppManager(executor)
        assertEquals("ignore", apps.getAppOp("com.example.app", "android:coarse_location").value())
        apps.setAppOp("com.example.app", "android:coarse_location", RootAppOpMode.FOREGROUND).value()
        assertEquals(
            "cmd appops set 'com.example.app' 'android:coarse_location' foreground",
            executor.commands.last()
        )
    }

    @Test
    fun packagePathInstalledAndListPackages() {
        val executor = RecordingExecutor { command ->
            when {
                command.startsWith("pm path 'com.installed'") ->
                    ok("package:/data/app/com.installed/base.apk\n")
                command.startsWith("pm path") -> ok("")
                command == "pm list packages -s" -> ok("package:android\npackage:com.android.settings\n")
                command == "pm list packages -3" -> ok("package:com.example.one\n")
                else -> ok()
            }
        }
        val apps = RootAppManager(executor)
        assertEquals("/data/app/com.installed/base.apk", apps.getPackagePath("com.installed").value())
        assertTrue(apps.isInstalled("com.installed").value())
        assertFalse(apps.isInstalled("com.missing").value())
        assertEquals(RootAdminErrorCode.NOT_FOUND, apps.getPackagePath("com.missing").failure().code)
        assertEquals(listOf("android", "com.android.settings"), apps.listPackages(onlySystem = true).value())
        assertEquals(listOf("com.example.one"), apps.listPackages(onlyThirdParty = true).value())
        assertEquals(
            RootAdminErrorCode.INVALID_ARGUMENT,
            apps.listPackages(onlySystem = true, onlyThirdParty = true).failure().code
        )
    }

    @Test
    fun listUsersAndSetComponentEnabled() {
        val executor = RecordingExecutor { command ->
            if (command == "pm list users") {
                ok("Users:\n\tUserInfo{0:Owner:c13}\n")
            } else {
                ok()
            }
        }
        val apps = RootAppManager(executor)
        val users = apps.listUsers().value()
        assertEquals(1, users.size)
        assertEquals("Owner", users[0].name)
        apps.setComponentEnabled("com.example.app", "com.example.app.MainActivity", enabled = false).value()
        assertEquals("pm disable 'com.example.app/com.example.app.MainActivity'", executor.commands.last())
        apps.setComponentEnabled("com.example.app", "com.example.app.MainActivity", enabled = true).value()
        assertEquals("pm enable 'com.example.app/com.example.app.MainActivity'", executor.commands.last())
    }

    @Test
    fun invalidPackageUserAndArgsAreRejected() {
        val executor = RecordingExecutor()
        val apps = RootAppManager(executor)
        assertEquals(RootAdminErrorCode.INVALID_ARGUMENT, apps.forceStop("bad pkg").failure().code)
        assertEquals(RootAdminErrorCode.INVALID_ARGUMENT, apps.uninstall("com.a", userId = -1).failure().code)
        assertEquals(RootAdminErrorCode.INVALID_ARGUMENT, apps.installApk("relative.apk").failure().code)
        assertTrue(executor.commands.isEmpty())
    }
}

class RootSystemManagerTest {

    @Test
    fun propertiesGetSetReset() {
        val executor = RecordingExecutor { command ->
            when {
                command.startsWith("getprop ") -> ok("value\n")
                command.startsWith("resetprop --delete") -> ok(exitCode = 127, stderr = "resetprop: not found\n")
                else -> ok()
            }
        }
        val system = RootSystemManager(executor)
        assertEquals("value", system.getProperty("ro.build.version.release").value())
        system.setProperty("debug.test", "a b").value()
        assertEquals("setprop 'debug.test' 'a b'", executor.commands.last())
        system.resetProperty("debug.test", "x").value()
        assertEquals("resetprop 'debug.test' 'x'", executor.commands.last())
        val failure = system.resetProperty("debug.test", null).failure()
        assertEquals("resetprop --delete 'debug.test'", executor.commands.last())
        assertEquals(RootAdminErrorCode.COMMAND_FAILED, failure.code)
        assertTrue(failure.message.contains("Magisk"))
        assertEquals(RootAdminErrorCode.INVALID_ARGUMENT, system.getProperty("bad key").failure().code)
    }

    @Test
    fun settingsCommandsWithUser() {
        val executor = RecordingExecutor { command ->
            if (command.startsWith("settings")) ok("42\n") else ok()
        }
        val system = RootSystemManager(executor)
        assertEquals("42", system.getSetting(SettingsScope.SYSTEM, "screen_brightness").value())
        assertEquals("settings get system 'screen_brightness'", executor.commands.last())
        system.putSetting(SettingsScope.SECURE, "user_setup_complete", "1", userId = 0).value()
        assertEquals("settings --user 0 put secure 'user_setup_complete' '1'", executor.commands.last())
        system.deleteSetting(SettingsScope.GLOBAL, "device_provisioned").value()
        assertEquals("settings delete global 'device_provisioned'", executor.commands.last())
        assertEquals(
            RootAdminErrorCode.INVALID_ARGUMENT,
            system.putSetting(SettingsScope.SYSTEM, "bad name", "1").failure().code
        )
    }

    @Test
    fun rebootShutdownSelinuxRemount() {
        val executor = RecordingExecutor { command ->
            if (command == "getenforce") ok("Enforcing\n") else ok()
        }
        val system = RootSystemManager(executor)
        system.reboot().value()
        assertEquals("(reboot) >/dev/null 2>&1 &", executor.commands.last())
        system.reboot(RootRebootMode.RECOVERY).value()
        assertEquals("(reboot recovery) >/dev/null 2>&1 &", executor.commands.last())
        system.shutdown().value()
        assertEquals("(svc power shutdown) >/dev/null 2>&1 &", executor.commands.last())

        assertEquals(SelinuxMode.ENFORCING, system.getSelinuxMode().value())
        system.setSelinuxMode(SelinuxMode.PERMISSIVE).value()
        assertEquals("setenforce 0", executor.commands.last())
        assertEquals(
            RootAdminErrorCode.NOT_SUPPORTED,
            system.setSelinuxMode(SelinuxMode.DISABLED).failure().code
        )

        system.remount().value()
        assertEquals("mount -o remount,rw '/system'", executor.commands.last())
        system.remount("/vendor", readOnly = true).value()
        assertEquals("mount -o remount,ro '/vendor'", executor.commands.last())
        assertEquals(RootAdminErrorCode.INVALID_ARGUMENT, system.remount("vendor").failure().code)
    }
}

class RootProcessManagerTest {

    @Test
    fun listProcessesFallsBackWhenPrimaryFormatFails() {
        val executor = RecordingExecutor { command ->
            when (command) {
                "ps -A -o PID,PPID,USER,NAME" -> ok(stderr = "bad option", exitCode = 1)
                "ps -A" -> ok(
                    "USER      PID   PPID  VSZ    RSS WCHAN            ADDR S NAME\n" +
                        "root        1     0   1000   200 0                   0 S init\n"
                )
                else -> ok()
            }
        }
        val processes = RootProcessManager(executor)
        val result = processes.listProcesses().value()
        assertEquals(1, result.size)
        assertEquals("init", result[0].name)
        assertEquals(2, executor.commands.size)
    }

    @Test
    fun primaryProcessFormatIsParsed() {
        val executor = RecordingExecutor { command ->
            if (command.startsWith("ps -A -o")) {
                ok("  PID  PPID USER     NAME\n  100     1 system   surfaceflinger\n")
            } else {
                ok()
            }
        }
        val processes = RootProcessManager(executor).listProcesses().value()
        assertEquals(1, processes.size)
        assertEquals(RootProcessInfo(100, 1, "system", "surfaceflinger"), processes[0])
    }

    @Test
    fun findProcessesSupportsContainsAndExact() {
        val executor = RecordingExecutor {
            ok(
                "  PID  PPID USER     NAME\n" +
                    "    1     0 root     init\n" +
                    "  100     1 root     init.rc\n" +
                    "  200     1 system   com.example.app\n"
            )
        }
        val processes = RootProcessManager(executor)
        val contains = processes.findProcesses("init", exact = false).value()
        assertEquals(listOf("init", "init.rc"), contains.map { it.name })
        assertEquals(listOf("init"), processes.findProcesses("init", exact = true).value().map { it.name })
        assertEquals(
            RootAdminErrorCode.INVALID_ARGUMENT,
            processes.findProcesses(" ").failure().code
        )
    }

    @Test
    fun pidOfAndKill() {
        val executor = RecordingExecutor { command ->
            when {
                command == "pidof 'com.example.app'" -> ok("123 456\n")
                command.startsWith("pidof") -> ok(exitCode = 1)
                else -> ok()
            }
        }
        val processes = RootProcessManager(executor)
        assertEquals(listOf(123, 456), processes.getPidOf("com.example.app").value())
        assertEquals(emptyList<Int>(), processes.getPidOf("missing").value())
        processes.kill(123, signal = 9).value()
        assertEquals("kill -9 123", executor.commands.last())
        assertEquals(RootAdminErrorCode.INVALID_ARGUMENT, processes.kill(1).failure().code)
        assertEquals(RootAdminErrorCode.INVALID_ARGUMENT, processes.kill(123, signal = 0).failure().code)
        assertEquals(RootAdminErrorCode.INVALID_ARGUMENT, processes.kill(123, signal = 65).failure().code)
        assertEquals(RootAdminErrorCode.INVALID_ARGUMENT, processes.getPidOf("bad/name").failure().code)
    }
}

class RootHostsManagerTest {

    private class HostsExecutor(initial: String = RootHostsManager.DEFAULT_CONTENT) : RootCommandExecutor {
        var content: String = initial
        var written: String = ""
        val commands = mutableListOf<String>()

        override fun execute(command: String, timeoutMs: Long): RootCommandResult {
            commands.add(command)
            val readMatch = Regex("^base64 '([^']+)'$").find(command)
            if (readMatch != null) {
                return ok(Base64Codec.encode(content.toByteArray(Charsets.UTF_8)))
            }
            val appendMatch = Regex("^printf '%s' '([A-Za-z0-9+/=]*)' \\| base64 -d >> ").find(command)
            if (appendMatch != null) {
                written += String(Base64Codec.decode(appendMatch.groupValues[1]), Charsets.UTF_8)
            }
            return ok()
        }
    }

    @Test
    fun lineHasHostnameDetectsHostTokens() {
        val files = RootFileManager(RecordingExecutor())
        val hosts = RootHostsManager(files)
        assertTrue(hosts.lineHasHostname("127.0.0.1 localhost", "localhost"))
        assertTrue(hosts.lineHasHostname("127.0.0.1 localhost other # comment", "OTHER"))
        assertFalse(hosts.lineHasHostname("# 127.0.0.1 localhost", "localhost"))
        assertFalse(hosts.lineHasHostname("127.0.0.1 localhost", "localhost.localdomain"))
        assertFalse(hosts.lineHasHostname("localhost", "localhost"))
    }

    @Test
    fun addEntryReplacesExistingHostAndAppendsNewEntry() {
        val executor = HostsExecutor("# header\n127.0.0.1 localhost\n10.0.0.1 example.com # old\n")
        val hosts = RootHostsManager(RootFileManager(executor))
        hosts.addEntry("1.2.3.4", "example.com").value()
        assertEquals("# header\n127.0.0.1 localhost\n1.2.3.4\texample.com\n", executor.written)
        assertTrue(executor.commands.any { it.startsWith("chmod '644' '/system/etc/hosts.panda_tmp_") })
        assertTrue(executor.commands.any { it.startsWith("chown 'root:root' '/system/etc/hosts.panda_tmp_") })
    }

    @Test
    fun removeHostAndRestoreDefault() {
        val executor = HostsExecutor("127.0.0.1 localhost\n10.0.0.1 blocked.example\n")
        val hosts = RootHostsManager(RootFileManager(executor))
        hosts.removeHost("blocked.example").value()
        assertEquals("127.0.0.1 localhost\n", executor.written)

        executor.written = ""
        hosts.restoreDefault().value()
        assertEquals(RootHostsManager.DEFAULT_CONTENT, executor.written)
    }

    @Test
    fun invalidHostOrIpRejectedBeforeCommand() {
        val executor = HostsExecutor()
        val hosts = RootHostsManager(RootFileManager(executor))
        assertEquals(RootAdminErrorCode.INVALID_ARGUMENT, hosts.addEntry("bad ip", "example.com").failure().code)
        assertEquals(RootAdminErrorCode.INVALID_ARGUMENT, hosts.addEntry("1.2.3.4", "bad host").failure().code)
        assertEquals(RootAdminErrorCode.INVALID_ARGUMENT, hosts.removeHost("").failure().code)
        assertTrue(executor.commands.isEmpty())
    }
}
