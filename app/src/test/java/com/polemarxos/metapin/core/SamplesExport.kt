package com.polemarxos.metapin.core

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Runs every edit on a folder of real camera files and writes the results plus a manifest, for
 * tools/check_samples.py to verify with exiftool. Only runs with SAMPLES_DIR set.
 */
class SamplesExport {
    @Test fun export() {
        val dir = System.getProperty("samplesDir")
        assumeTrue("SAMPLES_DIR not set", dir != null)
        val root = File(dir!!)
        val out = File(System.getProperty("outDir") ?: ".", "app/build/samples-out").apply { deleteRecursively(); mkdirs() }
        val lines = ArrayList<String>()
        val files = root.walkTopDown().filter { it.isFile && !it.path.contains("/.git") }.sortedBy { it.path }.toList()
        for (src in files) {
            val rel = src.relativeTo(root).path
            for ((name, edit) in TestUtil.scenarios) {
                val dst = File(out, "$name/$rel")
                val t0 = System.nanoTime()
                val res = runCatching { TestUtil.edit(src, dst, edit) }
                val ms = (System.nanoTime() - t0) / 1_000_000
                val err = res.exceptionOrNull()?.let { (it::class.simpleName + ": " + it.message).replace("\"", "'").replace("\t", " ") }
                val (f, changed) = res.getOrNull() ?: (null to false)
                val sum = if (err == null) runCatching { TestUtil.summary(dst) }.getOrNull() else null
                val gps = sum?.gps?.let { "${it.lat},${it.lon},${it.alt},${it.direction}" } ?: ""
                lines += listOf(name, rel, f?.name ?: "", changed, err ?: "", ms, gps, sum?.taken ?: "", sum?.text?.get(TextField.AUTHOR) ?: "").joinToString("\t")
            }
        }
        File(out, "manifest.tsv").writeText(lines.joinToString("\n"))
    }
}
