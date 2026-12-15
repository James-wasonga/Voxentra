package com.voxentra.app

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Every English UI string has a Kiswahili translation with the same format placeholders. */
class LocalizationParityTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }

    private fun load(f: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f)
        val nodes = doc.getElementsByTagName("string")
        return (0 until nodes.length).associate { i ->
            val e = nodes.item(i) as org.w3c.dom.Element
            e.getAttribute("name") to e.textContent
        }.filterKeys { true }
    }

    private val placeholder = Regex("%\\d+\\$[sd]")

    @Test fun `every module has matching EN and SW strings`() {
        val enFiles = root.walkTopDown()
            .filter { it.name == "strings.xml" && it.parentFile.name == "values" && "build" !in it.path.split(File.separatorChar) }
            .toList()
        assertTrue("found string files", enFiles.size >= 5)
        val problems = mutableListOf<String>()
        for (en in enFiles) {
            val sw = File(en.parentFile.parentFile, "values-sw/strings.xml")
            val enMap = load(en).filterKeys { it != "app_name" }
            if (enMap.isEmpty()) continue
            if (!sw.exists()) { problems += "missing ${sw.relativeTo(root)}"; continue }
            val swMap = load(sw)
            for ((k, v) in enMap) {
                val t = swMap[k]
                if (t == null) problems += "${en.relativeTo(root)}: '$k' has no Kiswahili"
                else if (placeholder.findAll(v).map { it.value }.toSet() != placeholder.findAll(t).map { it.value }.toSet()) {
                    problems += "${en.relativeTo(root)}: '$k' placeholders differ"
                }
            }
            (swMap.keys - enMap.keys - "app_name").forEach { problems += "${sw.relativeTo(root)}: orphan '$it'" }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test fun `no UI copy asks the user for their PIN`() {
        val ask = Regex("(enter|say|tell|type|weka|sema|niambie|andika)[^.]{0,20}\\b(pin|otp)\\b", RegexOption.IGNORE_CASE)
        val allowed = Regex("(in M-PESA|ndani ya M-PESA|yourself|mwenyewe|never|kamwe|haitawahi|not your|si PIN)", RegexOption.IGNORE_CASE)
        val bad = root.walkTopDown()
            .filter { it.name == "strings.xml" && "build" !in it.path.split(File.separatorChar) }
            .flatMap { f -> load(f).map { (k, v) -> Triple(f, k, v) } }
            .filter { (_, _, v) -> ask.containsMatchIn(v) && !allowed.containsMatchIn(v) }
            .map { (f, k, v) -> "${f.relativeTo(root)}:$k = $v" }
            .toList()
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }
}
