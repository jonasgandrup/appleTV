package app.lumen.feature.home

import android.graphics.Bitmap
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Native Android bitmap operations only. The draw, upload and display follow this work. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class StageBlendTest {
    private val random = Random(21)

    private fun image(w: Int, h: Int) = Bitmap.createBitmap(
        IntArray(w * h) { random.nextInt() or 0xff000000.toInt() }, w, h, Bitmap.Config.ARGB_8888,
    ).apply { setHasAlpha(false) }.asImageBitmap()

    @Test fun exactAcrossSourceChangesOverflowAndStop() = runBlocking {
        val uncached = StageBlend()
        val cached = StageBlend()
        val stages = List(3) { image(160, 90) }
        val frosts = List(3) { image(96, 54) }
        val recent = ArrayDeque<Pair<ImageBitmap, Int>>()
        cached.prepareFrames()
        repeat(900) { i ->
            val stage = stages[i / 193 % 3]
            val frost = frosts[i / 151 % 3]
            val old = if (i % 7 == 0 || i % 5 == 0) stages[i % 3] else null
            val blur = if (i % 5 == 0) 0f else if (i % 2 == 0) random.nextFloat() else (i % 9) / 8f
            val mix = random.nextFloat()
            val expected = uncached.frame(old, stage, mix, frost, blur)
            val actual = cached.frame(old, stage, mix, frost, blur)
            check(expected.asAndroidBitmap().sameAs(actual.asAndroidBitmap())) { "Frame $i differs" }
            for ((prior, id) in recent) check(prior.asAndroidBitmap().generationId == id)
            recent.addLast(actual to actual.asAndroidBitmap().generationId)
            if (recent.size > 2) recent.removeFirst()
        }
        fun draw(blur: Float) = cached.frame(null, stages[0], 1f, frosts[0], blur)
        val repeated = draw(0.5f)
        check(draw(0.50001f) === repeated)
        cached.clear()
        check(draw(0.5f) !== repeated)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun positions(hz: Int, jitter: Boolean): FloatArray {
        val result = mutableListOf<Float>()
        runTest {
            val motion = BrowseMotion(false)
            val clock = BroadcastFrameClock()
            var time = 0L
            repeat(8) { direction ->
                val job = launch(clock) { motion.move(direction % 2 == 0) }
                runCurrent()
                while (job.isActive) {
                    time += 1_000_000_000L / hz + if (jitter) random.nextLong(-2_000_000, 2_000_001) else 0
                    clock.sendFrame(time)
                    runCurrent()
                    val value = motion.position.floatValue
                    if (value > 0f && value < 1f) result.add(value)
                }
            }
        }
        return result.toFloatArray()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun dockPositions(hz: Int): FloatArray {
        val result = mutableListOf<Float>()
        runTest {
            val clock = BroadcastFrameClock()
            val job = launch(clock) {
                transitionFraction(145) { if (it > 0f && it < 1f) result.add(it) }
            }
            var time = 0L
            runCurrent()
            while (job.isActive) {
                time += 1_000_000_000L / hz
                clock.sendFrame(time)
                runCurrent()
            }
        }
        return result.toFloatArray()
    }

    @Test fun horizontalRoundTrips() {
        val stages = List(3) { image(160, 90) }
        val route = intArrayOf(0, 1, 2, 1, 0)
        for (hz in listOf(30, 50, 60, 120)) {
            val path = dockPositions(hz)
            val baseline = StageBlend()
            val cached = StageBlend()
            runBlocking { cached.prepareFrames() }
            val seen = mutableSetOf<Int>()
            var hits = 0
            repeat(3) {
                for (i in 0 until route.lastIndex) for (mix in path) {
                    val from = stages[route[i]]
                    val to = stages[route[i + 1]]
                    val a = baseline.frame(from, to, mix, null, 0f).asAndroidBitmap()
                    val b = cached.frame(from, to, mix, null, 0f).asAndroidBitmap()
                    check(a.sameAs(b))
                    if (!seen.add(b.generationId)) hits++
                }
            }
            check(hits >= minOf(6, path.size) * 8)
            val samples = List(2) { mutableListOf<Long>() }
            repeat(20) { pass ->
                for (method in samples.indices.shuffled(random)) {
                    val renderer = if (method == 0) baseline else cached
                    val start = System.nanoTime()
                    repeat(10) {
                        for (i in 0 until route.lastIndex) for (mix in path) {
                            renderer.frame(stages[route[i]], stages[route[i + 1]], mix, null, 0f)
                        }
                    }
                    val elapsed = System.nanoTime() - start
                    if (pass >= 5) samples[method].add(elapsed / (40 * path.size))
                }
            }
            println("Dock $hz Hz reused $hits/${12 * path.size} warm ns/frame ${samples.map { it.sorted()[7] }}")
        }
    }

    @Test fun repeatedNavigation() {
        val stages = List(2) { image(160, 90) }
        val frost = image(96, 54)
        for (scenario in listOf("30Hz", "50Hz", "60Hz", "60Hz-jitter", "120Hz", "new-art")) {
            val hz = scenario.substringBefore("Hz").toIntOrNull() ?: 60
            // Do not replay an identical jitter sequence against a warm cache.
            val traces = List(if (scenario.endsWith("jitter")) 21 else 1) { positions(hz, scenario.endsWith("jitter")) }
            var path = traces.first()
            val base = StageBlend()
            val candidate = StageBlend()
            runBlocking { candidate.prepareFrames() }
            val samples = List(2) { mutableListOf<Long>() }
            var hits = 0
            val seen = mutableSetOf<Int>()
            fun draw(renderer: StageBlend, index: Int): ImageBitmap {
                val stage = if (scenario == "new-art") stages[index % 2] else stages[0]
                return renderer.frame(null, stage, 1f, frost, path[index])
            }
            for (i in path.indices) {
                val a = draw(base, i).asAndroidBitmap()
                val b = draw(candidate, i).asAndroidBitmap()
                check(a.sameAs(b))
                if (!seen.add(b.generationId)) hits++
            }
            repeat(20) { pass ->
                path = traces[(pass + 1) % traces.size]
                for (method in samples.indices.shuffled(random)) {
                    val renderer = if (method == 0) base else candidate
                    val start = System.nanoTime()
                    repeat(3) { for (i in path.indices) draw(renderer, i) }
                    val elapsed = System.nanoTime() - start
                    if (pass >= 5) samples[method].add(elapsed / (3 * path.size))
                }
            }
            println("Stage $scenario reused $hits/${traces.first().size} warm ns/frame ${samples.map { it.sorted()[7] }}")
        }
    }
}
