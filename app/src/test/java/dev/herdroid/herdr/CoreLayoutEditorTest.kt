package dev.herdroid.herdr

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreLayoutEditorTest {
    private fun json(raw: String): JsonElement = herdrJson.parseToJsonElement(raw)

    @Test fun preservesModsFloatingFixedSizesAndUnknownFieldsOnSplitAndClose() {
        val longName = "x".repeat(600)
        val previous = json(
            """
            {
              "customTop": "keep-me",
              "spaces": [
                {
                  "id": "sp1",
                  "name": "$longName",
                  "folder": "/src/app",
                  "color": "blue",
                  "tabs": [
                    {
                      "id": "tb1",
                      "name": "work",
                      "badge": 3,
                      "root": {
                        "id": "tb1",
                        "type": "row",
                        "children": [
                          {"id": "p1", "type": "block", "content": {"terminal": "t1"}, "size": {"weight": 2.0}},
                          {"id": "p2", "type": "block", "content": {"terminal": "t2"}, "size": {"weight": 1.0}},
                          {"id": "m1", "type": "block", "content": {"mod": "markdown", "props": {"path": "README.md"}}, "size": {"px": 300}}
                        ],
                        "floating": [
                          {"id": "f1", "type": "block", "content": {"mod": "notes"}}
                        ]
                      }
                    },
                    {
                      "id": "tb-mod",
                      "name": "Docs",
                      "root": {
                        "id": "tb-mod",
                        "type": "block",
                        "content": {"mod": "preview"}
                      }
                    }
                  ]
                },
                {
                  "id": "sp-remote",
                  "name": "Remote",
                  "tabs": [
                    {"id": "tb-remote", "root": {"id": "tb-remote", "type": "block", "content": {"terminal": "box/t9"}}}
                  ]
                }
              ]
            }
            """.trimIndent(),
        )
        val terminals = listOf(
            CoreSession.Terminal("t1", 80, 24),
            CoreSession.Terminal("t2", 80, 24),
            CoreSession.Terminal("t3", 80, 24),
        )
        val before = CoreStructure.reconcileShared(previous, null, terminals.take(2))
        val splitRoot = before.spaces[0].tabs[0].root!!.splitting("t1", "t3", SplitDirection.DOWN)
        val updatedSpaces = before.spaces.toMutableList()
        updatedSpaces[0] = before.spaces[0].copy(
            tabs = listOf(before.spaces[0].tabs[0].copy(root = splitRoot)),
        )

        val encoded = CoreLayoutEditor.encodeSharedDocuments(
            spacesInput = updatedSpaces,
            visibleBefore = before.visibleAppSpaces,
            previousAppDoc = before.baseDoc,
            previousMetadataDoc = before.metadataDoc,
            worktrees = emptyMap(),
            crewSpaces = emptyMap(),
            openTerminals = setOf("t1", "t2", "t3"),
            terminals = terminals,
        )

        val doc = encoded.appDoc
        assertEquals("keep-me", doc["customTop"]?.jsonPrimitive?.content)
        val spaces = doc["spaces"]!!.jsonArray
        assertEquals(listOf("sp1", "sp-remote"), spaces.map { it.jsonObject["id"]?.jsonPrimitive?.content })
        val sp1 = spaces[0].jsonObject
        assertEquals(longName, sp1["name"]?.jsonPrimitive?.content)
        assertEquals("blue", sp1["color"]?.jsonPrimitive?.content)
        val tabs = sp1["tabs"]!!.jsonArray
        assertEquals(listOf("tb1", "tb-mod"), tabs.map { it.jsonObject["id"]?.jsonPrimitive?.content })
        val tb1 = tabs[0].jsonObject
        assertEquals(3, tb1["badge"]?.jsonPrimitive?.intOrNull)
        val root = tb1["root"]!!.jsonObject
        assertEquals("notes", root["floating"]!!.jsonArray[0].jsonObject["content"]!!.jsonObject["mod"]?.jsonPrimitive?.content)
        val children = root["children"]!!.jsonArray
        assertEquals("column", children[0].jsonObject["type"]?.jsonPrimitive?.content)
        assertEquals(listOf("t1", "t3"), children[0].jsonObject["children"]!!.jsonArray.map {
            it.jsonObject["content"]!!.jsonObject["terminal"]?.jsonPrimitive?.content
        })
        assertEquals(300, children[2].jsonObject["size"]!!.jsonObject["px"]?.jsonPrimitive?.intOrNull)
    }

    @Test fun keepsUnfiledInWoolooSharedAndOutOfHerdrApp() {
        val previous = json("""{"spaces":[{"id":"sp1","name":"web","tabs":[{"id":"tb1","root":{"type":"block","content":{"terminal":"t1"}}}]}]}""")
        val terminals = listOf(
            CoreSession.Terminal("t1", 80, 24),
            CoreSession.Terminal("t2", 80, 24),
        )
        val before = CoreStructure.reconcileShared(previous, null, terminals)
        val spaces = before.spaces.toMutableList()
        val unfiledIdx = spaces.indexOfFirst { it.id == CoreStructure.UNFILED_ID }
        spaces[unfiledIdx] = spaces[unfiledIdx].copy(
            name = "Scratch",
            tabs = spaces[unfiledIdx].tabs.map { it.copy(name = "Logs") },
        )

        val encoded = CoreLayoutEditor.encodeSharedDocuments(
            spacesInput = spaces,
            visibleBefore = before.visibleAppSpaces,
            previousAppDoc = before.baseDoc,
            previousMetadataDoc = before.metadataDoc,
            worktrees = emptyMap(),
            crewSpaces = emptyMap(),
            openTerminals = setOf("t1", "t2"),
            terminals = terminals,
        )

        assertFalse(CoreStructure.hasSpace(CoreStructure.UNFILED_ID, encoded.appDoc))
        val decoded = CoreStructure.decodeUnfiled(encoded.metadataDoc)
        assertEquals("Scratch", decoded.first)
        assertEquals("Logs", decoded.second.single().name)
        assertEquals(listOf("t2"), decoded.second.single().terminals)
    }

    @Test fun refusesUnreadableDocumentAndFloatingSplit() {
        val unreadable = json("""{"spaces":"broken"}""")
        val thrown = runCatching {
            CoreLayoutEditor.encodeSharedDocuments(
                spacesInput = emptyList(),
                visibleBefore = emptyList(),
                previousAppDoc = unreadable,
                previousMetadataDoc = null,
                worktrees = emptyMap(),
                crewSpaces = emptyMap(),
                openTerminals = emptySet(),
            )
        }.exceptionOrNull()
        assertTrue(thrown is CoreLayoutRefusalException)

        val withFloat = json(
            """
            {
              "spaces": [{
                "id": "sp1",
                "name": "s",
                "tabs": [{
                  "id": "tb1",
                  "root": {
                    "id": "tb1",
                    "type": "row",
                    "children": [{"id": "p1", "type": "block", "content": {"terminal": "t1"}}],
                    "floating": [{"id": "pf", "type": "block", "content": {"terminal": "tf"}}]
                  }
                }]
              }]
            }
            """.trimIndent(),
        )
        val terminals = listOf(CoreSession.Terminal("t1", 80, 24), CoreSession.Terminal("tf", 80, 24), CoreSession.Terminal("t2", 80, 24))
        val before = CoreStructure.reconcileShared(withFloat, null, terminals.take(2))
        val splitFloat = before.spaces[0].tabs[0].root!!.splitting("tf", "t2", SplitDirection.RIGHT)
        val floatErr = runCatching {
            CoreLayoutEditor.encodeSharedDocuments(
                spacesInput = listOf(before.spaces[0].copy(tabs = listOf(before.spaces[0].tabs[0].copy(root = splitFloat)))),
                visibleBefore = before.visibleAppSpaces,
                previousAppDoc = before.baseDoc,
                previousMetadataDoc = null,
                worktrees = emptyMap(),
                crewSpaces = emptyMap(),
                openTerminals = setOf("t1", "tf", "t2"),
                terminals = terminals,
            )
        }.exceptionOrNull()
        assertTrue(floatErr is CoreLayoutRefusalException)
        assertTrue(floatErr!!.message!!.contains("floats"))
    }

    @Test fun setPaneTitleUpdatesAndClearsNonFloatingBlockTitles() {
        val doc = json(
            """
            {
              "spaces": [{
                "id": "sp1",
                "tabs": [{
                  "id": "tb1",
                  "root": {
                    "type": "row",
                    "children": [{"id": "p1", "type": "block", "content": {"terminal": "t1"}}],
                    "floating": [{"id": "pf", "type": "block", "content": {"terminal": "tf"}}]
                  }
                }]
              }]
            }
            """.trimIndent(),
        ).jsonObject

        val (named, found) = CoreLayoutEditor.setPaneTitle("  Reviewer  ", "t1", doc)
        assertTrue(found)
        assertEquals(mapOf("t1" to "Reviewer"), CoreStructure.paneTitles(named))

        val (cleared, clearedFound) = CoreLayoutEditor.setPaneTitle("   ", "t1", named)
        assertTrue(clearedFound)
        assertTrue(CoreStructure.paneTitles(cleared).isEmpty())

        val (_, floatFound) = CoreLayoutEditor.setPaneTitle("Float", "tf", doc)
        assertFalse(floatFound)
    }

    @Test fun removingPaneRedistributesWeightToAdjacentSibling() {
        val doc = json(
            """
            {
              "spaces": [{
                "id": "sp1",
                "name": "s",
                "tabs": [{
                  "id": "tb1",
                  "root": {
                    "id": "tb1",
                    "type": "row",
                    "children": [
                      {"id": "p1", "type": "block", "content": {"terminal": "t1"}, "size": {"weight": 0.4}},
                      {"id": "p2", "type": "block", "content": {"terminal": "t2"}, "size": {"weight": 0.6}}
                    ]
                  }
                }]
              }]
            }
            """.trimIndent(),
        )
        val before = CoreStructure.reconcileShared(doc, null, listOf(CoreSession.Terminal("t1", 80, 24), CoreSession.Terminal("t2", 80, 24)))
        val after = listOf(
            before.spaces[0].copy(
                tabs = listOf(
                    before.spaces[0].tabs[0].copy(
                        root = CoreNode.Terminal("t2"),
                        terminals = listOf("t2"),
                    ),
                ),
            ),
        )
        val encoded = CoreLayoutEditor.encodeSharedDocuments(
            spacesInput = after,
            visibleBefore = before.visibleAppSpaces,
            previousAppDoc = before.baseDoc,
            previousMetadataDoc = null,
            worktrees = emptyMap(),
            crewSpaces = emptyMap(),
            openTerminals = setOf("t2"),
        )
        val root = encoded.appDoc["spaces"]!!.jsonArray[0].jsonObject["tabs"]!!.jsonArray[0].jsonObject["root"]!!.jsonObject
        val only = root["children"]!!.jsonArray.single().jsonObject
        assertEquals("t2", only["content"]!!.jsonObject["terminal"]?.jsonPrimitive?.content)
        assertNull(only["size"]?.jsonObject?.get("px"))
    }

    @Test fun preservesUnsupportedFutureWoolooSharedSchemaWithoutDowngrading() {
        val doc = json("""{"spaces":[{"id":"sp1","name":"s","tabs":[{"id":"tb1","root":{"type":"block","content":{"terminal":"t1"}}}]}]}""")
        val futureMeta = json("""{"schema":2,"crewSpaces":{"c":"sp1"},"extra":{"keep":true}}""")
        val encoded = CoreLayoutEditor.encodeSharedDocuments(
            spacesInput = CoreStructure.reconcileShared(doc, futureMeta, listOf(CoreSession.Terminal("t1", 80, 24))).spaces,
            visibleBefore = CoreStructure.reconcileShared(doc, futureMeta, listOf(CoreSession.Terminal("t1", 80, 24))).visibleAppSpaces,
            previousAppDoc = doc,
            previousMetadataDoc = futureMeta,
            worktrees = emptyMap(),
            crewSpaces = emptyMap(),
            openTerminals = setOf("t1"),
        )
        assertFalse(encoded.writeMetadata)
        assertEquals(futureMeta, encoded.metadataDoc)
    }
}

private val kotlinx.serialization.json.JsonPrimitive.intOrNull: Int?
    get() = content.toIntOrNull()
