package dev.herdroid.herdr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreNamingTest {
    @Test fun resolvesKnownAgentsAliasesShellWrappersAndInterpreters() {
        val claude = CoreProgram.resolve(app = "claude-code", argv = listOf("zsh"))
        assertEquals("claude", claude.key)
        assertEquals("Claude Code", claude.name)
        assertTrue(claude.isAgent)

        val unknownAgent = CoreProgram.resolve(app = "custom-harness", argv = emptyList())
        assertEquals("agent", unknownAgent.key)
        assertEquals("custom-harness", unknownAgent.name)
        assertTrue(unknownAgent.isAgent)

        val shellWrapped = CoreProgram.resolve(
            app = null,
            argv = listOf("/bin/zsh", "-ic", "\"\$@\"; exec \"\$0\" -i", "zsh", "nvim", "README.md"),
        )
        assertEquals("nvim", shellWrapped.key)
        assertEquals("Neovim", shellWrapped.name)
        assertFalse(shellWrapped.isAgent)

        val fishWrapped = CoreProgram.resolve(
            app = null,
            argv = listOf("fish", "-c", "command \$argv[2..]; exec \$argv[1] -li", "fish", "lazygit"),
        )
        assertEquals("Git Changes", fishWrapped.name)

        val nodeScript = CoreProgram.resolve(
            app = null,
            argv = listOf("node", "--watch", "/app/node_modules/.bin/vite.js", "--port", "5173"),
        )
        assertEquals("vite", nodeScript.key)
        assertEquals("Vite", nodeScript.name)

        val uvPytest = CoreProgram.resolve(
            app = null,
            argv = listOf("uv", "run", "pytest.py"),
        )
        assertEquals("pytest", uvPytest.name)

        val plainShell = CoreProgram.resolve(app = null, argv = listOf("-zsh"))
        assertEquals("shell", plainShell.key)
        assertEquals("zsh", plainShell.name)

        val emptyArgv = CoreProgram.resolve(app = null, argv = emptyList())
        assertEquals("shell", emptyArgv.key)
        assertEquals("Shell", emptyArgv.name)

        val customTool = CoreProgram.resolve(app = null, argv = listOf("/usr/local/bin/mytool.exe"))
        assertEquals("program", customTool.key)
        assertEquals("mytool", customTool.name)
    }

    @Test fun fromTerminalPrefersForegroundArgvOverInitialArgv() {
        val t = CoreSession.Terminal(
            address = "t1",
            cols = 80,
            rows = 24,
            argv = listOf("zsh"),
            foregroundArgv = listOf("python3", "manage.py"),
        )
        assertEquals("Python", CoreProgram.from(t).name)
    }

    @Test fun folderNameHandlesHomeRootTrailingSlashesAndBackslashes() {
        assertEquals("~", CoreNaming.folderName("", home = "/Users/roberto"))
        assertEquals("~", CoreNaming.folderName("/Users/roberto/", home = "/Users/roberto"))
        assertEquals("/", CoreNaming.folderName("/", home = "/Users/roberto"))
        assertEquals("wooloo", CoreNaming.folderName("/Users/roberto/devel/wooloo///", home = "/Users/roberto"))
        assertEquals("repo", CoreNaming.folderName("C:\\src\\repo\\", home = null))
    }

    @Test fun spaceNameUsesCheckoutTopThenCwdThenFolderAndIgnoresRemoteHome() {
        val local = CoreSession.Terminal("t1", 80, 24, cwd = "/Users/dev/repo/sub")
        assertEquals(
            "repo",
            CoreNaming.spaceName(local, folder = "/Users/dev/fallback", home = "/Users/dev") { dir ->
                if (dir.startsWith("/Users/dev/repo")) "/Users/dev/repo" else null
            },
        )
        assertEquals(
            "~",
            CoreNaming.spaceName(null, folder = "/Users/dev", home = "/Users/dev"),
        )
        val remote = CoreSession.Terminal("box/t7", 80, 24, cwd = "/Users/dev")
        assertEquals(
            "dev",
            CoreNaming.spaceName(remote, folder = null, home = "/Users/dev") { "/should/not/call" },
        )
    }

    @Test fun tabLabelStripsSpinnersAndSkipsUninformativeTitles() {
        assertEquals("Terminal", CoreNaming.tabLabel(null, emptyList()))
        assertEquals("Build", CoreNaming.tabLabel("Build", listOf(CoreSession.Terminal("t1", 80, 24))))

        val workingClaude = CoreSession.Terminal(
            address = "t1",
            cols = 80,
            rows = 24,
            title = "⠋ Reviewing auth flow",
            status = CoreSession.Status(state = "working", app = "claude-code"),
        )
        assertEquals("Reviewing auth flow", CoreNaming.tabLabel(null, listOf(workingClaude)))
        assertEquals("Reviewing auth flow", CoreNaming.tabLabel("Claude Code", listOf(workingClaude)))

        val iconSpinner = workingClaude.copy(title = "🤖 ⠒ Fixing tests")
        assertEquals("🤖 Fixing tests", CoreNaming.shownTitle("🤖 ⠒ Fixing tests"))
        assertEquals("Fixing tests", CoreNaming.tabLabel(null, listOf(iconSpinner)))

        val pathTitle = workingClaude.copy(title = "~/devel/wooloo")
        assertEquals("Claude Code", CoreNaming.tabLabel(null, listOf(pathTitle)))

        val hostTitle = workingClaude.copy(title = "roberto@buildbox")
        assertEquals("Claude Code", CoreNaming.tabLabel(null, listOf(hostTitle)))

        val idTitle = workingClaude.copy(title = "t1")
        assertEquals("Claude Code", CoreNaming.tabLabel(null, listOf(idTitle)))

        val shellTab = CoreSession.Terminal(
            address = "t3",
            cols = 80,
            rows = 24,
            argv = listOf("zsh"),
            foregroundArgv = listOf("nvim", "main.kt"),
            title = "ignored for non-agents",
        )
        assertEquals("Neovim", CoreNaming.tabLabel(null, listOf(shellTab)))
    }
}
