@file:OptIn(ExperimentalRootAdminApi::class)

package cn.panda.utils.library.rootadmin.root

import cn.panda.utils.library.rootadmin.root.internal.Base64Codec
import cn.panda.utils.library.rootadmin.root.internal.RootParsers
import cn.panda.utils.library.rootadmin.root.internal.ShellQuote
import cn.panda.utils.library.rootadmin.root.internal.Validators
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RootInternalTest {

    @Test
    fun shellQuoteEscapesSingleQuotesAndRejectsNul() {
        assertEquals("''", ShellQuote.quote(""))
        assertEquals("'abc'", ShellQuote.quote("abc"))
        assertEquals("'a'\\''b'", ShellQuote.quote("a'b"))
        assertEquals("'a b; c'", ShellQuote.quote("a b; c"))
        try {
            ShellQuote.quote("a\u0000b")
            fail("应拒绝 NUL")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun shellBuildJoinsQuotedArgs() {
        assertEquals("cmd", ShellQuote.build("cmd"))
        assertEquals("cmd 'a b' 'c'\\''d'", ShellQuote.build("cmd", "a b", "c'd"))
    }

    @Test
    fun base64CodecMatchesKnownValues() {
        assertEquals("", Base64Codec.encode(ByteArray(0)))
        assertEquals("Zg==", Base64Codec.encode("f".toByteArray()))
        assertEquals("Zm8=", Base64Codec.encode("fo".toByteArray()))
        assertEquals("Zm9v", Base64Codec.encode("foo".toByteArray()))
        assertEquals("Zm9vYmFy", Base64Codec.encode("foobar".toByteArray()))
        assertEquals("SGVsbG8g5LiW55WM", Base64Codec.encode("Hello 世界".toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun base64CodecRoundTripsArbitraryBytes() {
        val bytes = ByteArray(257) { index -> (index * 37 - 128).toByte() }
        val encoded = Base64Codec.encode(bytes)
        assertArrayEquals(bytes, Base64Codec.decode(encoded))
        assertArrayEquals(bytes, Base64Codec.decode(encoded.chunked(16).joinToString("\n")))
    }

    @Test
    fun base64DecodeRejectsInvalidInput() {
        try {
            Base64Codec.decode("abc")
            fail("长度不是 4 的倍数应失败")
        } catch (_: IllegalArgumentException) {
        }
        try {
            Base64Codec.decode("!!!!")
            fail("非法字符应失败")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun validatorsAcceptAndRejectExpectedValues() {
        assertEquals("/data/local/tmp/a", Validators.requireAbsolutePath("/data/local/tmp/a"))
        assertFailsIllegalArgument { Validators.requireAbsolutePath("relative/path") }
        assertFailsIllegalArgument { Validators.requireAbsolutePath("/") }
        assertEquals("/", Validators.requireAbsolutePath("/", allowRoot = true))

        assertEquals("644", Validators.requireMode("644"))
        assertEquals("0755", Validators.requireMode("0755"))
        assertFailsIllegalArgument { Validators.requireMode("999") }
        assertFailsIllegalArgument { Validators.requireMode("64") }

        assertEquals("root:root", Validators.requireOwner("root:root"))
        assertEquals("1000", Validators.requireOwner("1000"))
        assertFailsIllegalArgument { Validators.requireOwner("root;rm") }

        assertEquals("com.example.app", Validators.requirePackageName("com.example.app"))
        assertEquals("com.example_app", Validators.requirePackageName("com.example_app"))
        assertFailsIllegalArgument { Validators.requirePackageName("com.example;id") }
        assertFailsIllegalArgument { Validators.requirePackageName("1com.example") }

        assertEquals("android.permission.CAMERA", Validators.requirePermission("android.permission.CAMERA"))
        assertFailsIllegalArgument { Validators.requirePermission("bad perm") }

        assertEquals("com.example.Foo\$Bar", Validators.requireComponentClass("com.example.Foo\$Bar"))
        assertFailsIllegalArgument { Validators.requireComponentClass("com/example/Foo") }

        assertEquals("ro.build.version", Validators.requirePropKey("ro.build.version"))
        assertFailsIllegalArgument { Validators.requirePropKey("bad key") }

        assertEquals("screen_brightness", Validators.requireSettingName("screen_brightness"))
        assertFailsIllegalArgument { Validators.requireSettingName("a b") }

        assertEquals("android:coarse_location", Validators.requireAppOp("android:coarse_location"))
        assertFailsIllegalArgument { Validators.requireAppOp("bad op") }

        assertEquals("com.example:service", Validators.requireProcessName("com.example:service"))
        assertFailsIllegalArgument { Validators.requireProcessName("bad/name") }

        assertEquals("example.com", Validators.requireHostname("example.com"))
        assertFailsIllegalArgument { Validators.requireHostname("bad host") }
        assertFailsIllegalArgument { Validators.requireHostname("") }

        assertEquals("127.0.0.1", Validators.requireIpAddress("127.0.0.1"))
        assertEquals("::1", Validators.requireIpAddress("::1"))
        assertFailsIllegalArgument { Validators.requireIpAddress("bad ip") }

        assertEquals(3, Validators.requireNonNegative(3, "x"))
        assertFailsIllegalArgument { Validators.requireNonNegative(-1, "x") }
        assertEquals(5L, Validators.requireNonNegative(5L, "x"))
        assertFailsIllegalArgument { Validators.requireNonNegative(-1L, "x") }
    }

    @Test
    fun parseStatReadsFirstNonBlankLine() {
        val stat = RootParsers.parseStat(
            "/system/build.prop",
            "\n1234|644|0|0|regular file\n"
        )
        assertNotNull(stat)
        assertEquals("/system/build.prop", stat!!.path)
        assertEquals(1234L, stat.size)
        assertEquals("regular file", stat.type)
        assertTrue(stat.isFile)
        assertFalse(stat.isDirectory)
        assertNull(RootParsers.parseStat("/x", "not-a-stat"))
        assertNull(RootParsers.parseStat("/x", "12|644|0|0"))
    }

    @Test
    fun parseLsAndPackages() {
        assertEquals(listOf("a", "b c", "d"), RootParsers.parseLs("a\nb c\r\nd\n"))
        assertNull(RootParsers.parsePmPath("no package"))
        assertEquals(
            "/data/app/com.example/base.apk",
            RootParsers.parsePmPath("package:/data/app/com.example/base.apk\n")
        )
        assertEquals(
            listOf("com.a", "com.b"),
            RootParsers.parsePackageList("package:com.a\npackage:com.b\npackage:com.a\n")
        )
    }

    @Test
    fun parseAppOpModeFindsKnownMode() {
        assertEquals("allow", RootParsers.parseAppOpMode("android:coarse_location: allow; time=+1s"))
        assertEquals("ignore", RootParsers.parseAppOpMode("ignore"))
        assertEquals("foreground", RootParsers.parseAppOpMode("  foreground "))
        assertNull(RootParsers.parseAppOpMode("unknown"))
    }

    @Test
    fun parseUsersReadsUserInfoLines() {
        val users = RootParsers.parseUsers(
            "Users:\n" +
                "\tUserInfo{0:Owner:c13}\n" +
                "\tUserInfo{10:Work profile:30}\n" +
                "garbage\n"
        )
        assertEquals(2, users.size)
        assertEquals(0, users[0].id)
        assertEquals("Owner", users[0].name)
        assertEquals(0xc13, users[0].flags)
        assertEquals(10, users[1].id)
        assertEquals("Work profile", users[1].name)
        assertEquals(0x30, users[1].flags)
    }

    @Test
    fun parseProcessesHandlesToolboxAndStandardFormats() {
        val custom = RootParsers.parseProcesses(
            "  PID  PPID USER     NAME\n" +
                "    1     0 root     init\n" +
                " 1234     1 u0_a123  com.example.app\n"
        )
        assertEquals(2, custom.size)
        assertEquals(RootProcessInfo(1, 0, "root", "init"), custom[0])
        assertEquals(RootProcessInfo(1234, 1, "u0_a123", "com.example.app"), custom[1])

        val standard = RootParsers.parseProcesses(
            "USER      PID   PPID  VSZ    RSS WCHAN            ADDR S NAME\n" +
                "root        1     0   1000   200 0                   0 S init\n"
        )
        assertEquals(1, standard.size)
        assertEquals(RootProcessInfo(1, 0, "root", "init"), standard[0])
    }

    @Test
    fun parsePidOfSelinuxAndSha256() {
        assertEquals(listOf(12, 34), RootParsers.parsePidOf("12 34\n"))
        assertEquals(emptyList<Int>(), RootParsers.parsePidOf(""))
        assertEquals(SelinuxMode.ENFORCING, RootParsers.parseSelinux("Enforcing\n"))
        assertEquals(SelinuxMode.PERMISSIVE, RootParsers.parseSelinux("permissive"))
        assertEquals(SelinuxMode.DISABLED, RootParsers.parseSelinux("disabled"))
        assertNull(RootParsers.parseSelinux("unknown"))

        val hex = "a".repeat(64)
        assertEquals(hex, RootParsers.parseSha256("$hex  /system/build.prop\n"))
        assertNull(RootParsers.parseSha256("xyz"))
        assertEquals("42", RootParsers.parseSettingsValue(" 42 \n"))
    }

    @Test
    fun protocolScriptContainsCommandAndMarkers() {
        val script = RootProtocol.buildWrappedScript(
            "echo 'hi'",
            "tok123",
            "/data/local/tmp/a.out",
            "/data/local/tmp/a.err"
        )
        assertTrue(script.contains("echo 'hi'"))
        assertTrue(script.contains("'/data/local/tmp/a.out'"))
        assertTrue(script.contains("'/data/local/tmp/a.err'"))
        assertTrue(script.contains("__PANDA_DONE_tok123__"))
        assertTrue(script.contains("__PANDA_OUT_tok123__"))
        assertTrue(script.contains("__PANDA_ERR_tok123__"))
    }

    @Test
    fun commandResultHelpersBehaveAsExpected() {
        val ok = RootCommandResult("echo", exitCode = 0, stdout = "hi\n")
        assertTrue(ok.isSuccess)
        assertEquals("hi", ok.output)
        assertEquals(ok, ok.requireSuccess())

        val failed = RootCommandResult("bad", exitCode = 2, stderr = "oops\n", error = "boom")
        assertFalse(failed.isSuccess)
        assertEquals("oops", failed.output)
        try {
            failed.requireSuccess()
            fail("应抛出 RootCommandException")
        } catch (e: RootCommandException) {
            assertEquals(failed, e.result)
            assertTrue(e.message!!.contains("boom"))
        }
    }

    private fun assertFailsIllegalArgument(block: () -> Unit) {
        try {
            block()
            fail("应抛出 IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
        }
    }
}
