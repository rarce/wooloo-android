package dev.herdroid.herdr

/**
 * How the official Herdr app names automatic Spaces, unnamed tabs, and running programs,
 * ported from `CoreNaming.swift` (derived from `herdr-app` Apache-2.0).
 */
data class CoreProgram(
    val key: String,
    val name: String,
    val isAgent: Boolean = false,
) {
    companion object {
        fun from(terminal: CoreSession.Terminal): CoreProgram {
            val running = terminal.foregroundArgv
            return resolve(
                app = terminal.status?.app,
                argv = running.ifEmpty { terminal.argv },
            )
        }

        fun resolve(app: String?, argv: List<String>): CoreProgram {
            if (!app.isNullOrEmpty()) {
                val key = find(app) ?: return CoreProgram(key = "agent", name = app, isAgent = true)
                return CoreProgram(key = key, name = names[key] ?: key, isAgent = true)
            }
            if (argv.size > 4 &&
                base(argv[0]) in shells &&
                argv[1].startsWith("-") &&
                argv[1].endsWith("c") &&
                (
                    argv[2].contains("\"\$@\"") ||
                        argv[2] == "command \$argv[2..]; exec \$argv[1] -i" ||
                        argv[2] == "command \$argv[2..]; exec \$argv[1] -li"
                    )
            ) {
                return resolve(app = null, argv = argv.drop(4))
            }
            val first = argv.firstOrNull()?.let(::base)
                ?: return CoreProgram(key = "shell", name = "Shell")
            if (first in interpreters) {
                for (argument in argv.drop(1)) {
                    if (argument.startsWith("-")) continue
                    val file = base(argument)
                    val ext = listOf(".js", ".mjs", ".cjs", ".ts", ".py", ".rb").firstOrNull { file.endsWith(it) }
                    val stem = if (ext != null) file.dropLast(ext.length) else file
                    val key = find(stem)
                    if (key != null && key !in interpreters) {
                        return CoreProgram(key = key, name = names[key] ?: key)
                    }
                }
            }
            find(first)?.let { key ->
                return CoreProgram(key = key, name = names[key] ?: key)
            }
            return CoreProgram(
                key = if (first in shells) "shell" else "program",
                name = first,
            )
        }

        private fun find(name: String): String? {
            val lower = name.lowercase()
            if (lower != "agent" && lower in names) return lower
            return aliases[lower]
        }

        private fun base(path: String): String {
            val last = path.split('/', '\\').lastOrNull() ?: path
            var name = last.dropWhile { it == '-' }
            if (name.lowercase().endsWith(".exe")) name = name.dropLast(4)
            return name
        }

        private val shells = setOf(
            "zsh", "bash", "fish", "sh", "dash", "nu", "pwsh", "powershell", "cmd", "elvish", "xonsh",
            "tcsh", "csh", "ksh", "ion",
        )

        private val interpreters = setOf(
            "node", "bun", "bunx", "deno", "python", "python3", "npx", "pnpm", "yarn", "uv", "uvx",
            "ruby", "bundle", "env", "sudo", "nice", "time", "watch", "nodemon",
        )

        private val names = mapOf(
            "claude" to "Claude Code",
            "codex" to "Codex",
            "pi" to "Pi",
            "pig" to "PiG",
            "opencode" to "OpenCode",
            "cursor" to "Cursor",
            "copilot" to "Copilot",
            "amp" to "Amp",
            "grok" to "Grok",
            "dsh-tui" to "DeepSeek Harness",
            "goose" to "goose",
            "antigravity" to "Antigravity",
            "kimi" to "Kimi",
            "kiro" to "Kiro",
            "hermes" to "Hermes",
            "mastracode" to "Mastra Code",
            "qoder" to "Qoder",
            "muse" to "Muse",
            "crush" to "Crush",
            "command-code" to "Command Code",
            "prime-agent" to "Prime",
            "gemini" to "Gemini",
            "ollama" to "Ollama",
            "omp" to "oh-my-pi",
            "agent" to "Agent",
            "shell" to "Shell",
            "program" to "Program",
            "vim" to "Vim",
            "nvim" to "Neovim",
            "hx" to "Helix",
            "emacs" to "Emacs",
            "nano" to "nano",
            "less" to "Pager",
            "lazygit" to "Git Changes",
            "git" to "Git",
            "gh" to "GitHub",
            "glab" to "GitLab",
            "htop" to "Activity",
            "ssh" to "SSH",
            "tmux" to "tmux",
            "rg" to "Search",
            "curl" to "curl",
            "ffmpeg" to "FFmpeg",
            "make" to "Make",
            "cmake" to "CMake",
            "jupyter" to "Jupyter",
            "node" to "Node",
            "bun" to "Bun",
            "deno" to "Deno",
            "python" to "Python",
            "uv" to "uv",
            "poetry" to "Poetry",
            "ruby" to "Ruby",
            "go" to "Go",
            "cargo" to "Cargo",
            "java" to "Java",
            "gradle" to "Gradle",
            "mvn" to "Maven",
            "dotnet" to ".NET",
            "php" to "PHP",
            "composer" to "Composer",
            "iex" to "Elixir",
            "erl" to "Erlang",
            "ghci" to "Haskell",
            "ocaml" to "OCaml",
            "zig" to "Zig",
            "swift" to "Swift",
            "kotlin" to "Kotlin",
            "scala" to "Scala",
            "lua" to "Lua",
            "perl" to "Perl",
            "r" to "R",
            "julia" to "Julia",
            "dart" to "Dart",
            "flutter" to "Flutter",
            "tsc" to "TypeScript",
            "npm" to "npm",
            "pnpm" to "pnpm",
            "yarn" to "Yarn",
            "vite" to "Vite",
            "next" to "Next.js",
            "astro" to "Astro",
            "nuxt" to "Nuxt",
            "turbo" to "Turborepo",
            "webpack" to "webpack",
            "esbuild" to "esbuild",
            "vitest" to "Vitest",
            "jest" to "Jest",
            "pytest" to "pytest",
            "eslint" to "ESLint",
            "prettier" to "Prettier",
            "biome" to "Biome",
            "ruff" to "Ruff",
            "expo" to "Expo",
            "tauri" to "Tauri",
            "electron" to "Electron",
            "prisma" to "Prisma",
            "supabase" to "Supabase",
            "django-admin" to "Django",
            "flask" to "Flask",
            "fastapi" to "FastAPI",
            "psql" to "PostgreSQL",
            "mysql" to "MySQL",
            "sqlite3" to "SQLite",
            "redis-cli" to "Redis",
            "mongosh" to "MongoDB",
            "docker" to "Docker",
            "podman" to "Podman",
            "kubectl" to "Kubernetes",
            "helm" to "Helm",
            "terraform" to "Terraform",
            "ansible" to "Ansible",
            "gcloud" to "Google Cloud",
            "vercel" to "Vercel",
            "netlify" to "Netlify",
            "wrangler" to "Cloudflare",
            "fly" to "Fly.io",
            "caddy" to "Caddy",
            "nginx" to "nginx",
            "nix" to "Nix",
            "brew" to "Homebrew",
            "apt" to "apt",
            "dnf" to "dnf",
            "pacman" to "pacman",
        )

        private val aliases = mapOf(
            "claude-code" to "claude",
            "agent" to "cursor",
            "cursor-agent" to "cursor",
            "github-copilot" to "copilot",
            "grok-build" to "grok",
            "agy" to "antigravity",
            "kimi-code" to "kimi",
            "kimicodecli" to "kimi",
            "kiro-cli" to "kiro",
            "qodercli" to "qoder",
            "oh-my-pi" to "omp",
            "vi" to "vim",
            "view" to "vim",
            "helix" to "hx",
            "more" to "less",
            "man" to "less",
            "bat" to "less",
            "gitui" to "lazygit",
            "tig" to "lazygit",
            "btop" to "htop",
            "top" to "htop",
            "btm" to "htop",
            "glances" to "htop",
            "mosh" to "ssh",
            "et" to "ssh",
            "zellij" to "tmux",
            "screen" to "tmux",
            "grep" to "rg",
            "fzf" to "rg",
            "fd" to "rg",
            "find" to "rg",
            "wget" to "curl",
            "http" to "curl",
            "httpie" to "curl",
            "xh" to "curl",
            "just" to "make",
            "ninja" to "make",
            "bunx" to "bun",
            "python3" to "python",
            "ipython" to "python",
            "pip" to "python",
            "pip3" to "python",
            "uvx" to "uv",
            "irb" to "ruby",
            "bundle" to "ruby",
            "gem" to "ruby",
            "rails" to "ruby",
            "rustc" to "cargo",
            "rustup" to "cargo",
            "javac" to "java",
            "jshell" to "java",
            "gradlew" to "gradle",
            "mvnw" to "mvn",
            "artisan" to "php",
            "elixir" to "iex",
            "mix" to "iex",
            "ghc" to "ghci",
            "stack" to "ghci",
            "cabal" to "ghci",
            "utop" to "ocaml",
            "dune" to "ocaml",
            "opam" to "ocaml",
            "kotlinc" to "kotlin",
            "sbt" to "scala",
            "luajit" to "lua",
            "rscript" to "r",
            "tsx" to "tsc",
            "ts-node" to "tsc",
            "npx" to "npm",
            "nuxi" to "nuxt",
            "postgres" to "psql",
            "mariadb" to "mysql",
            "sqlite" to "sqlite3",
            "redis-server" to "redis-cli",
            "mongo" to "mongosh",
            "docker-compose" to "docker",
            "lazydocker" to "docker",
            "k9s" to "kubectl",
            "minikube" to "kubectl",
            "kind" to "kubectl",
            "tofu" to "terraform",
            "ansible-playbook" to "ansible",
            "flyctl" to "fly",
            "nix-shell" to "nix",
            "nixos-rebuild" to "nix",
            "apt-get" to "apt",
            "dpkg" to "apt",
            "rpm-ostree" to "dnf",
            "yay" to "pacman",
            "paru" to "pacman",
        )
    }
}

object CoreNaming {
    private val leadingPunctRegex = Regex("""^[^\p{L}\p{N}\p{Ps}\p{Pi}]+""")
    private val statusPrefixRegex = Regex("""^\[ [!.] \] """)
    private val leadingNonPathRegex = Regex("""^[^\p{L}\p{N}~/]+""")
    private val pathStartRegex = Regex("""^[~/]|^[A-Za-z]:\\""")

    /** A folder's name: `~` for home or no folder, and a root as it is. */
    fun folderName(full: String, home: String?): String {
        fun trimmed(path: String): String = path.trimEnd('/', '\\')
        val path = trimmed(full)
        if (full.isEmpty() || home?.let(::trimmed) == path) return "~"
        if (path.isEmpty()) return full.take(1)
        return path.split('/', '\\').lastOrNull { it.isNotEmpty() } ?: path
    }

    /** An automatic Space's name: the checkout holding its first terminal, else its folder, else the Space's. */
    fun spaceName(
        first: CoreSession.Terminal?,
        folder: String?,
        home: String?,
        checkoutTop: (String) -> String? = { null },
    ): String {
        val elsewhere = first?.address?.contains('/') == true
        val directory = first?.currentDirectory?.takeIf { it.startsWith("/") }
        val top = directory?.let { if (elsewhere) it else checkoutTop(it) ?: it }
        return folderName(top ?: folder.orEmpty(), home = if (elsewhere) null else home)
    }

    /** A tab's label: its name, else the program; and for an agent its title when that says more. */
    fun tabLabel(name: String?, terminals: List<CoreSession.Terminal>): String {
        val lead = terminals.firstOrNull { CoreProgram.from(it).isAgent } ?: terminals.firstOrNull()
            ?: return name ?: "Terminal"
        val program = CoreProgram.from(lead)
        val base = name ?: program.name
        if (!program.isAgent || (name != null && name != program.name)) return base
        val title = shownTitle(lead.title.orEmpty())
        val live = title
            .replace(leadingPunctRegex, "")
            .replace(statusPrefixRegex, "")
            .trim()
        val isPath = pathStartRegex.containsMatchIn(title.replace(leadingNonPathRegex, ""))
        val telling = live.isNotEmpty() &&
            live != lead.address &&
            live != program.name &&
            !isPath &&
            '@' !in live &&
            !live.equals(program.key, ignoreCase = true)
        return if (telling) live else base
    }

    /** A title without the spinner frame an agent animates at its start. */
    fun shownTitle(title: String): String {
        fun isBraille(cp: Int) = cp in 0x2800..0x28ff
        fun isSpinner(cp: Int) = isBraille(cp) ||
            cp in intArrayOf(0xb7, 0x2722, 0x2733, 0x2736, 0x273b, 0x273d) ||
            cp in 0x25d0..0x25d3

        var idx = 0
        var sawSpinner = false
        var endedWithSpace = false
        while (idx < title.length) {
            val cp = title.codePointAt(idx)
            val charCount = Character.charCount(cp)
            when {
                isSpinner(cp) -> {
                    sawSpinner = true
                    endedWithSpace = false
                }
                Character.isWhitespace(cp) -> endedWithSpace = true
                else -> break
            }
            idx += charCount
        }
        if (idx < title.length && sawSpinner && endedWithSpace) {
            return title.substring(idx)
        }
        val words = title.split(' ', limit = 3)
        if (words.size >= 2 &&
            words[0].isNotEmpty() &&
            words[0].codePointCount(0, words[0].length) <= 3 &&
            !words[0].codePoints().allMatch(::isBraille) &&
            words[1].isNotEmpty() &&
            words[1].codePoints().allMatch(::isBraille)
        ) {
            val tail = if (words.size == 3) words[2].trimStart() else ""
            return if (tail.isEmpty()) words[0] else "${words[0]} $tail"
        }
        return title
    }
}
