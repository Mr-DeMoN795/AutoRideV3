package com.example.service

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import com.example.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Collections
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal const val MAX_JEENY_DIAGNOSTIC_TREE_NODES = 512

internal data class JeenyAccessibilityNodeSnapshot(
    val index: Int,
    val depth: Int,
    val packageName: String?,
    val className: String?,
    val viewIdResourceName: String?,
    val text: String?,
    val contentDescription: String?,
    val boundsInScreen: String,
    val visibleToUser: Boolean,
    val enabled: Boolean,
    val clickable: Boolean,
    val longClickable: Boolean,
    val focusable: Boolean,
    val focused: Boolean,
    val selected: Boolean,
    val scrollable: Boolean,
    val checkable: Boolean,
    val checked: Boolean,
    val childCount: Int,
    val paneTitle: String?,
    val stateDescription: String?,
    val tooltipText: String?,
    val actionList: List<String>
)

internal data class JeenyAccessibilityTreeSnapshot(
    val packageName: String,
    val capturedAtMs: Long,
    val nodes: List<JeenyAccessibilityNodeSnapshot>,
    val truncated: Boolean
)

/** DEBUG-only, in-memory, latest-only observer of meaningful Jeeny scans. */
internal object JeenyAccessibilityTreeDiagnostics {
    private const val REDACTED = "<REDACTED_PASSWORD>"
    private val lock = Any()
    private val mutableState = MutableStateFlow<JeenyAccessibilityTreeSnapshot?>(null)
    val state: StateFlow<JeenyAccessibilityTreeSnapshot?> = mutableState.asStateFlow()

    val current: JeenyAccessibilityTreeSnapshot?
        get() = mutableState.value

    fun recordIfMeaningful(
        root: AccessibilityNodeInfo,
        acceptFound: Boolean,
        etaFound: Boolean,
        priceFound: Boolean,
        orderContainerFound: Boolean,
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        capturedAtMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (!BuildConfig.DEBUG || (!acceptFound && !etaFound && !priceFound && !orderContainerFound)) {
            return false
        }
        val rawPackage = safely { root.packageName?.toString() }
        if (TaxiTestIdentity.resolveProvider(rawPackage) != TaxiProviderIdentity.JEENY || rawPackage == null) {
            return false
        }

        val pending = ArrayDeque<NodeAtDepth>()
        pending.add(NodeAtDepth(root, 0))
        val captured = ArrayList<JeenyAccessibilityNodeSnapshot>(MAX_JEENY_DIAGNOSTIC_TREE_NODES)
        while (pending.isNotEmpty() && captured.size < MAX_JEENY_DIAGNOSTIC_TREE_NODES) {
            val current = pending.removeLast()
            captured += snapshotNode(current.node, current.depth, captured.size)
            val children = safely {
                getChildren?.invoke(current.node)
                    ?: (0 until current.node.childCount).mapNotNull { current.node.getChild(it) }
            }.orEmpty()
            for (index in children.indices.reversed()) {
                pending.add(NodeAtDepth(children[index], current.depth + 1))
            }
        }

        val snapshot = JeenyAccessibilityTreeSnapshot(
            packageName = rawPackage,
            capturedAtMs = capturedAtMs,
            nodes = Collections.unmodifiableList(captured.toList()),
            truncated = pending.isNotEmpty()
        )
        synchronized(lock) { mutableState.value = snapshot }
        return true
    }

    fun clear() = synchronized(lock) {
        mutableState.value = null
    }

    fun generateReport(snapshot: JeenyAccessibilityTreeSnapshot? = current): String {
        if (snapshot == null) return "AUTO RIDE — JEENY ACCESSIBILITY TREE\nStatus: Not Captured"
        return buildString {
            val captured = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
                .format(Date(snapshot.capturedAtMs))
            appendLine("AUTO RIDE — JEENY ACCESSIBILITY TREE")
            appendLine()
            appendLine("Status: Captured")
            appendLine("Package: ${snapshot.packageName}")
            appendLine("Captured: $captured")
            appendLine("Nodes: ${snapshot.nodes.size}")
            appendLine("Truncated: ${if (snapshot.truncated) "YES" else "NO"}")
            appendLine("Privacy: Accessibility text can contain passenger, location, and trip details. Password fields are redacted.")
            snapshot.nodes.forEach { node ->
                append("  ".repeat(node.depth))
                appendLine("[${node.index}] ${value(node.className)}")
                append("  ".repeat(node.depth + 1))
                appendLine("depth=${node.depth}")
                append("  ".repeat(node.depth + 1))
                appendLine("package=${value(node.packageName)}")
                append("  ".repeat(node.depth + 1))
                appendLine("id=${value(node.viewIdResourceName)}")
                append("  ".repeat(node.depth + 1))
                appendLine("text=${value(node.text)}")
                append("  ".repeat(node.depth + 1))
                appendLine("contentDescription=${value(node.contentDescription)}")
                append("  ".repeat(node.depth + 1))
                appendLine("bounds=${node.boundsInScreen}")
                append("  ".repeat(node.depth + 1))
                appendLine("visible=${node.visibleToUser} enabled=${node.enabled} clickable=${node.clickable} longClickable=${node.longClickable} focusable=${node.focusable} focused=${node.focused} selected=${node.selected} scrollable=${node.scrollable} checkable=${node.checkable} checked=${node.checked} childCount=${node.childCount}")
                append("  ".repeat(node.depth + 1))
                appendLine("paneTitle=${value(node.paneTitle)} stateDescription=${value(node.stateDescription)} tooltipText=${value(node.tooltipText)} actions=${node.actionList.joinToString(prefix = "[", postfix = "]")}")
            }
        }.trimEnd()
    }

    private fun snapshotNode(
        node: AccessibilityNodeInfo,
        depth: Int,
        index: Int
    ): JeenyAccessibilityNodeSnapshot {
        val password = safely(false) { node.isPassword }
        val bounds = Rect()
        safely(Unit) { node.getBoundsInScreen(bounds) }
        val actions = safely(emptyList()) {
            node.actionList.map { action ->
                val label = action.label?.toString()
                if (label.isNullOrEmpty()) action.id.toString() else "${action.id}:$label"
            }
        }
        return JeenyAccessibilityNodeSnapshot(
            index = index,
            depth = depth,
            packageName = safely { node.packageName?.toString() },
            className = safely { node.className?.toString() },
            viewIdResourceName = safely { node.viewIdResourceName },
            text = if (password) REDACTED else safely { node.text?.toString() },
            contentDescription = if (password) REDACTED else safely { node.contentDescription?.toString() },
            boundsInScreen = "[${bounds.left},${bounds.top}][${bounds.right},${bounds.bottom}]",
            visibleToUser = safely(false) { node.isVisibleToUser },
            enabled = safely(false) { node.isEnabled },
            clickable = safely(false) { node.isClickable },
            longClickable = safely(false) { node.isLongClickable },
            focusable = safely(false) { node.isFocusable },
            focused = safely(false) { node.isFocused },
            selected = safely(false) { node.isSelected },
            scrollable = safely(false) { node.isScrollable },
            checkable = safely(false) { node.isCheckable },
            checked = safely(false) { node.isChecked },
            childCount = safely(0) { node.childCount },
            paneTitle = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) safely { node.paneTitle?.toString() } else null,
            stateDescription = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) safely { node.stateDescription?.toString() } else null,
            tooltipText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) safely { node.tooltipText?.toString() } else null,
            actionList = Collections.unmodifiableList(actions.toList())
        )
    }

    private fun value(value: String?): String = value ?: "<null>"

    private inline fun <T> safely(block: () -> T): T? = try {
        block()
    } catch (_: Throwable) {
        null
    }

    private inline fun <T> safely(default: T, block: () -> T): T = try {
        block()
    } catch (_: Throwable) {
        default
    }

    private data class NodeAtDepth(val node: AccessibilityNodeInfo, val depth: Int)
}
