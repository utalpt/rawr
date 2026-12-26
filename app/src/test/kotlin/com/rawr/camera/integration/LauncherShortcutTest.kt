package com.rawr.camera.integration

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** Rawr 17U fork: the long press on the icon opens the Renderer of the build it belongs to, not another package's. */
class LauncherShortcutTest {
    @Test
    fun eachBuildTypeTargetsItsOwnPackage() {
        val app = listOf(File("."), File("app")).first { File(it, "build.gradle.kts").isFile && File(it, "src/main").isDirectory }
        val ids = mapOf(
            "release" to "x17u.rawr.camera",
            "debug" to "x17u.rawr.camera.debug",
            "benchmark" to "x17u.rawr.camera.benchmark"
        )
        ids.forEach { (type, id) ->
            val xml = File(app, "src/$type/res/xml/shortcuts.xml").readText()
            assertEquals(type, id, Regex("targetPackage=\"([^\"]+)\"").find(xml)?.groupValues?.get(1))
        }
    }
}
