package dev.herdroid.herdr

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import java.io.IOException
import java.util.UUID

class CoreLayoutRefusalException(message: String) : IOException(message) {
    companion object {
        fun unreadable() = CoreLayoutRefusalException(
            "This machine's Space layout can't be read, so wooloo won't change it.",
        )

        fun floating() = CoreLayoutRefusalException(
            "This pane floats over its tab in the herdr app, so wooloo can't split it.",
        )

        fun unsupported() = CoreLayoutRefusalException(
            "wooloo can't make this change without losing part of the herdr app's layout.",
        )

        fun notClosable() = CoreLayoutRefusalException(
            "The herdr app marks this pane as one that can't be closed.",
        )

        fun spaceClosed() = CoreLayoutRefusalException(
            "The Space was closed before the tab could be opened.",
        )
    }
}

/**
 * Preserving encoder and in-place tree editor for the `herdr-app` and `wooloo-shared` JSON
 * documents in `herdr-core`, ported from `HerdrAppStructure` (`wooloo` PRs #278, #280, #282, #283).
 */
object CoreLayoutEditor {
    fun newSpaceId(): String = "sp" + UUID.randomUUID().toString().replace("-", "").lowercase()
    fun newTabId(): String = "tb" + UUID.randomUUID().toString().replace("-", "").lowercase()
    fun newPaneId(): String = "p" + UUID.randomUUID().toString().replace("-", "").lowercase()
    fun newNodeId(): String = "s" + UUID.randomUUID().toString().replace("-", "").lowercase()

    data class EncodedDocuments(
        val appDoc: JsonObject,
        val metadataDoc: JsonObject,
        val renamedTabs: Map<String, String>,
        val writeMetadata: Boolean = true,
    )

    fun leaveOutTransientLooseTabs(
        spaces: MutableList<CoreSpace>,
        visibleBefore: List<CoreSpace>,
        terminals: List<CoreSession.Terminal>,
        crewSpaces: Map<String, String>,
    ) {
        val persistedTabs = visibleBefore.flatMapTo(HashSet()) { space -> space.tabs.map { it.id } }
        val survivingSpaces = spaces.mapTo(HashSet()) { it.id }
        val claimedCrewTerminals = terminals.mapNotNullTo(HashSet()) { terminal ->
            if (CoreStructure.CREW_CORE_LABEL !in terminal.labels) return@mapNotNullTo null
            val crew = terminal.crewId ?: return@mapNotNullTo null
            val owner = crewSpaces[crew] ?: return@mapNotNullTo null
            if (owner in survivingSpaces) terminal.address else null
        }
        for (i in spaces.indices) {
            val space = spaces[i]
            if (space.id == CoreStructure.UNFILED_ID) continue
            val filtered = space.tabs.filterNot { tab ->
                val root = tab.root as? CoreNode.Terminal ?: return@filterNot false
                tab.id !in persistedTabs &&
                    tab.isUntouchedLoose &&
                    root.address !in claimedCrewTerminals
            }
            if (filtered.size != space.tabs.size) {
                spaces[i] = space.copy(tabs = filtered)
            }
        }
        val crewOwners = crewSpaces.values.toSet()
        val shown = visibleBefore.mapTo(HashSet()) { it.id }
        spaces.removeAll { space ->
            space.tabs.isEmpty() &&
                space.id != CoreStructure.UNFILED_ID &&
                space.id !in crewOwners &&
                space.id !in shown
        }
    }

    fun giveAppTabIds(
        spaces: MutableList<CoreSpace>,
        visibleBefore: List<CoreSpace>,
    ): Map<String, String> {
        val stored = visibleBefore.flatMapTo(HashSet()) { space -> space.tabs.map { it.id } }
        val renamed = LinkedHashMap<String, String>()
        for (sIdx in spaces.indices) {
            val space = spaces[sIdx]
            if (space.id == CoreStructure.UNFILED_ID) continue
            var changed = false
            val updatedTabs = space.tabs.map { tab ->
                val needsId = tab.id !in stored && tab.terminals.any { tab.id == "tab-$it" }
                if (!needsId) return@map tab
                val nextId = newTabId()
                renamed[tab.id] = nextId
                changed = true
                tab.copy(id = nextId)
            }
            if (changed) spaces[sIdx] = space.copy(tabs = updatedTabs)
        }
        return renamed
    }

    fun encodeSharedDocuments(
        spacesInput: List<CoreSpace>,
        visibleBefore: List<CoreSpace>,
        previousAppDoc: JsonElement?,
        previousMetadataDoc: JsonElement?,
        worktrees: Map<String, String>,
        crewSpaces: Map<String, String>,
        openTerminals: Set<String>,
        terminals: List<CoreSession.Terminal> = emptyList(),
    ): EncodedDocuments {
        if (!CoreStructure.isReadable(previousAppDoc)) throw CoreLayoutRefusalException.unreadable()

        val spaces = spacesInput.toMutableList()
        leaveOutTransientLooseTabs(spaces, visibleBefore, terminals, crewSpaces)
        val renamedTabs = giveAppTabIds(spaces, visibleBefore)

        val survivingIds = spaces.mapTo(HashSet()) { it.id }
        val prevMetaObj = obj(previousMetadataDoc)
        val prevSchema = prevMetaObj?.get("schema")?.let(::intValue)
        val unsupportedMetaSchema = previousMetadataDoc != null && (
            prevMetaObj == null || (prevSchema != null && prevSchema != CoreStructure.SHARED_SCHEMA)
        )
        val metadataMap = if (unsupportedMetaSchema) {
            (prevMetaObj ?: JsonObject(emptyMap())).toMutableMap()
        } else {
            (prevMetaObj?.toMutableMap() ?: LinkedHashMap()).apply {
                this["schema"] = JsonPrimitive(CoreStructure.SHARED_SCHEMA)
            }
        }
        val keptCrew = crewSpaces.filterValues { it in survivingIds }
        val keptWorktrees = worktrees.filterKeys { it in survivingIds }
        if (!unsupportedMetaSchema) {
            if (keptCrew.isNotEmpty()) {
                metadataMap["crewSpaces"] = JsonObject(keptCrew.mapValues { JsonPrimitive(it.value) })
            } else {
                metadataMap.remove("crewSpaces")
            }
            if (keptWorktrees.isNotEmpty()) {
                metadataMap["worktrees"] = JsonObject(keptWorktrees.mapValues { JsonPrimitive(it.value) })
            } else {
                metadataMap.remove("worktrees")
            }
        }

        val elsewhere = HashSet<String>()
        val unfiledIndex = spaces.indexOfFirst { it.id == CoreStructure.UNFILED_ID }
        if (unfiledIndex >= 0) {
            val unfiled = spaces[unfiledIndex]
            if (CoreStructure.hasSpace(CoreStructure.UNFILED_ID, previousAppDoc)) {
                val stored = visibleBefore.flatMapTo(HashSet()) { it.tabs.map { tab -> tab.id } }
                val keptTabs = unfiled.tabs.filterNot { it.isUntouchedLoose && it.id !in stored }
                spaces[unfiledIndex] = unfiled.copy(tabs = keptTabs)
                if (!unsupportedMetaSchema) metadataMap.remove("unfiled")
            } else {
                elsewhere.addAll(unfiled.terminals)
                spaces.removeAt(unfiledIndex)
                if (!unsupportedMetaSchema) {
                    val encodedUnfiled = encodeUnfiled(unfiled)
                    if (encodedUnfiled != null) metadataMap["unfiled"] = encodedUnfiled
                    else metadataMap.remove("unfiled")
                }
            }
        } else if (!unsupportedMetaSchema) {
            metadataMap.remove("unfiled")
        }

        val appDoc = encodeAppDocument(
            spaces = spaces,
            visibleBefore = visibleBefore,
            previous = previousAppDoc,
            crewSpaces = keptCrew,
            openTerminals = openTerminals,
            elsewhere = elsewhere,
        )
        return EncodedDocuments(
            appDoc = appDoc,
            metadataDoc = JsonObject(metadataMap),
            renamedTabs = renamedTabs,
            writeMetadata = !unsupportedMetaSchema,
        )
    }

    private fun encodeUnfiled(unfiled: CoreSpace): JsonObject? {
        val renamed = unfiled.name != "Unfiled"
        if (!renamed && unfiled.tabs.none { !it.isUntouchedLoose }) return null
        val map = LinkedHashMap<String, JsonElement>()
        map["tabs"] = JsonArray(unfiled.tabs.map { tab ->
            val tabMap = LinkedHashMap<String, JsonElement>()
            tabMap["id"] = JsonPrimitive(tab.id)
            tabMap["root"] = encodeWoolooNode(
                tab.root ?: CoreNode.Terminal(tab.terminals.first()),
            )
            if (tab.explicitlyFiled) tabMap["explicitlyFiled"] = JsonPrimitive(true)
            tab.name?.let { tabMap["name"] = JsonPrimitive(it) }
            JsonObject(tabMap)
        })
        if (renamed) map["name"] = JsonPrimitive(unfiled.name)
        return JsonObject(map)
    }

    private fun encodeWoolooNode(node: CoreNode): JsonObject = when (node) {
        is CoreNode.Terminal -> JsonObject(mapOf("terminal" to JsonPrimitive(node.address)))
        is CoreNode.Split -> JsonObject(
            mapOf(
                "split" to JsonPrimitive(if (node.direction == SplitDirection.RIGHT) "right" else "down"),
                "ratio" to JsonPrimitive(node.ratio),
                "first" to encodeWoolooNode(node.first),
                "second" to encodeWoolooNode(node.second),
            ),
        )
    }

    fun setPaneTitle(title: String, terminal: String, appDoc: JsonObject): Pair<JsonObject, Boolean> {
        val trimmed = title.trim()
        var found = false

        fun visit(element: JsonElement): JsonElement {
            val node = obj(element) ?: return element
            val map = node.toMutableMap()
            if (blockTerminal(node) == terminal) {
                if (trimmed.isEmpty()) map.remove("title") else map["title"] = JsonPrimitive(trimmed)
                found = true
            }
            arr(node["children"])?.let { children ->
                map["children"] = JsonArray(children.map(::visit))
            }
            return JsonObject(map)
        }

        val spaces = arr(appDoc["spaces"]) ?: return appDoc to false
        val nextSpaces = spaces.map { spaceEl ->
            val space = obj(spaceEl) ?: return@map spaceEl
            val tabs = arr(space["tabs"]) ?: return@map spaceEl
            val nextTabs = tabs.map { tabEl ->
                val tab = obj(tabEl) ?: return@map tabEl
                val root = tab["root"] ?: return@map tabEl
                val tabMap = tab.toMutableMap()
                tabMap["root"] = visit(root)
                JsonObject(tabMap)
            }
            val spaceMap = space.toMutableMap()
            spaceMap["tabs"] = JsonArray(nextTabs)
            JsonObject(spaceMap)
        }
        val nextDoc = appDoc.toMutableMap()
        nextDoc["spaces"] = JsonArray(nextSpaces)
        return JsonObject(nextDoc) to found
    }

    private fun encodeAppDocument(
        spaces: List<CoreSpace>,
        visibleBefore: List<CoreSpace>,
        previous: JsonElement?,
        crewSpaces: Map<String, String>,
        openTerminals: Set<String>,
        elsewhere: Set<String>,
    ): JsonObject {
        if (!CoreStructure.isReadable(previous)) throw CoreLayoutRefusalException.unreadable()
        val rootMap = obj(previous)?.toMutableMap() ?: LinkedHashMap()
        val previousSpaces = arr(rootMap["spaces"]).orEmpty()

        val previousSpacesById = LinkedHashMap<String, JsonObject>()
        val previousTabsById = LinkedHashMap<String, JsonObject>()
        val paneBlocks = LinkedHashMap<String, JsonObject>()

        for (entry in previousSpaces) {
            val spaceObj = obj(entry) ?: continue
            string(spaceObj["id"])?.let { previousSpacesById[it] = spaceObj }
            for (tabEl in arr(spaceObj["tabs"]).orEmpty()) {
                val tabObj = obj(tabEl) ?: continue
                string(tabObj["id"])?.let { previousTabsById[it] = tabObj }
                collectPaneBlocks(tabObj["root"], paneBlocks)
            }
        }

        val visibleBeforeById = visibleBefore.associateBy { it.id }
        val visibleBeforeTabsById = LinkedHashMap<String, CoreTab>()
        for (space in visibleBefore) {
            for (tab in space.tabs) visibleBeforeTabsById[tab.id] = tab
        }

        val placed = spaces.flatMapTo(HashSet()) { it.terminals }.apply { addAll(elsewhere) }
        val placedTabs = spaces.flatMapTo(HashSet()) { space -> space.tabs.map { it.id } }

        fun keepingLeftovers(tabs: List<JsonElement>): Pair<List<JsonElement>, Set<String>> {
            val kept = HashSet<String>()
            val result = tabs.map { entry ->
                val tab = obj(entry) ?: return@map entry
                val id = string(tab["id"]) ?: return@map entry
                if (id in placedTabs) return@map entry
                val shown = visibleBeforeTabsById[id] ?: return@map entry
                if (shown.terminals.none { it in placed }) return@map entry
                val root = obj(tab["root"]) ?: return@map entry
                val gone = nodeTerminals(root).filter { addr ->
                    addr in shown.terminals || (addr !in placed && '/' !in addr && addr !in openTerminals)
                }.toSet()
                val rest = removingFromRoot(gone, root, id)
                if (!holdsContent(rest)) return@map entry
                kept.add(id)
                val updated = tab.toMutableMap()
                updated["root"] = rest
                JsonObject(updated)
            }
            return result to kept
        }

        val encodedSpaces = ArrayList<JsonObject>()
        for (space in spaces) {
            val prevSpace = previousSpacesById[space.id]
            val spaceMap = prevSpace?.toMutableMap() ?: LinkedHashMap()
            spaceMap["id"] = JsonPrimitive(space.id)

            val storedMeta = prevSpace?.let { CoreStructure.spaceMetadata(it) }
            val nameChanged = storedMeta == null ||
                storedMeta.automaticName != space.automaticName ||
                (!space.automaticName && storedMeta.name != space.name)
            if (nameChanged) {
                spaceMap["name"] = JsonPrimitive(if (space.automaticName) "" else space.name)
            }
            space.folder?.let { spaceMap["folder"] = JsonPrimitive(it) }

            val encodedTabs = space.tabs.map { tab ->
                val prevTab = previousTabsById[tab.id]
                val tabMap = prevTab?.toMutableMap() ?: LinkedHashMap()
                tabMap["id"] = JsonPrimitive(tab.id)
                val prevName = prevTab?.let { string(it["name"])?.takeIf { n -> n.isNotEmpty() && n.length <= 512 } }
                if (prevTab == null || prevName != tab.name) {
                    tabMap["name"] = JsonPrimitive(tab.name ?: "")
                }
                val targetRoot = tab.root ?: CoreNode.Terminal(tab.terminals.first())
                val prevRootEl = prevTab?.get("root")
                val beforeTab = visibleBeforeTabsById[tab.id]
                val beforeRoot = beforeTab?.root ?: beforeTab?.terminals?.firstOrNull()?.let(CoreNode::Terminal)
                tabMap["root"] = when {
                    prevRootEl != null && beforeRoot == targetRoot -> prevRootEl
                    prevRootEl is JsonObject -> {
                        if (beforeRoot != null) {
                            editing(prevRootEl, tab.id, beforeRoot, targetRoot, placed, openTerminals, paneBlocks)
                        } else {
                            if (holdsContent(prevRootEl)) throw CoreLayoutRefusalException.unsupported()
                            encodeRoot(targetRoot, tab.id, paneBlocks)
                        }
                    }
                    else -> encodeRoot(targetRoot, tab.id, paneBlocks)
                }
                JsonObject(tabMap)
            }

            val prevTabs = arr(prevSpace?.get("tabs")).orEmpty()
            val beforeTabs = visibleBeforeById[space.id]?.tabs.orEmpty()
            val (leftoverTabs, keptIds) = keepingLeftovers(prevTabs)
            val managedTabIds = (beforeTabs.map { it.id } + space.tabs.map { it.id }).toSet() - keptIds
            val mergedTabs = mergePreservedSlots(leftoverTabs, encodedTabs, managedTabIds)
            if (mergedTabs.isEmpty() && space.id !in crewSpaces.values) continue
            spaceMap["tabs"] = JsonArray(mergedTabs)
            encodedSpaces += JsonObject(spaceMap)
        }

        val managedSpaceIds = (visibleBefore.map { it.id } + spaces.map { it.id }).toMutableSet()
        val remainingIds = spaces.mapTo(HashSet()) { it.id }
        val previousEntries = previousSpaces.map { entry ->
            val space = obj(entry) ?: return@map entry
            val id = string(space["id"]) ?: return@map entry
            if (id in remainingIds) return@map entry
            val shown = visibleBeforeById[id] ?: return@map entry
            if (shown.terminals.none { it in placed }) return@map entry
            val (leftoverTabs, keptIds) = keepingLeftovers(arr(space["tabs"]).orEmpty())
            val gone = shown.tabs.mapTo(HashSet()) { it.id } - keptIds
            val tabs = leftoverTabs.filter { tabEl ->
                val tabId = string(obj(tabEl)?.get("id"))
                tabId == null || tabId !in gone
            }
            if (tabs.isEmpty()) return@map entry
            managedSpaceIds.remove(id)
            val spaceMap = space.toMutableMap()
            spaceMap["tabs"] = JsonArray(tabs)
            JsonObject(spaceMap)
        }

        rootMap["spaces"] = JsonArray(mergePreservedSlots(previousEntries, encodedSpaces, managedSpaceIds))
        return JsonObject(rootMap)
    }

    private fun mergePreservedSlots(
        previous: List<JsonElement>,
        encoded: List<JsonObject>,
        managedIds: Set<String>,
    ): List<JsonElement> {
        val result = ArrayList<JsonElement>(previous.size + encoded.size)
        var next = 0
        for (entry in previous) {
            val id = string(obj(entry)?.get("id"))
            if (id != null && id in managedIds) {
                if (next < encoded.size) {
                    result += encoded[next++]
                }
            } else {
                result += entry
            }
        }
        while (next < encoded.size) {
            result += encoded[next++]
        }
        return result
    }

    private fun collectPaneBlocks(element: JsonElement?, result: MutableMap<String, JsonObject>) {
        val node = obj(element) ?: return
        if (string(node["type"]) == "block") {
            val terminal = nodeTerminal(node)
            if (terminal != null) {
                val block = node.toMutableMap().apply { remove("floating") }
                result[terminal] = JsonObject(block)
            }
        }
        arr(node["children"])?.forEach { collectPaneBlocks(it, result) }
        for (floatEl in arr(node["floating"]).orEmpty()) {
            val floatObj = obj(floatEl) ?: continue
            val terminal = nodeTerminal(floatObj) ?: continue
            if (terminal in result) continue
            val content = floatObj["content"] ?: continue
            val block = LinkedHashMap<String, JsonElement>()
            floatObj["id"]?.let { block["id"] = it }
            block["type"] = JsonPrimitive("block")
            block["content"] = content
            result[terminal] = JsonObject(block)
        }
    }

    private fun encodeRoot(node: CoreNode, tabId: String, paneBlocks: Map<String, JsonObject>): JsonObject =
        when (node) {
            is CoreNode.Terminal -> JsonObject(
                mapOf(
                    "id" to JsonPrimitive(tabId),
                    "type" to JsonPrimitive("row"),
                    "children" to JsonArray(listOf(encodeBlock(node.address, weight = null, paneBlocks = paneBlocks))),
                ),
            )
            is CoreNode.Split -> JsonObject(
                mapOf(
                    "id" to JsonPrimitive(tabId),
                    "type" to JsonPrimitive(containerType(node.direction)),
                    "children" to JsonArray(
                        listOf(
                            encodeChild(node.first, node.ratio, paneBlocks),
                            encodeChild(node.second, 1.0 - node.ratio, paneBlocks),
                        ),
                    ),
                ),
            )
        }

    private fun encodeChild(node: CoreNode, weight: Double, paneBlocks: Map<String, JsonObject>): JsonObject =
        when (node) {
            is CoreNode.Terminal -> encodeBlock(node.address, weight, paneBlocks)
            is CoreNode.Split -> JsonObject(
                mapOf(
                    "id" to JsonPrimitive(newNodeId()),
                    "type" to JsonPrimitive(containerType(node.direction)),
                    "size" to JsonObject(mapOf("weight" to JsonPrimitive(weight))),
                    "children" to JsonArray(
                        listOf(
                            encodeChild(node.first, node.ratio, paneBlocks),
                            encodeChild(node.second, 1.0 - node.ratio, paneBlocks),
                        ),
                    ),
                ),
            )
        }

    private fun encodeBlock(
        address: String,
        weight: Double?,
        paneBlocks: Map<String, JsonObject>,
    ): JsonObject {
        val block = paneBlocks[address]?.toMutableMap() ?: LinkedHashMap()
        if (string(block["id"]).isNullOrEmpty()) block["id"] = JsonPrimitive(newPaneId())
        block["type"] = JsonPrimitive("block")
        val content = obj(block["content"])?.toMutableMap() ?: LinkedHashMap()
        content["terminal"] = JsonPrimitive(address)
        block["content"] = JsonObject(content)
        if (weight != null) {
            val size = obj(block["size"])?.toMutableMap() ?: LinkedHashMap()
            size.remove("px")
            size["weight"] = JsonPrimitive(weight)
            block["size"] = JsonObject(size)
        } else {
            val size = obj(block["size"])?.toMutableMap()
            if (size != null) {
                size.remove("weight")
                if (size.isEmpty()) block.remove("size") else block["size"] = JsonObject(size)
            }
        }
        return JsonObject(block)
    }

    private data class Placement(
        val sibling: String,
        val direction: SplitDirection,
        val ratio: Double,
        val newFirst: Boolean,
    )

    private fun placement(terminal: String, tree: CoreNode): Placement? {
        val split = tree as? CoreNode.Split ?: return null
        if (split.first == CoreNode.Terminal(terminal) && split.second is CoreNode.Terminal) {
            return Placement(split.second.address, split.direction, split.ratio, newFirst = true)
        }
        if (split.second == CoreNode.Terminal(terminal) && split.first is CoreNode.Terminal) {
            return Placement(split.first.address, split.direction, split.ratio, newFirst = false)
        }
        return placement(terminal, split.first) ?: placement(terminal, split.second)
    }

    private fun sameShape(a: CoreNode?, b: CoreNode?): Boolean = when {
        a == null && b == null -> true
        a is CoreNode.Terminal && b is CoreNode.Terminal -> a.address == b.address
        a is CoreNode.Split && b is CoreNode.Split ->
            a.direction == b.direction && sameShape(a.first, b.first) && sameShape(a.second, b.second)
        else -> false
    }

    private fun editing(
        root: JsonObject,
        tabId: String,
        before: CoreNode,
        after: CoreNode,
        placed: Set<String>,
        openTerminals: Set<String>,
        paneBlocks: Map<String, JsonObject>,
    ): JsonObject {
        val old = before.terminals().toSet()
        val new = after.terminals().toSet()
        fun rest(tree: CoreNode, moved: String?): CoreNode? =
            tree.filtered { it in old && it in new && it != moved }

        var moved: String? = null
        if (!sameShape(rest(before, null), rest(after, null))) {
            moved = after.terminals().firstOrNull { addr ->
                addr in old &&
                    placement(addr, after) != null &&
                    sameShape(rest(before, addr), rest(after, addr))
            } ?: throw CoreLayoutRefusalException.unsupported()
        }

        val gone = nodeTerminals(root).filter { addr ->
            addr == moved || (addr !in new && (addr in old || (addr !in placed && '/' !in addr && addr !in openTerminals)))
        }.toSet()
        var result = removingFromRoot(gone, root, tabId)

        val waiting = ArrayList<String>()
        for (addr in after.terminals()) {
            if ((addr !in old || addr == moved) && addr !in waiting) {
                waiting += addr
            }
        }
        while (waiting.isNotEmpty()) {
            val index = waiting.indexOfFirst { addr ->
                val place = placement(addr, after)
                place != null && place.sibling !in waiting
            }
            if (index < 0) throw CoreLayoutRefusalException.unsupported()
            val addr = waiting.removeAt(index)
            val place = placement(addr, after) ?: throw CoreLayoutRefusalException.unsupported()
            val weight = if (place.newFirst) place.ratio else 1.0 - place.ratio
            val block = encodeBlock(addr, weight = weight, paneBlocks = paneBlocks)
            result = inserting(block, place, result, tabId)
        }
        return result
    }

    private fun inserting(
        block: JsonObject,
        place: Placement,
        root: JsonObject,
        tabId: String,
    ): JsonObject {
        fun pair(pane: JsonObject): List<JsonElement> {
            val paneMap = pane.toMutableMap()
            paneMap["size"] = JsonObject(mapOf("weight" to JsonPrimitive(if (place.newFirst) 1.0 - place.ratio else place.ratio)))
            val updatedPane = JsonObject(paneMap)
            return if (place.newFirst) listOf(block, updatedPane) else listOf(updatedPane, block)
        }

        fun split(node: JsonObject): JsonObject? {
            val children = arr(node["children"])?.toMutableList() ?: return null
            val nodeMap = node.toMutableMap()
            for (index in children.indices) {
                val child = obj(children[index]) ?: continue
                if (string(child["type"]) == "block" && nodeTerminal(child) == place.sibling) {
                    if (children.size == 1 && string(node["type"]) in listOf("row", "column") && !hasFixedSize(child)) {
                        nodeMap["type"] = JsonPrimitive(containerType(place.direction))
                        nodeMap["children"] = JsonArray(pair(child))
                    } else {
                        val container = LinkedHashMap<String, JsonElement>()
                        container["id"] = JsonPrimitive(newNodeId())
                        container["type"] = JsonPrimitive(containerType(place.direction))
                        container["children"] = JsonArray(pair(child))
                        child["size"]?.let { container["size"] = it }
                        children[index] = JsonObject(container)
                        nodeMap["children"] = JsonArray(children)
                    }
                    return JsonObject(nodeMap)
                }
                val found = split(child)
                if (found != null) {
                    children[index] = found
                    nodeMap["children"] = JsonArray(children)
                    return JsonObject(nodeMap)
                }
            }
            return null
        }

        if (string(root["type"]) == "block" && nodeTerminal(root) == place.sibling) {
            val paneMap = root.toMutableMap()
            if (string(paneMap["id"]).let { it.isNullOrEmpty() || it == tabId }) {
                paneMap["id"] = JsonPrimitive(newPaneId())
            }
            return JsonObject(
                mapOf(
                    "id" to JsonPrimitive(tabId),
                    "type" to JsonPrimitive(containerType(place.direction)),
                    "children" to JsonArray(pair(JsonObject(paneMap))),
                ),
            )
        }
        return split(root) ?: throw if (place.sibling in nodeTerminals(root)) {
            CoreLayoutRefusalException.floating()
        } else {
            CoreLayoutRefusalException.unsupported()
        }
    }

    private fun removingFromRoot(gone: Set<String>, root: JsonObject, tabId: String): JsonObject {
        if (string(root["type"]) == "block" && nodeTerminal(root) in gone) {
            val map = LinkedHashMap<String, JsonElement>()
            map["id"] = JsonPrimitive(tabId)
            map["type"] = JsonPrimitive("row")
            map["children"] = JsonArray(emptyList())
            removing(gone, root)["floating"]?.let { map["floating"] = it }
            return JsonObject(map)
        }
        return removing(gone, root)
    }

    private fun removing(gone: Set<String>, node: JsonObject): JsonObject {
        val nodeMap = node.toMutableMap()
        val oldFloating = arr(node["floating"]).orEmpty()
        val floating = oldFloating.filterNot { nodeTerminal(obj(it)) in gone }.toMutableList()
        var floatingChanged = floating.size != oldFloating.size

        arr(node["children"])?.let { children ->
            val type = string(node["type"])
            val isStack = type == "stack"
            val sharesSpace = type == "row" || type == "column"
            val result = ArrayList<JsonElement>()
            var carried = 0.0
            for (childEl in children) {
                val childObj = obj(childEl)
                if (childObj == null) {
                    result += childEl
                    continue
                }
                val pruned = removing(gone, childObj)
                if (string(childObj["type"]) == "block" && nodeTerminal(childObj) in gone) {
                    val over = arr(pruned["floating"]).orEmpty()
                    if (over.isNotEmpty()) {
                        floating += over
                        floatingChanged = true
                    }
                    if (!sharesSpace || hasFixedSize(childObj)) {
                        carried = 0.0
                    } else if (result.isNotEmpty()) {
                        result[result.lastIndex] = adding(weight(childObj), result.last())
                    } else {
                        carried += weight(childObj)
                    }
                    continue
                }
                val kids = arr(pruned["children"])
                if (!isStack && isPlain(pruned) && pruned != childObj && kids != null) {
                    if (kids.isEmpty()) continue
                    if (kids.size == 1) {
                        val only = obj(kids[0])
                        if (only != null && !hasFixedSize(only)) {
                            val onlyMap = only.toMutableMap()
                            val prunedSize = pruned["size"]
                            if (prunedSize != null) onlyMap["size"] = prunedSize else onlyMap.remove("size")
                            result += adding(carried, JsonObject(onlyMap))
                            carried = 0.0
                            continue
                        }
                    }
                }
                result += adding(carried, pruned)
                carried = 0.0
            }
            nodeMap["children"] = JsonArray(result)
            val ids = result.map { string(obj(it)?.get("id")) }
            val active = string(node["active"])
            if (isStack && active != null && active !in ids && ids.isNotEmpty()) {
                val prevIdx = children.indexOfFirst { string(obj(it)?.get("id")) == active }
                if (prevIdx >= 0) {
                    val fallback = ids[minOf(prevIdx, ids.size - 1)]
                    if (fallback != null) nodeMap["active"] = JsonPrimitive(fallback)
                }
            }
        }
        if (floatingChanged) {
            if (floating.isEmpty()) nodeMap.remove("floating") else nodeMap["floating"] = JsonArray(floating)
        }
        return JsonObject(nodeMap)
    }

    private fun adding(share: Double, value: JsonElement): JsonElement {
        if (share <= 0.0) return value
        val node = obj(value) ?: return value
        if (hasFixedSize(node)) return value
        val nodeMap = node.toMutableMap()
        val size = obj(node["size"])?.toMutableMap() ?: LinkedHashMap()
        size["weight"] = JsonPrimitive(weight(node) + share)
        nodeMap["size"] = JsonObject(size)
        return JsonObject(nodeMap)
    }

    private fun hasFixedSize(node: JsonObject): Boolean =
        obj(node["size"])?.get("px")?.let { it !is JsonNull } == true

    private fun isPlain(node: JsonObject): Boolean {
        val type = string(node["type"])
        return (type == "row" || type == "column") &&
            node.keys.all { it in setOf("id", "type", "children", "size") }
    }

    private fun holdsContent(node: JsonObject): Boolean {
        val type = string(node["type"])
        if (type == "block" || arr(node["floating"])?.isNotEmpty() == true) return true
        val children = arr(node["children"])
        if (children != null) {
            return children.any { child -> obj(child)?.let(::holdsContent) ?: true }
        }
        return type !in setOf("row", "column", "stack")
    }

    private fun weight(node: JsonObject): Double =
        doubleValue(obj(node["size"])?.get("weight"))?.takeIf { it.isFinite() && it > 0.0 } ?: 1.0

    private fun containerType(direction: SplitDirection): String =
        if (direction == SplitDirection.RIGHT) "row" else "column"

    private fun blockTerminal(node: JsonObject): String? =
        if (string(node["type"]) == "block") nodeTerminal(node) else null

    private fun nodeTerminal(node: JsonObject?): String? =
        node?.let { string(obj(it["content"])?.get("terminal")) }

    private fun nodeTerminals(node: JsonObject): List<String> {
        val result = ArrayList<String>()
        nodeTerminal(node)?.let(result::add)
        arr(node["children"])?.forEach { obj(it)?.let { c -> result += nodeTerminals(c) } }
        arr(node["floating"])?.forEach { obj(it)?.let { f -> nodeTerminal(f)?.let(result::add) } }
        return result
    }

    private fun obj(element: JsonElement?): JsonObject? = element as? JsonObject
    private fun arr(element: JsonElement?): JsonArray? = element as? JsonArray
    private fun string(element: JsonElement?): String? = (element as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun doubleValue(element: JsonElement?): Double? =
        (element as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
    private fun intValue(element: JsonElement?): Int? =
        (element as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
}
