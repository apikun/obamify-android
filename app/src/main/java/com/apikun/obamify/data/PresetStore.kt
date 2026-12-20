package com.apikun.obamify.data

import android.content.Context
import android.util.Base64
import com.apikun.obamify.core.Preset
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Preset persistence — mirrors the original's eframe storage:
 *  - 5 bundled presets are loaded from assets (source.png + assignments.json)
 *  - user presets are stored as JSON files in filesDir/presets/
 *  - deleting a bundled preset hides it for future sessions (stored names)
 */
class PresetStore(private val context: Context) {

    private val dir: File get() = File(context.filesDir, "presets").apply { mkdirs() }
    private val hiddenFile: File get() = File(context.filesDir, "hidden_presets.json")

    fun loadAll(): MutableList<Preset> {
        val list = mutableListOf<Preset>()
        val hidden = loadHidden()
        val bundled = listOf("wisetree", "blackhole", "cat", "cat2", "colorful")
        for (name in bundled) {
            if (name in hidden) continue
            runCatching {
                list.add(loadBundled(name))
            }
        }
        for (f in dir.listFiles { it.name.endsWith(".json") }?.sortedBy { it.name } ?: emptyList()) {
            runCatching { list.add(loadUserFile(f)) }
        }
        return list
    }

    private fun loadBundled(name: String): Preset {
        val bytes = context.assets.open("obamify/presets/$name/source.png").use { it.readBytes() }
        val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        bmp.recycle()
        val assignments = context.assets.open("obamify/presets/$name/assignments.json").use {
            it.bufferedReader().readText()
        }.trim().removePrefix("[").removeSuffix("]").split(",")
            .map { it.trim().toInt() }.toIntArray()
        return Preset(name, bmp.width, bmp.height, px, assignments)
    }

    private fun loadUserFile(f: File): Preset {
        val obj = JSONObject(f.readText())
        val w = obj.getInt("width")
        val h = obj.getInt("height")
        val rgb = Base64.decode(obj.getString("pixels"), Base64.NO_WRAP)
        val px = IntArray(w * h) { i ->
            0xFF shl 24 or ((rgb[3 * i].toInt() and 0xFF) shl 16) or
                ((rgb[3 * i + 1].toInt() and 0xFF) shl 8) or (rgb[3 * i + 2].toInt() and 0xFF)
        }
        val arr = obj.getJSONArray("assignments")
        val assignments = IntArray(arr.length()) { arr.getInt(it) }
        return Preset(obj.getString("name"), w, h, px, assignments)
    }

    fun saveUserPreset(preset: Preset) {
        val safe = preset.name.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(40)
        val obj = JSONObject()
        obj.put("name", preset.name)
        obj.put("width", preset.width)
        obj.put("height", preset.height)
        val rgb = ByteArray(preset.sourceImg.size * 3)
        for (i in preset.sourceImg.indices) {
            rgb[3 * i] = (preset.sourceImg[i] shr 16 and 0xFF).toByte()
            rgb[3 * i + 1] = (preset.sourceImg[i] shr 8 and 0xFF).toByte()
            rgb[3 * i + 2] = (preset.sourceImg[i] and 0xFF).toByte()
        }
        obj.put("pixels", Base64.encodeToString(rgb, Base64.NO_WRAP))
        val arr = JSONArray()
        for (a in preset.assignments) arr.put(a)
        obj.put("assignments", arr)
        // unique file name
        var file = File(dir, "$safe.json")
        var counter = 1
        while (file.exists()) {
            file = File(dir, "${safe}_$counter.json")
            counter++
        }
        file.writeText(obj.toString())
    }

    fun deleteUserPreset(preset: Preset, bundledNames: Set<String>) {
        // try file match by sanitized name
        val safe = preset.name.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(40)
        val candidates = listOf(File(dir, "$safe.json")) +
            dir.listFiles { f -> f.name.startsWith("$safe") }?.toList().orEmpty()
        var removed = false
        for (f in candidates.distinct()) {
            if (f.exists() && runCatching {
                    val obj = JSONObject(f.readText())
                    obj.getString("name") == preset.name
                }.getOrDefault(false)
            ) {
                f.delete()
                removed = true
            }
        }
        if (!removed && preset.name in bundledNames) {
            // bundled preset deleted -> hide it persistently
            val hidden = loadHidden().toMutableSet()
            hidden.add(preset.name)
            hiddenFile.writeText(JSONArray(hidden.toList()).toString())
        }
    }

    private fun loadHidden(): Set<String> {
        if (!hiddenFile.exists()) return emptySet()
        return runCatching {
            val arr = JSONArray(hiddenFile.readText())
            (0 until arr.length()).map { arr.getString(it) }.toSet()
        }.getOrDefault(emptySet())
    }
}
