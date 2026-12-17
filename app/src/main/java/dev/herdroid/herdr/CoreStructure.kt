package dev.herdroid.herdr

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.math.roundToInt

enum class SplitDirection { RIGHT, DOWN }

sealed interface CoreNode {
    data class Terminal(val address: String) : CoreNode

    data class Split(
        val direction: SplitDirection,
        val ratio: Double,
        val first: CoreNode,
        val second: CoreNode,
    ) : CoreNode

    fun terminals(): List<String> = when (this) {
        is Terminal -> listOf(address)
        is Split -> first.terminals() + second.terminals()
    }

    fun filtered(keep: (String) -> Boolean): CoreNode? = when (this) {
        is Terminal -> if (keep(address)) this else null
        is Split -> {
            val a = first.filtered(keep)
            val b = second.filtered(keep)
            when {
                a != null && b != null -> copy(first = a, second = b)
                a != null -> a
                else -> b
            }
        }
    }

    fun splitting(target: String, with: String, direction: SplitDirection): CoreNode = when (this) {
        is Terminal -> if (address == target) Split(direction, 0.5, this, Terminal(with)) else this
        is Split -> copy(
            first = first.splitting(target, with, direction),
            second = second.splitting(target, with, direction),
        )
    }
}

data class CoreTab(
    val id: String,
    val name: String?,
    val terminals: List<String>,
    val root: CoreNode? = null,
    val explicitlyFiled: Boolean = false,
) {
    val isUntouchedLoose: Boolean
        get() = root is CoreNode.Terminal && !explicitlyFiled && name == null && id == "tab-${root.address}"
}

data class CoreSpace(
    val id: String,
    val name: String,
    val folder: String?,
    val automaticName: Boolean,
    val tabs: List<CoreTab>,
) {
    val terminals: List<String> get() = tabs.flatMap { it.terminals }

    fun tabNameOf(address: String): String? =
        tabs.firstOrNull { address in it.terminals }?.name
}

data class CoreArrangement(
    val spaces: List<CoreSpace>,
    val terminals: List<CoreSession.Terminal>,
    val worktrees: Map<String, String> = emptyMap(),
    val crewSpaces: Map<String, String> = emptyMap(),
    val appDoc: JsonElement? = null,
    val appVersion: Int = 0,
    val metadataDoc: JsonElement? = null,
    val metadataVersion: Int = 0,
    val visibleAppSpaces: List<CoreSpace> = emptyList(),
    val baseDoc: JsonElement? = null,
    val adopted: List<String> = emptyList(),
    val paneTitles: Map<String, String> = emptyMap(),
    val layoutUnreadable: Boolean = false,
    val openTerminals: Set<String> = emptySet(),
)

/** Lays out a pane tree in a grid of cells with a one-cell border between sides. */
object CoreLayout {
    fun panes(root: CoreNode, area: PaneLayoutRect): List<Pair<String, PaneLayoutRect>> = when (root) {
        is CoreNode.Terminal -> listOf(root.address to area)
        is CoreNode.Split -> {
            val along = if (root.direction == SplitDirection.RIGHT) area.width else area.height
            if (along < 3) {
                panes(root.first, area)
            } else {
                val firstSize = ((along - 1).toDouble() * root.ratio).roundToInt().coerceIn(1, along - 2)
                val (a, b) = if (root.direction == SplitDirection.RIGHT) {
                    PaneLayoutRect(area.x, area.y, firstSize, area.height) to
                        PaneLayoutRect(area.x + firstSize + 1, area.y, area.width - firstSize - 1, area.height)
                } else {
                    PaneLayoutRect(area.x, area.y, area.width, firstSize) to
                        PaneLayoutRect(area.x, area.y + firstSize + 1, area.width, area.height - firstSize - 1)
                }
                panes(root.first, a) + panes(root.second, b)
            }
        }
    }
}

/**
 * Defensive parser and reconciler for the official `herdr-app` layout document and
 * companion `wooloo-shared` metadata stored in `herdr-core`.
 */
object CoreStructure {
    const val HERDR_APP_DOC = "herdr-app"
    const val WOOLOO_SHARED_DOC = "wooloo-shared"
    const val SHARED_SCHEMA = 1
    const val HERDR_SPACE_LABEL = "herdr.space"
    const val HERDR_TAB_LABEL = "herdr.tab"
    const val WOOLOO_SPACE_LABEL = "wooloo.space"
    const val CREW_CORE_LABEL = "crew.core"
    const val UNFILED_ID = "unfiled"

    private const val MAX_SPACES = 500
    private const val MAX_TABS = 500
    private const val MAX_DEPTH = 32
    private const val MAX_CHILDREN = 256
    private const val MAX_TERMINALS = 4096
    private const val MAX_ID_LENGTH = 128
    private const val MAX_NAME_LENGTH = 512
    private const val MAX_PATH_LENGTH = 4096

    data class SpaceMeta(
        val name: String,
        val folder: String?,
        val automaticName: Boolean,
    )

    data class SharedMetadata(
        val worktrees: Map<String, String> = emptyMap(),
        val crewSpaces: Map<String, String> = emptyMap(),
    )

    private data class MutableSpace(
        val id: String,
        val name: String,
        val folder: String?,
        val automaticName: Boolean,
        val tabs: MutableList<CoreTab>,
    )

    internal fun lastPathComponent(path: String): String =
        CoreNaming.folderName(path, home = null)

    fun isReadable(document: JsonElement?): Boolean {
        if (document == null || document is JsonNull) return true
        val obj = obj(document) ?: return false
        val spaces = obj["spaces"] ?: return true
        return spaces is JsonNull || spaces is JsonArray
    }

    fun spaceMetadata(spaceObj: JsonObject): SpaceMeta {
        val folder = string(spaceObj["folder"])?.takeIf { it.startsWith("/") && it.length <= MAX_PATH_LENGTH }
        val explicitName = string(spaceObj["name"])?.takeIf { it.isNotEmpty() && it.length <= MAX_NAME_LENGTH }
        val fallback = folder?.let { CoreNaming.folderName(it, home = null) } ?: "Herdr"
        return SpaceMeta(
            name = explicitName ?: fallback,
            folder = folder,
            automaticName = explicitName == null,
        )
    }

    fun hasSpace(id: String, document: JsonElement?): Boolean {
        val spaces = arr(obj(document)?.get("spaces")) ?: return false
        return spaces.any { string(obj(it)?.get("id")) == id }
    }

    fun addresses(document: JsonElement?): Set<String> =
        collectAddresses(spaceEntries(document).flatMap { tabEntries(it) })

    fun addressesOfTab(tabId: String, document: JsonElement?): Set<String> =
        collectAddresses(spaceEntries(document).flatMap { tabEntries(it) }.filter { string(it["id"]) == tabId })

    fun addressesOfSpace(spaceId: String, document: JsonElement?): Set<String> =
        collectAddresses(spaceEntries(document).filter { string(it["id"]) == spaceId }.flatMap { tabEntries(it) })

    /** Non-floating pane titles (`block["title"]`), set by `herdr-app` or `wooloo` `pane.rename`. */
    fun paneTitles(document: JsonElement?): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        fun visit(element: JsonElement?) {
            val node = obj(element) ?: return
            val addr = blockTerminal(node)
            val title = string(node["title"])
            if (addr != null && !title.isNullOrEmpty() && title.length <= MAX_NAME_LENGTH) {
                result[addr] = title
            }
            arr(node["children"])?.forEach(::visit)
        }
        for (space in spaceEntries(document)) {
            for (tab in tabEntries(space)) {
                visit(tab["root"])
            }
        }
        return result
    }

    /** Whether the app allows closing `terminal`'s pane (`closable != false`). */
    fun isClosable(terminal: String, document: JsonElement?): Boolean {
        fun refuses(element: JsonElement?): Boolean {
            val node = obj(element) ?: return false
            if (nodeTerminal(node) == terminal && boolValue(node["closable"]) == false) return true
            return arr(node["children"])?.any(::refuses) == true ||
                arr(node["floating"])?.any(::refuses) == true
        }
        return spaceEntries(document).flatMap { tabEntries(it) }.none { refuses(it["root"]) }
    }

    fun parseHerdrAppSpaces(
        document: JsonElement?,
        live: Set<String>,
        reveal: Set<String> = emptySet(),
    ): List<CoreSpace> {
        val rootObj = obj(document) ?: return emptyList()
        val entries = arr(rootObj["spaces"]) ?: return emptyList()
        val used = HashSet<String>()
        val spaceIds = HashSet<String>()
        val tabIds = HashSet<String>()
        val result = ArrayList<CoreSpace>()

        for (entry in entries.take(MAX_SPACES)) {
            val spaceObj = obj(entry) ?: continue
            val id = string(spaceObj["id"])?.takeIf { it.isNotEmpty() && it.length <= MAX_ID_LENGTH } ?: continue
            if (!spaceIds.add(id)) continue
            val rawTabs = arr(spaceObj["tabs"]) ?: continue
            val mappedTabs = ArrayList<CoreTab>()
            for (tabEntry in rawTabs.take(MAX_TABS)) {
                val tabObj = obj(tabEntry) ?: continue
                val tabId = string(tabObj["id"])?.takeIf { it.isNotEmpty() && it.length <= MAX_ID_LENGTH } ?: continue
                if (!tabIds.add(tabId)) continue
                val root = parseNode(tabObj["root"], live, reveal, used, 0) ?: continue
                val tabTerminals = root.terminals()
                if (tabTerminals.isEmpty()) continue
                val tabName = string(tabObj["name"])?.takeIf { it.isNotEmpty() && it.length <= MAX_NAME_LENGTH }
                mappedTabs += CoreTab(id = tabId, name = tabName, terminals = tabTerminals, root = root)
            }
            if (mappedTabs.isEmpty()) continue
            val meta = spaceMetadata(spaceObj)
            result += CoreSpace(
                id = id,
                name = meta.name,
                folder = meta.folder,
                automaticName = meta.automaticName,
                tabs = mappedTabs,
            )
        }
        return result
    }

    private fun parseNode(
        node: JsonElement?,
        live: Set<String>,
        reveal: Set<String>,
        used: MutableSet<String>,
        depth: Int,
    ): CoreNode? {
        if (depth >= MAX_DEPTH || used.size >= MAX_TERMINALS) return null
        val nodeObj = obj(node) ?: return null
        if (isHidden(nodeObj, reveal)) return null
        val parts = ArrayList<CoreNode>()
        if (string(nodeObj["type"]) == "block") {
            val terminal = string(obj(nodeObj["content"])?.get("terminal"))
            if (terminal != null && terminal in live && used.add(terminal)) {
                parts += CoreNode.Terminal(terminal)
            }
        } else {
            val children = arr(nodeObj["children"])
            if (children != null) {
                val weighted = ArrayList<Pair<CoreNode, Double>>()
                for (child in children.take(MAX_CHILDREN)) {
                    val childObj = obj(child) ?: continue
                    val tree = parseNode(childObj, live, reveal, used, depth + 1) ?: continue
                    val weight = doubleValue(obj(childObj["size"])?.get("weight"))
                        ?.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
                    weighted += tree to weight
                }
                val direction = if (string(nodeObj["type"]) == "column") SplitDirection.DOWN else SplitDirection.RIGHT
                combine(weighted, 0, weighted.size, direction)?.let { parts += it }
            }
        }
        arr(nodeObj["floating"])?.take(MAX_CHILDREN)?.forEach { floatEntry ->
            val floatObj = obj(floatEntry) ?: return@forEach
            if (isHidden(floatObj, reveal)) return@forEach
            val terminal = string(obj(floatObj["content"])?.get("terminal"))
            if (terminal != null && terminal in live && used.add(terminal)) {
                parts += CoreNode.Terminal(terminal)
            }
        }
        var root = parts.firstOrNull() ?: return null
        for (i in 1 until parts.size) {
            root = CoreNode.Split(SplitDirection.RIGHT, 0.5, root, parts[i])
        }
        return root
    }

    private fun isHidden(nodeObj: JsonObject, reveal: Set<String>): Boolean {
        if (boolValue(nodeObj["hidden"]) != true) return false
        return reveal.isEmpty() || collectNodeTerminals(nodeObj).none { it in reveal }
    }

    private fun combine(
        nodes: List<Pair<CoreNode, Double>>,
        from: Int,
        to: Int,
        direction: SplitDirection,
    ): CoreNode? {
        val count = to - from
        if (count <= 0) return null
        if (count == 1) return nodes[from].first
        val middle = from + count / 2
        val left = combine(nodes, from, middle, direction) ?: return null
        val right = combine(nodes, middle, to, direction) ?: return null
        var leftWeight = 0.0
        for (i in from until middle) leftWeight += nodes[i].second
        var rightWeight = 0.0
        for (i in middle until to) rightWeight += nodes[i].second
        val ratio = (leftWeight / (leftWeight + rightWeight)).coerceIn(0.05, 0.95)
        return CoreNode.Split(direction, ratio, left, right)
    }

    fun decodeSharedMetadata(value: JsonElement?, validSpaceIds: Set<String>?): SharedMetadata {
        val rootObj = obj(value) ?: return SharedMetadata()
        if (intValue(rootObj["schema"]) != SHARED_SCHEMA) return SharedMetadata()

        val crewSpaces = LinkedHashMap<String, String>()
        obj(rootObj["crewSpaces"])?.forEach { (crew, rawOwner) ->
            val owner = string(rawOwner) ?: return@forEach
            if (crew.isNotEmpty() && crew.length <= MAX_ID_LENGTH &&
                owner.isNotEmpty() && owner.length <= MAX_ID_LENGTH &&
                (validSpaceIds == null || owner in validSpaceIds)
            ) {
                crewSpaces[crew] = owner
            }
        }

        val worktrees = LinkedHashMap<String, String>()
        obj(rootObj["worktrees"])?.forEach { (spaceId, rawPath) ->
            if (validSpaceIds != null && spaceId !in validSpaceIds) return@forEach
            val path = string(rawPath) ?: return@forEach
            if (path.startsWith("/") && path.length <= MAX_PATH_LENGTH) {
                worktrees[spaceId] = path
            }
        }

        return SharedMetadata(worktrees = worktrees, crewSpaces = crewSpaces)
    }

    /** Decodes `wooloo-shared["unfiled"]`, where wooloo stores Unfiled tabs and name in shared mode. */
    fun decodeUnfiled(metadata: JsonElement?): Pair<String?, List<CoreTab>> {
        val rootObj = obj(metadata) ?: return null to emptyList()
        if (intValue(rootObj["schema"]) != SHARED_SCHEMA) return null to emptyList()
        val unfiled = obj(rootObj["unfiled"]) ?: return null to emptyList()
        val name = string(unfiled["name"])?.takeIf { it.isNotEmpty() && it.length <= MAX_NAME_LENGTH }
        val tabs = arr(unfiled["tabs"])?.take(MAX_TABS)?.mapNotNull { entry ->
            val tabObj = obj(entry) ?: return@mapNotNull null
            val id = string(tabObj["id"])?.takeIf { it.isNotEmpty() && it.length <= MAX_ID_LENGTH } ?: return@mapNotNull null
            val node = decodeWoolooNode(tabObj["root"], 0) ?: return@mapNotNull null
            val tabName = string(tabObj["name"])?.takeIf { it.isNotEmpty() && it.length <= MAX_NAME_LENGTH }
            val explicit = boolValue(tabObj["explicitlyFiled"]) == true
            CoreTab(id = id, name = tabName, terminals = node.terminals(), root = node, explicitlyFiled = explicit)
        }.orEmpty()
        return name to tabs
    }

    private fun decodeWoolooNode(element: JsonElement?, depth: Int): CoreNode? {
        if (depth >= MAX_DEPTH) return null
        val node = obj(element) ?: return null
        string(node["terminal"])?.takeIf { it.isNotEmpty() && it.length <= 64 }?.let {
            return CoreNode.Terminal(it)
        }
        val dir = when (string(node["split"])) {
            "right" -> SplitDirection.RIGHT
            "down" -> SplitDirection.DOWN
            else -> return null
        }
        val first = decodeWoolooNode(node["first"], depth + 1) ?: return null
        val second = decodeWoolooNode(node["second"], depth + 1) ?: return null
        val ratio = (doubleValue(node["ratio"]) ?: 0.5).coerceIn(0.05, 0.95)
        return CoreNode.Split(dir, ratio, first, second)
    }

    /**
     * Adopts live local terminals labelled with `herdr.space` (and optional `herdr.tab`) into a
     * `herdr-app`-shaped JSON document following `herdr-app`'s `adopt_layout` rules.
     */
    fun adoptLabelledTerminals(
        document: JsonElement?,
        terminals: List<CoreSession.Terminal>,
        excluding: Set<String> = emptySet(),
    ): Pair<JsonElement?, List<String>> {
        if (!isReadable(document)) return document to emptyList()
        fun label(key: String, t: CoreSession.Terminal): String? =
            t.labels[key]?.takeIf { it.isNotEmpty() && it.length <= MAX_ID_LENGTH }

        val held = addresses(document).toMutableSet()
        val loose = terminals.filter {
            it.state == "live" && !it.address.contains("/") && it.address !in excluding
        }.sortedBy { it.address }

        val rootObj = obj(document)?.toMutableMap() ?: LinkedHashMap()
        val spaces = arr(rootObj["spaces"])?.toMutableList() ?: ArrayList()
        val adopted = ArrayList<String>()

        for (terminal in loose) {
            val spaceId = label(HERDR_SPACE_LABEL, terminal)?.takeIf { it != UNFILED_ID } ?: continue
            if (!held.add(terminal.address)) continue
            val taken = allIds(spaces)
            fun adoptionId(prefix: String): String {
                val base = "adopt:$prefix:${terminal.address}"
                var id = base
                var suffix = 1
                while (id in taken) {
                    id = "$base:$suffix"
                    suffix += 1
                }
                return id
            }

            val block = JsonObject(
                mapOf(
                    "id" to JsonPrimitive(adoptionId("p")),
                    "type" to JsonPrimitive("block"),
                    "content" to JsonObject(mapOf("terminal" to JsonPrimitive(terminal.address))),
                ),
            )
            var tabId = label(HERDR_TAB_LABEL, terminal) ?: adoptionId("tb")
            fun newTab(): JsonObject = JsonObject(
                mapOf(
                    "id" to JsonPrimitive(tabId),
                    "name" to JsonPrimitive(""),
                    "root" to JsonObject(
                        mapOf(
                            "id" to JsonPrimitive(tabId),
                            "type" to JsonPrimitive("row"),
                            "children" to JsonArray(listOf(block)),
                        ),
                    ),
                ),
            )

            val targetSpaceIndex = spaces.indexOfFirst { string(obj(it)?.get("id")) == spaceId }
            var labelledPos: Pair<Int, Int>? = null
            for (sIdx in spaces.indices) {
                val tabs = arr(obj(spaces[sIdx])?.get("tabs")) ?: continue
                val tIdx = tabs.indexOfFirst { string(obj(it)?.get("id")) == tabId }
                if (tIdx >= 0) {
                    labelledPos = sIdx to tIdx
                    break
                }
            }

            val splitApplied = if (targetSpaceIndex >= 0 && labelledPos != null) {
                val spaceMap = obj(spaces[labelledPos.first])?.toMutableMap()
                val tabsList = arr(spaceMap?.get("tabs"))?.toMutableList()
                val tabMap = tabsList?.getOrNull(labelledPos.second)?.let(::obj)?.toMutableMap()
                val root = tabMap?.get("root")?.let(::obj)
                val split = if (root != null) {
                    splittingLastPane(root, block, containerId = adoptionId("s"), depth = 0)
                } else {
                    null
                }
                if (spaceMap != null && tabsList != null && tabMap != null && split != null) {
                    tabMap["root"] = split
                    tabsList[labelledPos.second] = JsonObject(tabMap)
                    spaceMap["tabs"] = JsonArray(tabsList)
                    spaces[labelledPos.first] = JsonObject(spaceMap)
                    true
                } else {
                    false
                }
            } else {
                false
            }

            if (!splitApplied) {
                if (labelledPos != null) tabId = adoptionId("tb")
                if (targetSpaceIndex >= 0) {
                    val spaceMap = obj(spaces[targetSpaceIndex])?.toMutableMap() ?: LinkedHashMap()
                    val prevTabs = arr(spaceMap["tabs"]).orEmpty()
                    spaceMap["tabs"] = JsonArray(prevTabs + newTab())
                    spaces[targetSpaceIndex] = JsonObject(spaceMap)
                } else {
                    val folder = terminal.currentDirectory.orEmpty()
                    spaces.add(
                        JsonObject(
                            mapOf(
                                "id" to JsonPrimitive(spaceId),
                                "name" to JsonPrimitive(""),
                                "folder" to JsonPrimitive(if (folder.startsWith("/")) folder else ""),
                                "tabs" to JsonArray(listOf(newTab())),
                            ),
                        ),
                    )
                }
            }
            adopted += terminal.address
        }

        if (adopted.isEmpty()) return document to emptyList()
        rootObj["spaces"] = JsonArray(spaces)
        return JsonObject(rootObj) to adopted
    }

    private fun isPaneNode(node: JsonObject): Boolean {
        val content = obj(node["content"]) ?: return false
        return string(node["type"]) == "block" && (content["terminal"] != null || content["mod"] != null)
    }

    private fun splittingLastPane(
        node: JsonObject,
        block: JsonObject,
        containerId: String,
        depth: Int,
    ): JsonObject? {
        if (depth >= MAX_DEPTH) return null
        if (isPaneNode(node)) {
            val old = node.toMutableMap().apply { remove("size") }
            val row = LinkedHashMap<String, JsonElement>()
            row["id"] = JsonPrimitive(containerId)
            row["type"] = JsonPrimitive("row")
            row["children"] = JsonArray(listOf(JsonObject(old), block))
            node["size"]?.let { row["size"] = it }
            return JsonObject(row)
        }
        val children = arr(node["children"])?.toMutableList() ?: return null
        for (index in children.indices.reversed()) {
            val child = obj(children[index]) ?: continue
            if (isPaneNode(child) && string(node["type"]) == "row") {
                val childMap = child.toMutableMap()
                val sizeObj = obj(child["size"])
                val fixed = sizeObj?.get("px") != null
                val half = (doubleValue(sizeObj?.get("weight")) ?: 1.0) / 2.0
                if (!fixed) {
                    childMap["size"] = JsonObject(mapOf("weight" to JsonPrimitive(half)))
                }
                val addedMap = block.toMutableMap()
                addedMap["size"] = JsonObject(mapOf("weight" to JsonPrimitive(half)))
                children[index] = JsonObject(childMap)
                children.add(index + 1, JsonObject(addedMap))
            } else {
                val split = splittingLastPane(child, block, containerId, depth + 1) ?: continue
                children[index] = split
            }
            val updated = node.toMutableMap()
            updated["children"] = JsonArray(children)
            return JsonObject(updated)
        }
        return null
    }

    private fun allIds(spaces: List<JsonElement>): Set<String> {
        val result = HashSet<String>()
        fun walk(node: JsonObject) {
            string(node["id"])?.let(result::add)
            arr(node["children"])?.forEach { obj(it)?.let(::walk) }
            arr(node["floating"])?.forEach { obj(it)?.let(::walk) }
        }
        for (space in spaces) {
            val spaceObj = obj(space) ?: continue
            string(spaceObj["id"])?.let(result::add)
            for (tab in tabEntries(spaceObj)) {
                string(tab["id"])?.let(result::add)
                obj(tab["root"])?.let(::walk)
            }
        }
        return result
    }

    fun reconcileShared(
        appDoc: JsonElement?,
        metadataDoc: JsonElement?,
        terminals: List<CoreSession.Terminal>,
        appVersion: Int = 0,
        metadataVersion: Int = 0,
        remoteHome: String? = null,
        checkoutTop: (String) -> String? = { null },
        excluding: Set<String> = emptySet(),
    ): CoreArrangement {
        val unreadable = !isReadable(appDoc)
        val openTerminals = terminals
            .filter { !it.address.contains("/") && (it.state == "live" || it.reason !in listOf("exited", "killed")) }
            .mapTo(HashSet()) { it.address }
        val live = terminals.filter { it.state == "live" && !it.address.contains("/") }
        val alive = live.mapTo(HashSet()) { it.address }
        val byAddress = live.associateBy { it.address }

        val held = addresses(appDoc).toMutableSet()
        val (unfiledName, rawOwnTabs) = if (hasSpace(UNFILED_ID, appDoc)) {
            null to emptyList()
        } else {
            decodeUnfiled(metadataDoc)
        }
        val ownTabs = rawOwnTabs.mapNotNull { tab ->
            val filtered = tab.root?.filtered { it in alive && it !in held } ?: return@mapNotNull null
            tab.copy(root = filtered, terminals = filtered.terminals())
        }
        ownTabs.forEach { held.addAll(it.terminals) }

        val claims = decodeSharedMetadata(metadataDoc, validSpaceIds = null).crewSpaces.toMutableMap()
        for (crew in claims.keys.toList()) {
            val oldest = live.filter {
                CREW_CORE_LABEL in it.labels && it.crewId == crew && !it.labels[HERDR_SPACE_LABEL].isNullOrEmpty()
            }.minByOrNull { it.createdMs ?: Long.MAX_VALUE }
            val space = oldest?.labels?.get(HERDR_SPACE_LABEL)
            if (space != null && space != crew && hasSpace(space, appDoc)) {
                claims[crew] = space
            }
        }

        val incomingCrew = HashMap<String, String>()
        for (terminal in live) {
            if (terminal.address in held) continue
            if (CREW_CORE_LABEL in terminal.labels) {
                val crew = terminal.crewId ?: continue
                val owner = claims[crew] ?: continue
                incomingCrew[terminal.address] = owner
            }
        }

        val (baseDoc, adopted) = adoptLabelledTerminals(
            document = appDoc,
            terminals = terminals,
            excluding = excluding + held + incomingCrew.keys,
        )
        held.addAll(adopted)

        val agentAddresses = live.filter { it.status != null }.mapTo(HashSet()) { it.address }
        val visibleAppSpaces = parseHerdrAppSpaces(baseDoc, alive, reveal = agentAddresses)
        val spaces = visibleAppSpaces.mapTo(ArrayList()) { space ->
            MutableSpace(space.id, space.name, space.folder, space.automaticName, space.tabs.toMutableList())
        }

        val rawAppSpacesById = LinkedHashMap<String, JsonObject>()
        arr(obj(baseDoc)?.get("spaces"))?.take(MAX_SPACES)?.forEach { entry ->
            val spaceObj = obj(entry) ?: return@forEach
            val id = string(spaceObj["id"])?.takeIf { it.isNotEmpty() && it.length <= MAX_ID_LENGTH } ?: return@forEach
            rawAppSpacesById.putIfAbsent(id, spaceObj)
        }

        for (owner in incomingCrew.values.toSet()) {
            if (owner == UNFILED_ID || spaces.any { it.id == owner }) continue
            val spaceObj = rawAppSpacesById[owner] ?: continue
            val meta = spaceMetadata(spaceObj)
            spaces += MutableSpace(
                id = owner,
                name = meta.name,
                folder = meta.folder,
                automaticName = meta.automaticName,
                tabs = mutableListOf(),
            )
        }

        fun ensureUnfiled(): MutableSpace {
            spaces.firstOrNull { it.id == UNFILED_ID }?.let { return it }
            return MutableSpace(
                id = UNFILED_ID,
                name = unfiledName ?: "Unfiled",
                folder = null,
                automaticName = false,
                tabs = mutableListOf(),
            ).also { spaces += it }
        }

        if (ownTabs.isNotEmpty()) {
            ensureUnfiled().tabs += ownTabs
        }
        if (claims.values.contains(UNFILED_ID)) {
            ensureUnfiled()
        }

        for (terminal in live) {
            if (terminal.address in held || terminal.address in excluding) continue
            val wanted = incomingCrew[terminal.address]
                ?: terminal.labels[WOOLOO_SPACE_LABEL]?.takeIf { it.isNotEmpty() }
            val tab = CoreTab(
                id = "tab-${terminal.address}",
                name = null,
                terminals = listOf(terminal.address),
                root = CoreNode.Terminal(terminal.address),
            )
            val existing = wanted?.let { id -> spaces.firstOrNull { it.id == id } }
            when {
                existing != null -> existing.tabs += tab
                wanted != null && wanted != UNFILED_ID && rawAppSpacesById[wanted] != null -> {
                    val meta = spaceMetadata(rawAppSpacesById.getValue(wanted))
                    spaces += MutableSpace(
                        id = wanted,
                        name = meta.name,
                        folder = meta.folder,
                        automaticName = meta.automaticName,
                        tabs = mutableListOf(tab),
                    )
                }
                else -> ensureUnfiled().tabs += tab
            }
        }

        val survivingIds = spaces.mapTo(HashSet()) { it.id }
        val metadata = decodeSharedMetadata(metadataDoc, validSpaceIds = survivingIds)
        val resolvedCrewSpaces = claims.filterValues { it in survivingIds }
        val paneTitles = paneTitles(baseDoc)

        val resolvedSpaces = spaces.map { space ->
            val resolvedName = if (space.automaticName) {
                val first = space.tabs.firstOrNull()?.terminals?.firstOrNull()?.let { byAddress[it] }
                CoreNaming.spaceName(first, space.folder, remoteHome, checkoutTop)
            } else {
                space.name
            }
            CoreSpace(
                id = space.id,
                name = resolvedName,
                folder = space.folder,
                automaticName = space.automaticName,
                tabs = space.tabs.toList(),
            )
        }

        return CoreArrangement(
            spaces = resolvedSpaces,
            terminals = live,
            worktrees = metadata.worktrees,
            crewSpaces = resolvedCrewSpaces,
            appDoc = appDoc,
            appVersion = appVersion,
            metadataDoc = metadataDoc,
            metadataVersion = metadataVersion,
            visibleAppSpaces = visibleAppSpaces,
            baseDoc = baseDoc,
            adopted = adopted,
            paneTitles = paneTitles,
            layoutUnreadable = unreadable,
            openTerminals = openTerminals,
        )
    }

    /** Agent state from OSC 7501 + `herdr.seen` unread tracking (`labels.md`). */
    fun agentStatus(terminal: CoreSession.Terminal): AgentStatus {
        val state = terminal.status?.state ?: return AgentStatus.UNKNOWN
        when (state) {
            "blocked", "error" -> return AgentStatus.BLOCKED
            "working" -> return AgentStatus.WORKING
        }
        val seen = terminal.labels["herdr.seen"]?.toULongOrNull()
        if (seen != null) {
            val turn = (terminal.turn ?: 0L).coerceAtLeast(0L).toULong()
            return if (turn > seen) AgentStatus.DONE else AgentStatus.IDLE
        }
        return when (state) {
            "done" -> AgentStatus.DONE
            "idle" -> AgentStatus.IDLE
            else -> AgentStatus.UNKNOWN
        }
    }

    private fun spaceEntries(document: JsonElement?): List<JsonObject> =
        arr(obj(document)?.get("spaces"))?.mapNotNull(::obj).orEmpty()

    private fun tabEntries(space: JsonObject): List<JsonObject> =
        arr(space["tabs"])?.mapNotNull(::obj).orEmpty()

    private fun blockTerminal(node: JsonObject): String? {
        if (string(node["type"]) != "block") return null
        return string(obj(node["content"])?.get("terminal"))
    }

    private fun nodeTerminal(node: JsonObject): String? =
        string(obj(node["content"])?.get("terminal"))

    private fun collectNodeTerminals(node: JsonObject): Set<String> {
        val result = HashSet<String>()
        fun walk(n: JsonObject) {
            nodeTerminal(n)?.let(result::add)
            arr(n["children"])?.forEach { obj(it)?.let(::walk) }
            arr(n["floating"])?.forEach { obj(it)?.let(::walk) }
        }
        walk(node)
        return result
    }

    private fun collectAddresses(tabs: List<JsonObject>): Set<String> {
        val result = HashSet<String>()
        for (tab in tabs) {
            obj(tab["root"])?.let { result.addAll(collectNodeTerminals(it)) }
        }
        return result
    }

    private fun obj(element: JsonElement?): JsonObject? = element as? JsonObject

    private fun arr(element: JsonElement?): JsonArray? = element as? JsonArray

    private fun string(element: JsonElement?): String? =
        (element as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun intValue(element: JsonElement?): Int? =
        (element as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

    private fun doubleValue(element: JsonElement?): Double? =
        (element as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

    private fun boolValue(element: JsonElement?): Boolean? =
        (element as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
}

fun CoreArrangement.toSessionSnapshot(version: String = ""): SessionSnapshot {
    val byAddress = terminals.associateBy { it.address }

    fun rollup(addresses: List<String>): AgentStatus =
        addresses.mapNotNull { byAddress[it]?.let(CoreStructure::agentStatus) }
            .filter { it != AgentStatus.UNKNOWN }
            .maxByOrNull { it.attention } ?: AgentStatus.UNKNOWN

    val workspaces = ArrayList<WorkspaceInfo>(spaces.size)
    val tabs = ArrayList<TabInfo>()
    val panes = ArrayList<PaneInfo>()
    val agents = ArrayList<AgentInfo>()
    val layouts = ArrayList<PaneLayoutSnapshot>()

    for ((spaceIndex, space) in spaces.withIndex()) {
        workspaces += WorkspaceInfo(
            workspaceId = space.id,
            number = spaceIndex + 1,
            label = space.name,
            focused = false,
            paneCount = space.terminals.size,
            tabCount = space.tabs.size,
            activeTabId = space.tabs.firstOrNull()?.id.orEmpty(),
            agentStatus = rollup(space.terminals),
            automaticName = space.automaticName,
        )
        for ((tabIndex, tab) in space.tabs.withIndex()) {
            val addresses = tab.terminals
            val tabTerminals = addresses.mapNotNull { byAddress[it] }
            val first = tabTerminals.firstOrNull()
            tabs += TabInfo(
                tabId = tab.id,
                workspaceId = space.id,
                number = tabIndex + 1,
                label = CoreNaming.tabLabel(tab.name, tabTerminals),
                focused = tabIndex == 0,
                paneCount = addresses.size,
                agentStatus = rollup(addresses),
                automaticName = tab.name == null,
            )
            val area = PaneLayoutRect(0, 0, maxOf(first?.cols ?: 80, 1), maxOf(first?.rows ?: 24, 1))
            val rootNode = tab.root ?: addresses.firstOrNull()?.let(CoreNode::Terminal)
            val placed = rootNode?.let { CoreLayout.panes(it, area).toMap() }.orEmpty()
            layouts += PaneLayoutSnapshot(
                workspaceId = space.id,
                tabId = tab.id,
                zoomed = false,
                area = area,
                focusedPaneId = "",
                panes = addresses.map { addr ->
                    PaneLayoutPane(addr, focused = false, rect = placed[addr] ?: PaneLayoutRect(0, 0, 0, 0))
                },
            )
            for (address in addresses) {
                val terminal = byAddress[address]
                val status = terminal?.let(CoreStructure::agentStatus) ?: AgentStatus.UNKNOWN
                val paneTitle = paneTitles[address]?.takeIf { it.isNotBlank() }
                val woolooName = terminal?.labels?.get("wooloo.name")?.takeIf { it.isNotBlank() }
                val crewAgent = terminal?.labels?.get("crew.agent")?.takeIf { it.isNotBlank() }
                val explicitName = paneTitle
                    ?: terminal?.name?.takeIf { it.isNotBlank() }
                    ?: woolooName
                    ?: crewAgent
                val resolvedApp = terminal?.status?.app?.takeIf { it.isNotBlank() }
                    ?.let { CoreProgram.resolve(it, emptyList()).name }
                val displayAgent = paneTitle ?: woolooName ?: resolvedApp
                val statusTitle = terminal?.status?.msg?.takeIf { it.isNotBlank() }
                    ?: terminal?.status?.title?.takeIf { it.isNotBlank() }
                val rawTitle = terminal?.title?.takeIf { it.isNotBlank() }
                panes += PaneInfo(
                    paneId = address,
                    terminalId = address,
                    workspaceId = space.id,
                    tabId = tab.id,
                    agentStatus = status,
                    agent = terminal?.status?.app,
                    displayAgent = displayAgent,
                    label = explicitName,
                    title = statusTitle,
                    cwd = terminal?.cwd,
                    foregroundCwd = terminal?.foregroundCwd,
                    terminalTitle = rawTitle,
                    terminalTitleStripped = rawTitle,
                )
                if (terminal?.status != null) {
                    agents += AgentInfo(
                        paneId = address,
                        terminalId = address,
                        workspaceId = space.id,
                        tabId = tab.id,
                        agentStatus = status,
                        agent = terminal.status.app,
                        displayAgent = displayAgent,
                        name = explicitName,
                        title = statusTitle ?: rawTitle,
                        cwd = terminal.cwd,
                        foregroundCwd = terminal.foregroundCwd,
                        terminalTitleStripped = rawTitle,
                        stateChangeSeq = terminal.turn ?: 0L,
                        pinned = terminal.labels["herdr.pinned"] == "1",
                    )
                }
            }
        }
    }

    return SessionSnapshot(
        version = version,
        workspaces = workspaces,
        tabs = tabs,
        panes = panes,
        layouts = layouts,
        agents = agents,
        layoutUnreadable = layoutUnreadable,
    )
}
