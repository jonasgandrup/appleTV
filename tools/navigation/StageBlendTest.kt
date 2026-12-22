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
        cached.prepareBrowse()
        repeat(900) { i ->
            val stage = stages[i / 193 % 3]
            val frost = frosts[i / 151 % 3]
            val old = if (i % 7 == 0) stages[0] else null
            val blur = if (i % 2 == 0) random.nextFloat() else (i % 9) / 8f
            val expected = uncached.frame(old, stage, 0.3f, frost, blur)
            val actual = cached.frame(old, stage, 0.3f, frost, blur)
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
            runBlocking { candidate.prepareBrowse() }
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
