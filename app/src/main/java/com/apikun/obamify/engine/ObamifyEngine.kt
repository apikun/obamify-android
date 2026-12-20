package com.apikun.obamify.engine

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.apikun.obamify.core.Algorithm
import com.apikun.obamify.core.DrawingProcess
import com.apikun.obamify.core.FrameRenderer
import com.apikun.obamify.core.GenerationSettings
import com.apikun.obamify.core.GifEncoder
import com.apikun.obamify.core.GifPalette
import com.apikun.obamify.core.MorphSim
import com.apikun.obamify.core.ObamifyCore
import com.apikun.obamify.core.Preset
import com.apikun.obamify.core.ProgressMsg
import com.apikun.obamify.core.RawImage
import com.apikun.obamify.data.PresetStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Port of ObamifyApp (src/app.rs) — owns the simulation, generation workers,
 * GIF recorder and draw-mode engine. UI-facing state is Compose snapshot state;
 * hot data (seeds/colors) lives in plain arrays mutated on the frame loop.
 */
class ObamifyEngine(private val appContext: Context) {

    companion object {
        const val RENDER_SIZE = 1024
        const val GIF_RESOLUTION = 400
        const val GIF_FRAMERATE = 8
        const val GIF_MAX_FRAMES = 140
        const val GIF_MIN_FRAMES = 100
        const val GIF_MAX_SIZE = 10 * 1024 * 1024
        const val GIF_SPEED = 1.5f

        /** Port of the draw-mode palette (eraser first) + DRAWING_ALPHA. */
        val DRAW_COLORS = intArrayOf(
            0xFF000000.toInt(), // black / eraser
            0xFF86D9E3.toInt(),
            0xFF383232.toInt(),
            0xFFD49976.toInt(),
            0xFF793025.toInt(),
        )
        const val DRAWING_ALPHA = 0.5f
    }

    enum class Mode { TRANSFORM, DRAW }

    sealed interface GifStatus {
        data object None : GifStatus
        data object Recording : GifStatus
        data class Complete(val file: File) : GifStatus
        data class Error(val message: String) : GifStatus
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val store = PresetStore(appContext)
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences("obamify", Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())

    // ---- hot simulation state (plain arrays, mutated on the frame loop) ----
    var seeds: FloatArray = FloatArray(0)
        private set
    var colors: IntArray = IntArray(0)
        private set
    var sim: MorphSim? = null
        private set
    var gridSize: Int = 0
        private set

    // ---- Compose snapshot state ----
    var frameTick by mutableStateOf(0)
        private set
    var animate by mutableStateOf(true)
    var reverse by mutableStateOf(false)
    var mode by mutableStateOf(Mode.TRANSFORM)
    val presets = mutableStateListOf<Preset>()
    var currentPreset by mutableStateOf(0)
    var hasObamifiedOnce by mutableStateOf(prefs.getBoolean("has_obamified_once", false))
    var previewImage by mutableStateOf<RawImage?>(null)
    var generationActive by mutableStateOf(false)
    var generationProgress by mutableStateOf(0f)
    var generationLabel by mutableStateOf("preparing...")
    var errorMessage by mutableStateOf<String?>(null)
    var gifStatus by mutableStateOf<GifStatus>(GifStatus.None)
    var drawColorIndex by mutableStateOf(0)
    var gifCapturedFrames by mutableStateOf(0)
        private set
    var showGenerateSheet by mutableStateOf(false)
    var savedSourceImage by mutableStateOf<RawImage?>(null)
    var savedSettings by mutableStateOf<GenerationSettings?>(null)

    // generation sheet configuration state (port of configuring_generation)
    var configuringSource by mutableStateOf<RawImage?>(null)
    var configuringSettings by mutableStateOf<GenerationSettings?>(null)
    var configTick by mutableStateOf(0)
        private set

    fun bumpConfigTick() {
        configTick++
    }

    /** Port of "obamify new image": reuse last config with a bumped name, else fresh. */
    fun openGenerateSheet() {
        val saved = savedSettings
        if (saved != null && savedSourceImage != null) {
            configuringSource = savedSourceImage
            configuringSettings = cloneWithNewName(saved)
        } else {
            configuringSource = null
            configuringSettings = GenerationSettings("untitled", defaultTarget, defaultWeights)
        }
        showGenerateSheet = true
    }

    fun closeGenerateSheet() {
        showGenerateSheet = false
    }

    fun applySourceImage(img: RawImage) {
        configuringSource = img
        if (configuringSettings == null) {
            configuringSettings = GenerationSettings("untitled", defaultTarget, defaultWeights)
        }
        configTick++
    }

    fun applyTargetImage(img: RawImage) {
        configuringSettings?.setRawTarget(img)
        configTick++
    }

    fun resetConfiguringTarget() {
        configuringSettings?.customTarget = null
        configTick++
    }

    fun startFromSheet() {
        val source = configuringSource ?: return
        val settings = configuringSettings ?: return
        savedSourceImage = source
        savedSettings = cloneWithNewName(settings).also { it.customTarget = settings.customTarget }
        startGeneration(source, settings)
    }

    private fun cloneWithNewName(settings: GenerationSettings): GenerationSettings =
        GenerationSettings(
            name = nextNameFor(settings.name),
            defaultTarget = settings.defaultTarget,
            defaultWeights = settings.defaultWeights,
            proximityImportance = settings.proximityImportance,
            algorithm = settings.algorithm,
            sidelen = settings.sidelen,
            customTarget = settings.customTarget,
            targetCropScale = settings.targetCropScale,
            sourceCropScale = settings.sourceCropScale,
        )

    // ---- generation worker state ----
    private var genJob: Job? = null
    private var genCollector: Job? = null
    private var genChannel: Channel<ProgressMsg>? = null
    private val genCancelled = AtomicBoolean(false)

    // ---- draw-mode worker state ----
    private var drawState: DrawingProcess.CanvasState? = null
    private var drawJob: Job? = null
    private val drawStrokeId = AtomicInteger(0)
    private val drawCurrentId = AtomicInteger(0)
    private var drawSpawnFrame = 0
    private var frameCountInt = 0

    // ---- gif recorder state ----
    private var gifThread: Thread? = null
    private var gifQueue: LinkedBlockingQueue<IntArray>? = null
    private val gifFrameCount = AtomicInteger(0)
    private val gifBytes = AtomicLong(0)
    private val gifStopFlag = AtomicBoolean(false)
    private var gifFile: File? = null

    private val defaultTarget: RawImage by lazy {
        ImageUtils.loadAsset(appContext, "obamify/target256.png")
    }
    private val defaultWeights: RawImage by lazy {
        ImageUtils.loadAsset(appContext, "obamify/weights256.png")
    }

    fun init() {
        val list = store.loadAll()
        if (list.isEmpty()) return
        val start = Random.nextInt(list.size)
        changeSim(list[start], start)
        animate = true
    }

    fun close() {
        scope.cancel()
        gifStopFlag.set(true)
        gifQueue?.offer(IntArray(0))
    }

    // ================= simulation control (port of change_sim / reset_sim / prepare_play) =================

    fun changeSim(preset: Preset, index: Int) {
        val init = MorphSim.initImage(RENDER_SIZE, preset)
        init.sim.preparePlay(init.seeds, reverse)
        seeds = init.seeds
        colors = init.colors
        sim = init.sim
        gridSize = sqrt(init.seedCount.toFloat()).toInt()
        currentPreset = index
        previewImage = null
    }

    fun resetSim() {
        val preset = presets.getOrNull(currentPreset) ?: return
        changeSim(preset, currentPreset)
    }

    /** Port of "play transformation". */
    fun playTransformation() {
        animate = true
        sim?.preparePlay(seeds, reverse)
    }

    fun updateReverse(value: Boolean) {
        reverse = value
        animate = true
        resetSim()
    }

    /** One display frame — called from the Compose frame loop. */
    fun stepFrame() {
        frameCountInt++
        if (previewImage == null) {
            val s = sim
            if (s != null) {
                if (gifStatus == GifStatus.Recording) {
                    captureGifFrame(s)
                } else {
                    s.update(seeds, RENDER_SIZE)
                }
            }
        }
        frameTick++
    }

    // ================= generation (port of calculate::process + progress modal) =================

    fun startGeneration(source: RawImage, settings: GenerationSettings) {
        cancelGenerationJobs()
        genCancelled.set(false)
        generationActive = true
        generationProgress = 0f
        generationLabel = "preparing..."
        previewImage = null
        showGenerateSheet = false

        // adjust proximity importance for consistency across resolutions
        settings.proximityImportance =
            (settings.proximityImportance / (settings.sidelen / 128f)).toLong()

        val channel = Channel<ProgressMsg>(Channel.UNLIMITED)
        genChannel = channel

        genJob = scope.launch(Dispatchers.Default) {
            try {
                val sink: (ProgressMsg) -> Unit = { msg -> channel.trySend(msg) }
                when (settings.algorithm) {
                    Algorithm.GENETIC -> ObamifyCore.processGenetic(source, settings, sink) { genCancelled.get() }
                    Algorithm.OPTIMAL -> ObamifyCore.processOptimal(source, settings, sink) { genCancelled.get() }
                }
            } catch (t: Throwable) {
                channel.trySend(ProgressMsg.Error(t.message ?: "unknown error"))
            }
        }

        genCollector = scope.launch(Dispatchers.Default) {
            for (msg in channel) {
                when (msg) {
                    is ProgressMsg.Progress -> {
                        generationProgress = msg.fraction
                        generationLabel = "processing..."
                    }
                    is ProgressMsg.UpdatePreview -> previewImage = msg.image
                    is ProgressMsg.UpdateAssignments -> sim?.setAssignments(msg.assignments, RENDER_SIZE)
                    is ProgressMsg.Done -> {
                        val preset = msg.preset
                        store.saveUserPreset(preset)
                        runOnMain {
                            presets.add(preset)
                            hasObamifiedOnce = true
                            prefs.edit().putBoolean("has_obamified_once", true).apply()
                            generationActive = false
                            previewImage = null
                            changeSim(preset, presets.size - 1)
                            animate = true
                        }
                        break
                    }
                    is ProgressMsg.Cancelled -> {
                        runOnMain {
                            generationActive = false
                            previewImage = null
                        }
                        break
                    }
                    is ProgressMsg.Error -> {
                        runOnMain {
                            generationActive = false
                            previewImage = null
                            errorMessage = msg.message
                        }
                        break
                    }
                }
            }
        }
    }

    fun cancelGeneration() {
        genCancelled.set(true)
        generationLabel = "cancelling..."
    }

    private fun cancelGenerationJobs() {
        genJob?.cancel()
        genCollector?.cancel()
        genChannel?.close()
        genJob = null
        genCollector = null
        genChannel = null
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    // ================= GIF recording (port of gif_recorder.rs) =================

    fun startGifRecording() {
        if (gifStatus == GifStatus.Recording) return
        val current = presets.getOrNull(currentPreset) ?: return
        val simName = sim?.name ?: "image"

        val palette = GifPalette.medianCut(colors)
        val encoder = GifEncoder(GIF_RESOLUTION, GIF_RESOLUTION, palette)
        val queue = LinkedBlockingQueue<IntArray>(8)
        gifQueue = queue
        gifStopFlag.set(false)
        gifFrameCount.set(0)
        gifBytes.set(0)
        val dir = File(appContext.cacheDir, "shared").apply { mkdirs() }
        val name = if (reverse) "unobamify_$simName" else "obamify_$simName"
        val file = File(dir, "$name.gif")
        gifFile = file

        gifStatus = GifStatus.Recording

        gifThread = thread(name = "gif-encoder") {
            try {
                while (true) {
                    val frame = queue.poll(3, TimeUnit.SECONDS) ?: break
                    if (frame.isEmpty()) break
                    val delay = ((100f / GIF_FRAMERATE) / GIF_SPEED).toInt()
                    encoder.addFrame(frame, delay)
                    gifBytes.set(encoder.outputSize().toLong())
                    if (gifStopFlag.get()) break
                }
            } catch (t: Throwable) {
                runOnMain { gifStatus = GifStatus.Error(t.message ?: "gif encoding failed") }
                return@thread
            }
            runCatching {
                file.writeBytes(encoder.finish())
                runOnMain { gifStatus = GifStatus.Complete(file) }
            }.onFailure {
                runOnMain { gifStatus = GifStatus.Error(it.message ?: "failed to save gif") }
            }
        }

        // re-init sim at gif resolution and warm up (port of resize + 20 updates)
        val init = MorphSim.initImage(GIF_RESOLUTION, current)
        init.sim.preparePlay(init.seeds, reverse)
        seeds = init.seeds
        colors = init.colors
        sim = init.sim
        gridSize = sqrt(init.seedCount.toFloat()).toInt()
        animate = true
        repeat(20) { sim?.update(seeds, GIF_RESOLUTION) }
    }

    private fun captureGifFrame(s: MorphSim) {
        val queue = gifQueue ?: return
        val frame = FrameRenderer.render(seeds, colors, GIF_RESOLUTION, GIF_RESOLUTION)
        queue.offer(frame) // may drop a frame if encoder lags — acceptable
        gifFrameCount.incrementAndGet()
        gifCapturedFrames = gifFrameCount.get()
        // advance the sim by 60/GIF_FRAMERATE steps between gif frames
        repeat(60 / GIF_FRAMERATE) { s.update(seeds, GIF_RESOLUTION) }

        val count = gifFrameCount.get()
        val tooBig = gifBytes.get() > GIF_MAX_SIZE && count >= GIF_MIN_FRAMES
        if (count >= GIF_MAX_FRAMES || tooBig) {
            finishGifRecording()
        }
    }

    private fun finishGifRecording() {
        gifStopFlag.set(true)
        animate = false
        restoreSimAfterGif()
    }

    fun cancelGifRecording() {
        if (gifStatus != GifStatus.Recording) return
        gifStopFlag.set(true)
        animate = false
        restoreSimAfterGif()
        gifStatus = GifStatus.None
    }

    fun dismissGifDialog() {
        if (gifStatus is GifStatus.Complete || gifStatus is GifStatus.Error) {
            gifStatus = GifStatus.None
        }
        // stop the encoder thread if still waiting
        gifQueue?.offer(IntArray(0))
        gifThread = null
        restoreSimAfterGif()
    }

    private fun restoreSimAfterGif() {
        val current = presets.getOrNull(currentPreset) ?: return
        if (mode == Mode.TRANSFORM) {
            changeSim(current, currentPreset)
            animate = false
        }
    }

    // ================= draw mode (port of GuiMode::Draw + drawing_process) =================

    fun enterDrawMode() {
        mode = Mode.DRAW
        initCanvas()
    }

    private fun initCanvas() {
        val blank = ImageUtils.loadAsset(appContext, "obamify/blank.png")
        val init = MorphSim.initCanvas(RENDER_SIZE, blank, "canvas")
        seeds = init.seeds
        sim = init.sim
        gridSize = sqrt(init.seedCount.toFloat()).toInt()

        val state = DrawingProcess.CanvasState(init.seedCount, frameCountInt)
        System.arraycopy(init.colors, 0, state.colors, 0, init.seedCount)
        drawState = state
        colors = state.colors // render straight from the canvas state

        drawStrokeId.set(0)
        drawCurrentId.incrementAndGet()
        drawSpawnFrame = frameCountInt
        val myId = drawCurrentId.get()
        val settings = GenerationSettings(
            "canvas", defaultTarget, defaultWeights, sidelen = DrawingProcess.DRAWING_CANVAS_SIZE
        )
        val spawnFrame = frameCountInt
        animate = true

        drawJob = scope.launch(Dispatchers.Default) {
            try {
                DrawingProcess.run(settings, state, spawnFrame, myId, drawCurrentId) { assignments ->
                    // sim mutation happens on the main thread via paintStroke's caller;
                    // assignments only touch dst targets, safe under the state lock-free update
                    sim?.setAssignments(assignments, RENDER_SIZE)
                }
            } catch (_: Throwable) {
                // worker cancelled
            }
        }
    }

    fun paintDrawStroke(x: Float, y: Float, lastX: Float?, lastY: Float, newStroke: Boolean) {
        val state = drawState ?: return
        val s = sim ?: return
        val strokeId = if (newStroke) drawStrokeId.incrementAndGet() else drawStrokeId.get()
        val colorIdx = drawColorIndex.coerceIn(0, DRAW_COLORS.size - 1)
        val base = DRAW_COLORS[colorIdx]
        val argb = (DRAWING_ALPHA * 255f).toInt() shl 24 or (base and 0xFFFFFF)
        // original thicknesses (50 brush / 30 eraser) are for a 2048 render size
        val scale = RENDER_SIZE / 2048f
        val thickness = if (colorIdx == 0) 30f * scale else 50f * scale
        DrawingProcess.paintStroke(
            state, seeds, lastX, lastY, x, y,
            argb, thickness, strokeId, frameCountInt, s, RENDER_SIZE
        )
    }

    fun resetDraw() {
        initCanvas()
    }

    fun exitDrawMode() {
        drawCurrentId.incrementAndGet()
        drawJob?.cancel()
        drawJob = null
        drawState = null
        mode = Mode.TRANSFORM
        val first = presets.getOrNull(0) ?: return
        changeSim(first, 0)
    }

    fun applyDrawColor(index: Int) {
        drawColorIndex = index.coerceIn(0, DRAW_COLORS.size - 1)
    }

    // ================= presets =================

    fun selectPreset(index: Int) {
        val preset = presets.getOrNull(index) ?: return
        changeSim(preset, index)
        animate = true
    }

    fun deletePreset(index: Int) {
        val list = presets.toList()
        if (list.size <= 5) return // same guard as the original
        val preset = list[index]
        store.deleteUserPreset(preset, bundledNames())
        val newList = list.toMutableList().also { it.removeAt(index) }
        presets.clear()
        presets.addAll(newList)
        if (index == currentPreset) {
            val newIdx = index.coerceAtMost(newList.size - 1)
            changeSim(newList[newIdx], newIdx)
        } else if (index < currentPreset) {
            currentPreset--
        }
    }

    private fun bundledNames() = setOf("wisetree", "blackhole", "cat", "cat2", "colorful")

    /** Port of clone_with_new_id() naming ("name v2", "name v3"...). */
    fun nextNameFor(base: String): String {
        val pos = base.lastIndexOf(" v")
        if (pos >= 0) {
            val version = base.substring(pos + 2).toIntOrNull()
            if (version != null) return "${base.substring(0, pos)} v${version + 1}"
            return "$base v2"
        }
        return "$base v2"
    }

    // ================= export / share =================

    fun exportPng(context: Context): File? {
        val frame = FrameRenderer.render(seeds, colors, RENDER_SIZE, RENDER_SIZE)
        val bmp = Bitmap.createBitmap(RENDER_SIZE, RENDER_SIZE, Bitmap.Config.ARGB_8888)
        bmp.setPixels(frame, 0, RENDER_SIZE, 0, 0, RENDER_SIZE, RENDER_SIZE)
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val name = "obamify_${sim?.name ?: "image"}.png"
        val file = File(dir, name)
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return file
    }

    fun shareFile(context: Context, file: File, mime: String) {
        val uri = FileProvider.getUriForFile(context, "com.apikun.obamify.files", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "share obamified image"))
    }
}
