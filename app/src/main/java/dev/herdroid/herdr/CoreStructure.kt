package dev.herdroid.herdr

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
}

data class CoreTab(
    val id: String,
    val name: String?,
    val terminals: List<String>,
    val root: CoreNode? = null,
)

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
 * Defensive read-only parser and reconciler for the official `herdr-app` layout document and
 * companion `wooloo-shared` metadata stored in `herdr-core`.
 */
object CoreStructure {
    const val HERDR_APP_DOC = "herdr-app"
    const val WOOLOO_SHARED_DOC = "wooloo-shared"
    const val SHARED_SCHEMA = 1
    const val HERDR_SPACE_LABEL = "herdr.space"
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

    internal fun lastPathComponent(path: String): String {
        val trimmed = path.trimEnd('/')
        return if (trimmed.isEmpty()) "/" else trimmed.substringAfterLast('/')
    }

    fun spaceMetadata(spaceObj: JsonObject): SpaceMeta {
        val folder = string(spaceObj["folder"])?.takeIf { it.startsWith("/") && it.length <= MAX_PATH_LENGTH }
        val explicitName = string(spaceObj["name"])?.takeIf { it.isNotEmpty() && it.length <= MAX_NAME_LENGTH }
        val fallback = folder?.let(::lastPathComponent) ?: "Herdr"
        return SpaceMeta(
            name = explicitName ?: fallback,
            folder = folder,
            automaticName = explicitName == null,
        )
    }

    fun parseHerdrAppSpaces(document: JsonElement?, live: Set<String>): List<CoreSpace> {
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
                val root = parseNode(tabObj["root"], live, used, 0) ?: continue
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
        used: MutableSet<String>,
        depth: Int,
    ): CoreNode? {
        if (depth >= MAX_DEPTH || used.size >= MAX_TERMINALS) return null
        val nodeObj = obj(node) ?: return null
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
                    val tree = parseNode(childObj, live, used, depth + 1) ?: continue
                    val weight = doubleValue(obj(childObj["size"])?.get("weight"))
                        ?.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
                    weighted += tree to weight
                }
                val direction = if (string(nodeObj["type"]) == "column") SplitDirection.DOWN else SplitDirection.RIGHT
                combine(weighted, 0, weighted.size, direction)?.let { parts += it }
            }
        }
        arr(nodeObj["floating"])?.take(MAX_CHILDREN)?.forEach { floatEntry ->
            val terminal = string(obj(obj(floatEntry)?.get("content"))?.get("terminal"))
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

    fun reconcileShared(
        appDoc: JsonElement?,
        metadataDoc: JsonElement?,
        terminals: List<CoreSession.Terminal>,
    ): CoreArrangement {
        val live = terminals.filter { it.state == "live" && !it.address.contains("/") }
        val alive = live.mapTo(HashSet()) { it.address }
        val byAddress = live.associateBy { it.address }

        val spaces = parseHerdrAppSpaces(appDoc, alive).mapTo(ArrayList()) { space ->
            MutableSpace(space.id, space.name, space.folder, space.automaticName, space.tabs.toMutableList())
        }
        val rawCrewSpaces = decodeSharedMetadata(metadataDoc, validSpaceIds = null).crewSpaces

        val rawAppSpacesById = LinkedHashMap<String, JsonObject>()
        arr(obj(appDoc)?.get("spaces"))?.take(MAX_SPACES)?.forEach { entry ->
            val spaceObj = obj(entry) ?: return@forEach
            val id = string(spaceObj["id"])?.takeIf { it.isNotEmpty() && it.length <= MAX_ID_LENGTH } ?: return@forEach
            rawAppSpacesById.putIfAbsent(id, spaceObj)
        }

        val filedInApp = spaces.flatMapTo(HashSet()) { s -> s.tabs.flatMap { it.terminals } }
        val incomingCrew = HashMap<String, String>()
        for (terminal in live) {
            if (terminal.address in filedInApp) continue
            if (CREW_CORE_LABEL in terminal.labels) {
                val crew = terminal.labels[HERDR_SPACE_LABEL] ?: continue
                val owner = rawCrewSpaces[crew] ?: continue
                incomingCrew[terminal.address] = owner
            }
        }

        for (terminal in live) {
            if (terminal.address in filedInApp) continue
            val wanted = incomingCrew[terminal.address]
                ?: terminal.labels[HERDR_SPACE_LABEL]
                ?: terminal.labels[WOOLOO_SPACE_LABEL]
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
                else -> {
                    val unfiled = spaces.firstOrNull { it.id == UNFILED_ID }
                    if (unfiled != null) {
                        unfiled.tabs += tab
                    } else {
                        spaces += MutableSpace(
                            id = UNFILED_ID,
                            name = "Unfiled",
                            folder = null,
                            automaticName = false,
                            tabs = mutableListOf(tab),
                        )
                    }
                }
            }
        }

        val survivingIds = spaces.mapTo(HashSet()) { it.id }
        val metadata = decodeSharedMetadata(metadataDoc, validSpaceIds = survivingIds)

        val resolvedSpaces = spaces.map { space ->
            val resolvedName = if (space.automaticName && space.id !in metadata.worktrees) {
                val firstDir = space.tabs.firstOrNull()?.terminals?.firstOrNull()?.let { byAddress[it]?.currentDirectory }
                firstDir?.let(::lastPathComponent) ?: space.name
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
            crewSpaces = metadata.crewSpaces,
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

    private fun obj(element: JsonElement?): JsonObject? = element as? JsonObject

    private fun arr(element: JsonElement?): JsonArray? = element as? JsonArray

    private fun string(element: JsonElement?): String? =
        (element as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun intValue(element: JsonElement?): Int? =
        (element as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

    private fun doubleValue(element: JsonElement?): Double? =
        (element as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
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
        )
        for ((tabIndex, tab) in space.tabs.withIndex()) {
            val addresses = tab.terminals
            val first = addresses.firstOrNull()?.let { byAddress[it] }
            tabs += TabInfo(
                tabId = tab.id,
                workspaceId = space.id,
                number = tabIndex + 1,
                label = tab.name ?: "${tabIndex + 1}",
                focused = tabIndex == 0,
                paneCount = addresses.size,
                agentStatus = rollup(addresses),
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
                val explicitName = terminal?.name?.takeIf { it.isNotBlank() }
                    ?: terminal?.labels?.get("wooloo.name")?.takeIf { it.isNotBlank() }
                    ?: terminal?.labels?.get("crew.agent")?.takeIf { it.isNotBlank() }
                val displayAgent = terminal?.labels?.get("wooloo.name")?.takeIf { it.isNotEmpty() } ?: terminal?.status?.app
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
    )
}
