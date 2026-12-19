package com.arnold.radarwifi

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class StartupTest {
    private fun parse(path: String) =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File(path))

    private val androidNs = "http://schemas.android.com/apk/res/android"

    @Test fun bottomNavHasExactlyFourItemsAndValidResources() {
        val doc = parse("src/main/res/menu/bottom_nav.xml")
        val items = doc.getElementsByTagName("item")
        assertEquals(4, items.length)
        assertTrue(items.length <= 5)

        val ids = mutableSetOf<String>()
        for (i in 0 until items.length) {
            val e = items.item(i) as org.w3c.dom.Element
            val id = e.getAttributeNS(androidNs, "id")
            val icon = e.getAttributeNS(androidNs, "icon")
            val title = e.getAttributeNS(androidNs, "title")
            assertTrue("item sin id", id.startsWith("@+id/"))
            assertTrue("id repetido $id", ids.add(id))
            assertTrue("item sin título", title.isNotBlank())
            assertTrue("item sin icono", icon.startsWith("@drawable/"))
            val f = File("src/main/res/drawable/" + icon.removePrefix("@drawable/") + ".xml")
            assertTrue("falta el icono $f", f.exists())
            assertEquals("vector", parse(f.path).documentElement.tagName)
        }
        assertEquals(
            setOf("@+id/nav_radar", "@+id/nav_channels", "@+id/nav_internet", "@+id/nav_plan"),
            ids
        )
    }

    @Test fun manifestLauncherThemeAndPermissionsAreValid() {
        val doc = parse("src/main/AndroidManifest.xml")
        val acts = doc.getElementsByTagName("activity")
        assertEquals(1, acts.length)

        val app = doc.getElementsByTagName("application").item(0) as org.w3c.dom.Element
        assertEquals("@style/AppTheme", app.getAttributeNS(androidNs, "theme"))

        val styles = parse("src/main/res/values/strings.xml")
        val styleNames = (0 until styles.getElementsByTagName("style").length).map {
            (styles.getElementsByTagName("style").item(it) as org.w3c.dom.Element).getAttribute("name")
        }
        assertTrue(styleNames.contains("AppTheme"))
        assertTrue(File("src/main/res/drawable/ic_launcher.xml").exists())
        assertEquals("vector", parse("src/main/res/drawable/ic_launcher.xml").documentElement.tagName)

        val perms = (0 until doc.getElementsByTagName("uses-permission").length).map {
            (doc.getElementsByTagName("uses-permission").item(it) as org.w3c.dom.Element)
                .getAttributeNS(androidNs, "name")
        }.toSet()
        val expectedPerms = setOf(
            "android.permission.ACCESS_WIFI_STATE",
            "android.permission.CHANGE_WIFI_STATE",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.INTERNET",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_COARSE_LOCATION",
            "android.permission.NEARBY_WIFI_DEVICES"
        )
        assertEquals(expectedPerms, perms)
    }
}
