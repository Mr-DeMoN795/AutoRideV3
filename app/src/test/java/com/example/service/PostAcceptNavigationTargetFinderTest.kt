package com.example.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PostAcceptNavigationTargetFinderTest {

    private fun node(
        text: String? = null,
        description: String? = null,
        pkg: String,
        clickable: Boolean = false,
        enabled: Boolean = true,
        visible: Boolean = true,
        bounds: Rect = Rect(10, 10, 210, 90)
    ): AccessibilityNodeInfo = AccessibilityNodeInfo.obtain().apply {
        this.text = text
        contentDescription = description
        packageName = pkg
        isClickable = clickable
        isEnabled = enabled
        isVisibleToUser = visible
        setBoundsInScreen(bounds)
    }

    private fun link(parent: AccessibilityNodeInfo, child: AccessibilityNodeInfo) {
        Shadows.shadowOf(parent).addChild(child)
    }

    @Test
    fun `fresh Jeeny root with exact Arabic navigation label is accepted`() {
        val pkg = "me.com.easytaxista"
        val root = node(pkg = pkg)
        val target = node(text = "عرض الاتجاهات", pkg = pkg, clickable = true)
        link(root, target)

        val found = PostAcceptNavigationTargetFinder.find(root, pkg, TaxiApp.JEENY)

        assertNotNull(found)
        assertEquals(target, found?.clickNode)
        assertEquals("عرض الاتجاهات", found?.matchedLabel)
    }

    @Test
    fun `fresh Petra root with exact Navigation description is accepted`() {
        val pkg = TaxiAppPolicy.PETRA_RIDE_PACKAGE
        val root = node(pkg = pkg)
        val target = node(description = "Navigation", pkg = pkg, clickable = true)
        link(root, target)

        val found = PostAcceptNavigationTargetFinder.find(root, pkg, TaxiApp.PETRA_RIDE)

        assertNotNull(found)
        assertEquals(target, found?.clickNode)
    }

    @Test
    fun `non-clickable label resolves only to a safe clickable ancestor`() {
        val pkg = "me.com.easytaxista"
        val root = node(pkg = pkg)
        val button = node(pkg = pkg, clickable = true)
        val label = node(text = "عرض الاتجاهات", pkg = pkg)
        link(root, button)
        link(button, label)

        val found = PostAcceptNavigationTargetFinder.find(root, pkg, TaxiApp.JEENY)

        assertEquals(label, found?.labelNode)
        assertEquals(button, found?.clickNode)
    }

    @Test
    fun `wrong package and Google Maps roots are rejected`() {
        val jeeny = "me.com.easytaxista"
        val wrongRoot = node(pkg = "other.app")
        link(wrongRoot, node(text = "عرض الاتجاهات", pkg = "other.app", clickable = true))
        val mapsRoot = node(pkg = "com.google.android.apps.maps")
        link(mapsRoot, node(text = "Navigation", pkg = "com.google.android.apps.maps", clickable = true))

        assertNull(PostAcceptNavigationTargetFinder.find(wrongRoot, jeeny, TaxiApp.JEENY))
        assertNull(
            PostAcceptNavigationTargetFinder.find(
                mapsRoot,
                "com.google.android.apps.maps",
                TaxiApp.PETRA_RIDE
            )
        )
    }

    @Test
    fun `foreign candidate inside provider root is rejected`() {
        val pkg = TaxiAppPolicy.PETRA_RIDE_PACKAGE
        val root = node(pkg = pkg)
        link(root, node(text = "Navigation", pkg = "foreign.app", clickable = true))

        assertNull(PostAcceptNavigationTargetFinder.find(root, pkg, TaxiApp.PETRA_RIDE))
    }

    @Test
    fun `missing approximate and provider-wrong labels fail closed`() {
        val jeeny = "me.com.easytaxista"
        val jeenyRoot = node(pkg = jeeny)
        link(jeenyRoot, node(text = "الاتجاهات", pkg = jeeny, clickable = true))
        val petraRoot = node(pkg = TaxiAppPolicy.PETRA_RIDE_PACKAGE)
        link(petraRoot, node(text = "عرض الاتجاهات", pkg = TaxiAppPolicy.PETRA_RIDE_PACKAGE, clickable = true))

        assertNull(PostAcceptNavigationTargetFinder.find(jeenyRoot, jeeny, TaxiApp.JEENY))
        assertNull(
            PostAcceptNavigationTargetFinder.find(
                petraRoot,
                TaxiAppPolicy.PETRA_RIDE_PACKAGE,
                TaxiApp.PETRA_RIDE
            )
        )
    }

    @Test
    fun `disabled invisible empty-bounds and ancestorless labels are rejected`() {
        val pkg = "me.com.easytaxista"
        fun rootWith(target: AccessibilityNodeInfo) = node(pkg = pkg).also { link(it, target) }

        assertNull(PostAcceptNavigationTargetFinder.find(
            rootWith(node(text = "عرض الاتجاهات", pkg = pkg, clickable = true, enabled = false)), pkg, TaxiApp.JEENY
        ))
        assertNull(PostAcceptNavigationTargetFinder.find(
            rootWith(node(text = "عرض الاتجاهات", pkg = pkg, clickable = true, visible = false)), pkg, TaxiApp.JEENY
        ))
        assertNull(PostAcceptNavigationTargetFinder.find(
            rootWith(node(text = "عرض الاتجاهات", pkg = pkg, clickable = true, bounds = Rect())), pkg, TaxiApp.JEENY
        ))
        assertNull(PostAcceptNavigationTargetFinder.find(
            rootWith(node(text = "عرض الاتجاهات", pkg = pkg, clickable = false)), pkg, TaxiApp.JEENY
        ))
    }

    @Test
    fun `clickable ancestor from another package is rejected`() {
        val pkg = "me.com.easytaxista"
        val root = node(pkg = pkg)
        val foreignButton = node(pkg = "foreign.app", clickable = true)
        val label = node(text = "عرض الاتجاهات", pkg = pkg)
        link(root, foreignButton)
        link(foreignButton, label)

        assertNull(PostAcceptNavigationTargetFinder.find(root, pkg, TaxiApp.JEENY))
    }
}
