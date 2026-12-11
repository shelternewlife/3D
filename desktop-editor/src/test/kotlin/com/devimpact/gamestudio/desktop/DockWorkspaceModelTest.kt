package com.devimpact.gamestudio.desktop

import org.junit.Assert.*
import org.junit.Test

class DockWorkspaceModelTest {
    private val ids = setOf("hierarchy", "viewport", "properties", "command")

    @Test fun defaultLayoutContainsThreeRealPanels() {
        assertEquals(listOf("hierarchy", "viewport", "properties"), DockWorkspaceModel.allIds(DockWorkspaceModel.defaultLayout().root))
    }

    @Test fun centerDockCreatesTabs() {
        val result = DockWorkspaceModel.dock(DockWorkspaceModel.defaultLayout(), "hierarchy", "viewport", DockZone.CENTER)
        assertTrue(DockWorkspaceModel.allIds(result.root).containsAll(listOf("hierarchy", "viewport")))
    }

    @Test fun edgeDockCreatesHorizontalAndVerticalSplits() {
        val horizontal = DockWorkspaceModel.dock(DockWorkspaceModel.defaultLayout(), "properties", "viewport", DockZone.LEFT)
        assertTrue(containsAxis(horizontal.root, DockAxis.HORIZONTAL))
        val vertical = DockWorkspaceModel.dock(DockWorkspaceModel.defaultLayout(), "properties", "viewport", DockZone.BOTTOM)
        assertTrue(containsAxis(vertical.root, DockAxis.VERTICAL))
    }

    private fun containsAxis(node: DockNode, axis: DockAxis): Boolean = when (node) {
        is DockTabs -> false
        is DockSplit -> node.axis == axis || containsAxis(node.first, axis) || containsAxis(node.second, axis)
    }

    @Test fun floatingCloseAndReopenPreservePanelIdentity() {
        val floated = DockWorkspaceModel.float(DockWorkspaceModel.defaultLayout(), "properties")
        assertTrue(floated.floating.any { it.panelId == "properties" })
        assertFalse(DockWorkspaceModel.allIds(floated.root).contains("properties"))
        val closed = DockWorkspaceModel.close(floated, "properties")
        val reopened = DockWorkspaceModel.reopen(closed, "properties", "viewport")
        assertFalse("properties" in reopened.hiddenPanelIds)
        assertTrue(DockWorkspaceModel.allIds(reopened.root).contains("properties"))
    }

    @Test fun validationRemovesUnknownAndDuplicateIdsAndClampsRatios() {
        val malformed = DockWorkspaceLayout(root = DockSplit(DockAxis.HORIZONTAL,
            DockTabs(listOf("hierarchy", "unknown", "hierarchy"), "unknown"),
            DockTabs(listOf("viewport", "properties"), "properties"), 4f))
        val safe = DockWorkspaceModel.validate(malformed, ids)
        val all = DockWorkspaceModel.allIds(safe.root)
        assertTrue(all.all { it in ids })
        assertEquals(all.size, all.distinct().size)
        assertEquals(.88f, (safe.root as DockSplit).ratio, .0001f)
    }

    @Test fun splitResizeIsBounded() {
        val resized = DockWorkspaceModel.resize(DockWorkspaceModel.defaultLayout().root, emptyList(), -3f) as DockSplit
        assertEquals(.12f, resized.ratio, .0001f)
    }

    @Test fun tabOrderCanBeChangedWithoutLosingMembership() {
        val layout = DockWorkspaceModel.dock(DockWorkspaceModel.defaultLayout(), "hierarchy", "viewport", DockZone.CENTER)
        val reordered = DockWorkspaceModel.moveTab(layout.root, "hierarchy", 1) as DockSplit
        val tabs = reordered.first as DockTabs
        assertEquals(listOf("viewport", "hierarchy"), tabs.panelIds)
    }

    @Test fun newlyRegisteredDiagnosticsPanelIsAddedToSavedWorkspace() {
        val ids = setOf("hierarchy", "viewport", "properties", "diagnostics")
        val restored = DockWorkspaceModel.includeUnplacedPanels(DockWorkspaceModel.defaultLayout(), ids)
        assertTrue(DockWorkspaceModel.allIds(restored.root).contains("diagnostics"))
        assertEquals(1, DockWorkspaceModel.allIds(restored.root).count { it == "diagnostics" })
    }
}
