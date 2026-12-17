package dev.herdroid.herdr

import kotlinx.serialization.json.JsonElement
import org.junit.Assert.*
import org.junit.Test

class CoreStructureTest {
    private fun json(raw: String): JsonElement = herdrJson.parseToJsonElement(raw)

    private val sampleAppDoc = json(
        """
        {
          "version": 9,
          "spaces": [
            {
              "id": "s1",
              "name": "",
              "folder": "/src/web",
              "tabs": [
                {
                  "id": "a",
                  "name": "dev",
                  "root": {
                    "type": "row",
                    "children": [
                      {"type": "block", "content": {"terminal": "t1"}, "size": {"weight": 3.0}},
                      {
                        "type": "column",
                        "size": {"weight": 1.0},
                        "children": [
                          {"type": "block", "content": {"terminal": "t2"}},
                          {"type": "block", "content": {"terminal": "t3"}},
                          {"type": "block", "content": {"terminal": "gone"}},
                          {"type": "webview", "content": {"url": "https://example.com"}}
                        ]
                      }
                    ],
                    "floating": [
                      {"content": {"terminal": "t4"}},
                      {"content": {"mod": "clock"}}
                    ]
                  }
                },
                {"id": "b", "root": {"type": "block", "content": {"terminal": "t1"}}},
                {"id": "a", "root": {"type": "block", "content": {"terminal": "t5"}}}
              ]
            },
            {
              "id": "s2",
              "name": "notes",
              "tabs": [
                {"id": "c", "root": {"type": "block", "content": {"terminal": "t6"}}}
              ]
            },
            {
              "id": "s3",
              "name": "empty",
              "tabs": []
            },
            "not-a-space"
          ]
        }
        """.trimIndent(),
    )

    @Test fun parsesOfficialHerdrAppDocumentDefensively() {
        val spaces = CoreStructure.parseHerdrAppSpaces(sampleAppDoc, setOf("t1", "t2", "t3", "t4", "t5", "t6"))
        assertEquals(listOf("s1", "s2"), spaces.map { it.id })
        assertEquals("web", spaces[0].name)
        assertTrue(spaces[0].automaticName)
        assertEquals("/src/web", spaces[0].folder)
        assertEquals(listOf("a"), spaces[0].tabs.map { it.id })
        assertEquals("dev", spaces[0].tabs[0].name)
        assertEquals(listOf("t1", "t2", "t3", "t4"), spaces[0].terminals)

        assertEquals("notes", spaces[1].name)
        assertFalse(spaces[1].automaticName)
        assertNull(spaces[1].folder)
        assertNull(spaces[1].tabs[0].name)

        assertTrue(CoreStructure.parseHerdrAppSpaces(json("""{"spaces":"no"}"""), setOf("t1")).isEmpty())
        assertTrue(CoreStructure.parseHerdrAppSpaces(null, setOf("t1")).isEmpty())
    }

    @Test fun unnamedSpaceFallsBackToHerdrAndHandlesRootPaths() {
        val doc = json(
            """
            {
              "spaces": [
                {
                  "id": "s-root",
                  "name": "",
                  "folder": "/",
                  "tabs": [{"id": "a", "root": {"type": "block", "content": {"terminal": "t1"}}}]
                },
                {
                  "id": "s-none",
                  "folder": "relative/ignored",
                  "tabs": [{"id": "b", "root": {"type": "block", "content": {"terminal": "t2"}}}]
                },
                {
                  "id": "s-trailing",
                  "folder": "/Users/dev/project///",
                  "tabs": [{"id": "c", "root": {"type": "block", "content": {"terminal": "t3"}}}]
                }
              ]
            }
            """.trimIndent(),
        )
        val spaces = CoreStructure.parseHerdrAppSpaces(doc, setOf("t1", "t2", "t3"))
        assertEquals(listOf("/", "Herdr", "project"), spaces.map { it.name })
        assertEquals("/", spaces[0].folder)
        assertNull(spaces[1].folder)
        assertEquals("/Users/dev/project///", spaces[2].folder)
    }

    @Test fun automaticSpaceNameTracksForegroundCwdUnlessExplicitOrWorktree() {
        val doc = json(
            """
            {
              "spaces": [
                {
                  "id": "s-auto",
                  "name": "",
                  "folder": "/src/start",
                  "tabs": [{"id": "t-auto", "root": {"type": "block", "content": {"terminal": "t1"}}}]
                },
                {
                  "id": "s-fixed",
                  "name": "API Server",
                  "folder": "/src/api",
                  "tabs": [{"id": "t-fixed", "root": {"type": "block", "content": {"terminal": "t2"}}}]
                },
                {
                  "id": "s-wt",
                  "folder": "/src/wt-folder",
                  "tabs": [{"id": "t-wt", "root": {"type": "block", "content": {"terminal": "t3"}}}]
                }
              ]
            }
            """.trimIndent(),
        )
        val meta = json("""{"schema":1,"worktrees":{"s-wt":"/src/wt-checkout"}}""")
        val terminals = listOf(
            CoreSession.Terminal("t1", 80, 24, cwd = "/src/start", foregroundCwd = "/src/live-project"),
            CoreSession.Terminal("t2", 80, 24, cwd = "/src/other", foregroundCwd = "/src/changed"),
            CoreSession.Terminal("t3", 80, 24, cwd = "/src/wt-checkout", foregroundCwd = "/src/wt-sub"),
        )

        val arrangement = CoreStructure.reconcileShared(doc, meta, terminals)
        assertEquals(listOf("live-project", "API Server", "wt-sub"), arrangement.spaces.map { it.name })
    }

    @Test fun reconcilesLooseTerminalsCrewClaimsEmptyAppSpacesAndFiltersNonLocalOrFinished() {
        val doc = json(
            """
            {
              "spaces": [
                {
                  "id": "s1",
                  "name": "",
                  "folder": "/src/web",
                  "tabs": [{"id": "a", "root": {"type": "block", "content": {"terminal": "t1"}}}]
                },
                {
                  "id": "s2",
                  "name": "notes",
                  "tabs": [{"id": "b", "root": {"type": "block", "content": {"terminal": "t2"}}}]
                },
                {
                  "id": "s-pending",
                  "name": "Pending App Space",
                  "tabs": []
                }
              ]
            }
            """.trimIndent(),
        )
        val meta = json(
            """
            {
              "schema": 1,
              "worktrees": {"s1": "/src/web-wt", "gone": "/src/gone"},
              "crewSpaces": {"crew-x": "s2", "crew-gone": "gone"}
            }
            """.trimIndent(),
        )
        val terminals = listOf(
            CoreSession.Terminal("t1", 80, 24),
            CoreSession.Terminal("t2", 80, 24),
            CoreSession.Terminal("t3", 80, 24, labels = mapOf("herdr.space" to "s2")),
            CoreSession.Terminal("t4", 80, 24, labels = mapOf("wooloo.space" to "s1")),
            CoreSession.Terminal("t5", 80, 24, labels = mapOf("crew.core" to "lead", "crew.project" to "crew-x", "herdr.space" to "crew-x")),
            CoreSession.Terminal("t6", 80, 24, labels = mapOf("herdr.space" to "s-pending")),
            CoreSession.Terminal("t7", 80, 24, cwd = "/src/adopted", labels = mapOf("herdr.space" to "unknown-space", "herdr.tab" to "tb-custom")),
            CoreSession.Terminal("t10", 80, 24),
            CoreSession.Terminal("t8", 80, 24, state = "finished"),
            CoreSession.Terminal("box/t9", 80, 24),
        )

        val arrangement = CoreStructure.reconcileShared(doc, meta, terminals)
        assertEquals(listOf("s1", "s2", "s-pending", "unknown-space", "unfiled"), arrangement.spaces.map { it.id })
        assertEquals(listOf("web", "notes", "Pending App Space", "adopted", "Unfiled"), arrangement.spaces.map { it.name })
        assertEquals(listOf("t1", "t4"), arrangement.spaces[0].terminals)
        assertEquals(listOf("t2", "t3", "t5"), arrangement.spaces[1].terminals)
        assertEquals(listOf("t6"), arrangement.spaces[2].terminals)
        assertEquals(listOf("t7"), arrangement.spaces[3].terminals)
        assertEquals(listOf("t10"), arrangement.spaces[4].terminals)
        assertEquals(mapOf("s1" to "/src/web-wt"), arrangement.worktrees)
        assertEquals(mapOf("crew-x" to "s2"), arrangement.crewSpaces)
    }

    @Test fun rejectsUntrustedIdsNamesAndBadSharedSchema() {
        val longId = "x".repeat(129)
        val longName = "n".repeat(513)
        val doc = json(
            """
            {
              "spaces": [
                {"id": "", "name": "empty", "tabs": [{"id": "a", "root": {"type": "block", "content": {"terminal": "t1"}}}]},
                {"id": "$longId", "name": "long", "tabs": [{"id": "b", "root": {"type": "block", "content": {"terminal": "t1"}}}]},
                {
                  "id": "s1",
                  "name": "$longName",
                  "folder": "/src/ok",
                  "tabs": [
                    {"id": "a", "name": "$longName", "root": {"type": "block", "content": {"terminal": "t1"}}},
                    {"id": "$longId", "root": {"type": "block", "content": {"terminal": "t2"}}}
                  ]
                }
              ]
            }
            """.trimIndent(),
        )
        val badMeta = json("""{"schema":2,"worktrees":{"s1":"/src/ok"},"crewSpaces":{"c":"s1"}}""")
        val arrangement = CoreStructure.reconcileShared(doc, badMeta, listOf(CoreSession.Terminal("t1", 80, 24)))
        assertEquals(listOf("s1"), arrangement.spaces.map { it.id })
        assertEquals("ok", arrangement.spaces[0].name)
        assertNull(arrangement.spaces[0].tabs[0].name)
        assertTrue(arrangement.worktrees.isEmpty())
        assertTrue(arrangement.crewSpaces.isEmpty())
    }

    @Test fun convertsArrangementToSessionSnapshotWithSplitsAndAgentStatusRollup() {
        val doc = json(
            """
            {
              "spaces": [
                {
                  "id": "s1",
                  "name": "contaflow",
                  "tabs": [
                    {
                      "id": "tab-split",
                      "name": "Lead",
                      "root": {
                        "type": "row",
                        "children": [
                          {"type": "block", "content": {"terminal": "t1"}, "size": {"weight": 3.0}},
                          {
                            "type": "column",
                            "size": {"weight": 1.0},
                            "children": [
                              {"type": "block", "content": {"terminal": "t2"}},
                              {"type": "block", "content": {"terminal": "t3"}}
                            ]
                          }
                        ]
                      }
                    },
                    {"id": "tab-idle", "root": {"type": "block", "content": {"terminal": "t4"}}}
                  ]
                },
                {
                  "id": "s2",
                  "name": "blocked-space",
                  "tabs": [{"id": "tab-b", "root": {"type": "block", "content": {"terminal": "t5"}}}]
                }
              ]
            }
            """.trimIndent(),
        )
        val terminals = listOf(
            CoreSession.Terminal(
                "t1", 81, 25,
                labels = mapOf("herdr.seen" to "2"),
                status = CoreSession.Status(state = "done", app = "claude-code", msg = "PR #700"),
                turn = 3,
            ),
            CoreSession.Terminal(
                "t2", 81, 25,
                status = CoreSession.Status(state = "working", app = "claude-code"),
                turn = 1,
            ),
            CoreSession.Terminal("t3", 81, 25),
            CoreSession.Terminal(
                "t4", 80, 24,
                labels = mapOf("herdr.seen" to "5"),
                status = CoreSession.Status(state = "idle", app = "codex"),
                turn = 5,
            ),
            CoreSession.Terminal(
                "t5", 80, 24,
                status = CoreSession.Status(state = "error", app = "claude-code"),
                turn = 2,
            ),
        )

        val snap = CoreStructure.reconcileShared(doc, null, terminals).toSessionSnapshot(version = "0.1.23")
        assertEquals("0.1.23", snap.version)
        assertEquals(listOf("contaflow", "blocked-space"), snap.workspaces.map { it.label })
        assertEquals(listOf(2, 1), snap.workspaces.map { it.tabCount })
        assertEquals(listOf(4, 1), snap.workspaces.map { it.paneCount })
        // DONE has higher attention (3) than WORKING (2) and IDLE (1); error maps to BLOCKED (4).
        assertEquals(listOf(AgentStatus.DONE, AgentStatus.BLOCKED), snap.workspaces.map { it.agentStatus })

        val splitLayout = snap.layout("tab-split")!!
        assertEquals(listOf("t1", "t2", "t3"), splitLayout.panes.map { it.paneId })
        assertEquals(PaneLayoutRect(0, 0, 60, 25), splitLayout.panes[0].rect)
        assertEquals(PaneLayoutRect(61, 0, 20, 12), splitLayout.panes[1].rect)
        assertEquals(PaneLayoutRect(61, 13, 20, 12), splitLayout.panes[2].rect)

        assertEquals(AgentStatus.IDLE, snap.agentFor("t4")?.agentStatus)
        assertEquals("PR #700", snap.agentFor("t1")?.title)
        assertEquals(4, snap.agents.size)
    }

    @Test fun mapsCrewAgentLabelsAndShellTitlesForPaneSwitcherAndSpaceScreen() {
        val doc = herdrJson.parseToJsonElement(
            """
            {
              "schema": 1,
              "spaces": [
                {
                  "id": "ridium",
                  "name": "ridium",
                  "tabs": [
                    {
                      "id": "tab-1",
                      "root": {
                        "type": "row",
                        "children": [
                          {"type": "block", "content": {"terminal": "t1"}},
                          {"type": "block", "content": {"terminal": "t2"}}
                        ]
                      }
                    }
                  ]
                }
              ]
            }
            """.trimIndent(),
        )
        val terminals = listOf(
            CoreSession.Terminal(
                "t1", 80, 24,
                labels = mapOf("crew.agent" to "ridium-lead", "herdr.seen" to "3"),
                status = CoreSession.Status(state = "idle", app = "claude-code"),
                turn = 3,
            ),
            CoreSession.Terminal(
                "t2", 80, 24,
                title = "zsh",
                cwd = "/Users/dev/ridium",
            ),
        )
        val snap = CoreStructure.reconcileShared(doc, null, terminals).toSessionSnapshot(version = "0.1.23")
        val agent = snap.agentFor("t1")!!
        assertEquals("ridium-lead", agent.name)
        assertEquals("ridium-lead", agent.displayName)
        assertEquals("lead", dev.herdroid.ui.terminal.paneSwitcherLabel(agent.displayName, "ridium"))
        val shell = snap.pane("t2")!!
        assertEquals("zsh", shell.displayTitle)
    }

    @Test fun readsBlockTitleHiddenPanesUnfiledMetadataPinnedAndSplitsAdoptedTabs() {
        val doc = json(
            """
            {
              "spaces": [
                {
                  "id": "sp1",
                  "name": "app",
                  "tabs": [
                    {
                      "id": "tb1",
                      "root": {
                        "type": "row",
                        "children": [
                          {"id": "p1", "type": "block", "title": "Auth Lead", "closable": false, "content": {"terminal": "t1"}},
                          {"id": "p2", "type": "block", "hidden": true, "content": {"terminal": "t2"}},
                          {"id": "p3", "type": "block", "hidden": true, "content": {"terminal": "t3"}}
                        ]
                      }
                    }
                  ]
                }
              ]
            }
            """.trimIndent(),
        )
        val meta = json(
            """
            {
              "schema": 1,
              "unfiled": {
                "name": "Inbox",
                "tabs": [
                  {"id": "u1", "name": "Scratch", "root": {"terminal": "t4"}, "explicitlyFiled": true}
                ]
              }
            }
            """.trimIndent(),
        )
        val terminals = listOf(
            CoreSession.Terminal(
                "t1", 80, 24,
                labels = mapOf("herdr.pinned" to "1", "wooloo.name" to "OldName", "herdr.seen" to "2"),
                status = CoreSession.Status(state = "done", app = "claude-code"),
                turn = 2,
            ),
            CoreSession.Terminal("t2", 80, 24, argv = listOf("zsh")),
            CoreSession.Terminal("t3", 80, 24, status = CoreSession.Status(state = "working", app = "codex")),
            CoreSession.Terminal("t4", 80, 24),
            CoreSession.Terminal("t5", 80, 24, labels = mapOf("herdr.space" to "sp1", "herdr.tab" to "tb1")),
        )

        val arrangement = CoreStructure.reconcileShared(doc, meta, terminals)
        assertFalse(CoreStructure.isClosable("t1", doc))
        assertTrue(CoreStructure.isClosable("t2", doc))
        assertFalse(arrangement.layoutUnreadable)

        // Hidden shell t2 is omitted; hidden agent t3 is revealed; t5 adopts as split into tb1.
        assertEquals(listOf("t1", "t3", "t5"), arrangement.spaces[0].terminals)
        assertEquals("Inbox", arrangement.spaces[1].name)
        assertEquals(listOf("t4"), arrangement.spaces[1].terminals)

        val snap = arrangement.toSessionSnapshot("0.1.23")
        val t1Agent = snap.agentFor("t1")!!
        assertEquals("Auth Lead", t1Agent.name)
        assertEquals("Auth Lead", t1Agent.displayName)
        assertTrue(t1Agent.pinned)
        assertEquals(AgentStatus.IDLE, t1Agent.agentStatus)
        assertTrue(snap.layoutUnreadable.not())
        assertTrue(CoreStructure.isReadable(doc))
        assertFalse(CoreStructure.isReadable(json("""{"spaces":"bad"}""")))
    }

    @Test fun updatesCrewClaimFromOldestLabelledTerminal() {
        val doc = json("""{"spaces":[{"id":"sp-owner","name":"Owner","tabs":[{"id":"tb1","root":{"type":"block","content":{"terminal":"t1"}}}]}]}""")
        val meta = json("""{"schema":1,"crewSpaces":{"my-crew":"unfiled"}}""")
        val terminals = listOf(
            CoreSession.Terminal("t1", 80, 24),
            CoreSession.Terminal(
                "t2", 80, 24,
                labels = mapOf("crew.core" to "1", "crew.project" to "my-crew", "herdr.space" to "sp-owner"),
                createdMs = 100L,
            ),
            CoreSession.Terminal(
                "t3", 80, 24,
                labels = mapOf("crew.core" to "1", "crew.project" to "my-crew"),
                createdMs = 200L,
            ),
        )
        val arrangement = CoreStructure.reconcileShared(doc, meta, terminals)
        assertEquals("sp-owner", arrangement.crewSpaces["my-crew"])
        assertEquals(listOf("t1", "t2", "t3"), arrangement.spaces.first { it.id == "sp-owner" }.terminals)
    }

    @Test fun reconcileSharedPreservesNonExitedTerminalsInOpenTerminals() {
        val doc = json("""{"spaces":[{"id":"sp1","name":"s","tabs":[{"id":"tb1","root":{"type":"block","content":{"terminal":"t1"}}}]}]}""")
        val arrangement = CoreStructure.reconcileShared(
            appDoc = doc,
            metadataDoc = null,
            terminals = listOf(
                CoreSession.Terminal("t1", 80, 24, state = "live"),
                CoreSession.Terminal("t2", 80, 24, state = "starting", reason = null),
                CoreSession.Terminal("t3", 80, 24, state = "closed", reason = "exited"),
            ),
        )
        assertEquals(setOf("t1", "t2"), arrangement.openTerminals)
    }
}
