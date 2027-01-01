package dev.maradona.sample

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import dev.maradona.layout.DiagramLayout
import dev.maradona.layout.LayoutOptions
import dev.maradona.parse.MaradonaParser
import dev.maradona.render.MaradonaDiagram
import dev.maradona.render.MaradonaPreparedDiagram
import dev.maradona.render.MaradonaTheme
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.util.concurrent.Executors
import java.util.concurrent.Callable
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A diagram prepared on another thread is the one [MaradonaDiagram] draws. */
@OptIn(ExperimentalComposeUiApi::class)
class PreparedDiagramTest {

    private val theme = MaradonaTheme.light()

    /** Prepared away from the thread that composes. */
    private fun prepare(source: String, density: Density, availableWidth: Int = Int.MAX_VALUE): MaradonaPreparedDiagram {
        val worker = Executors.newSingleThreadExecutor()
        try {
            return worker.submit(Callable {
                val measurer = TextMeasurer(createFontFamilyResolver(), density, LayoutDirection.Ltr)
                MaradonaPreparedDiagram.prepare(MaradonaParser.parse(source), theme, measurer, density, availableWidth = availableWidth)
            }).get()
        } finally {
            worker.shutdown()
        }
    }

    private fun draw(size: IntSize, density: Density, content: @Composable () -> Unit): BufferedImage {
        val scene = ImageComposeScene(size.width, size.height, density) { content() }
        try {
            var image = scene.render(0)
            repeat(4) { image = scene.render(16_000_000L * (it + 1)) }
            return ImageIO.read(ByteArrayInputStream(image.encodeToData()!!.bytes))
        } finally {
            scene.close()
        }
    }

    /** The share of pixels that clearly differ. */
    private fun difference(a: BufferedImage, b: BufferedImage): Double {
        var differ = 0
        for (y in 0 until a.height) for (x in 0 until a.width) {
            val p = a.getRGB(x, y)
            val q = b.getRGB(x, y)
            if (listOf(0, 8, 16, 24).any { abs((p shr it and 0xff) - (q shr it and 0xff)) > 48 }) differ++
        }
        return differ.toDouble() / (a.width.toLong() * a.height)
    }

    @Test
    fun drawsEveryFamilyAsMaradonaDiagramDoes() {
        val wrong = mutableListOf<String>()
        for ((name, source) in OracleCharts.all) for (scale in listOf(1f, 0.7f)) {
            val density = Density(scale)
            val prepared = prepare(source, density)
            var natural = IntSize.Zero
            val size = IntSize(max(prepared.size.width, 1), max(prepared.size.height, 1))
            val usual = draw(size, density) {
                MaradonaDiagram(source, Modifier.fillMaxSize(), theme, autoDirection = false, zoomEnabled = false, initialScale = 1f, onNaturalSize = { natural = it })
            }
            val ours = draw(size, density) { MaradonaPreparedDiagram(prepared, Modifier.background(theme.background)) }
            if (abs(natural.width - prepared.size.width) > 2 || abs(natural.height - prepared.size.height) > 2) {
                wrong += "$name at $scale: ${prepared.size} but MaradonaDiagram is $natural"
            }
            val difference = difference(usual, ours)
            if (difference > 0.003) wrong += "$name at $scale: ${(difference * 1000).toInt() / 10.0}% of its pixels differ"
        }
        assertEquals(emptyList(), wrong, wrong.joinToString("\n"))
    }

    @Test
    fun measuresEveryFamilyOnlyWhereItIsTold() {
        val density = Density(1f)
        val measurer = TextMeasurer(createFontFamilyResolver(), density, LayoutDirection.Ltr)
        val unmeasured = mutableSetOf<String>()
        for ((name, source) in OracleCharts.all) {
            val model = MaradonaParser.parse(source)
            var measured = 0
            val told = MaradonaPreparedDiagram.prepare(model, theme, measurer, density) { measure -> measured++; measure() }
            assertEquals(MaradonaPreparedDiagram.prepare(model, theme, measurer, density).size, told.size, name)
            if (measured == 0) {
                unmeasured += name.substringBefore('-')
                continue
            }
            val refused = runCatching { MaradonaPreparedDiagram.prepare(model, theme, measurer, density) { error("not here") } }
            assertEquals("not here", refused.exceptionOrNull()?.message, name)
        }
        // The boxes of these are sized by their numbers, whatever their text.
        assertEquals(setOf("packet", "treemap"), unmeasured)
    }

    @Test
    fun turnsAWideFlowchartDownwardsInANarrowSpace() {
        val source = "flowchart LR\n" + (1..12).joinToString("\n") { "  n$it[\"Step number $it\"] --> n${it + 1}[\"Step number ${it + 1}\"]" }
        val wide = prepare(source, Density(1f))
        val narrow = prepare(source, Density(1f), availableWidth = 400)
        assertTrue(wide.size.width > wide.size.height, "sideways: ${wide.size}")
        assertTrue(narrow.size.height > narrow.size.width && narrow.size.width <= 400, "downwards: ${narrow.size}")
    }

    @Test
    fun composesWithoutLayingOutAgain() {
        val source = "flowchart TB\n" + (0 until 100).joinToString("\n") { i -> "  n$i[\"Service $i\"]\n  n${i / 2} -->|\"step $i\"| n$i" }
        val density = Density(1f)
        prepare(source, density)
        val prepared = prepare(source, density)
        fun first(content: @Composable () -> Unit): Long {
            val scene = ImageComposeScene(600, 450, density) { content() }
            val start = System.nanoTime()
            scene.render(0)
            return ((System.nanoTime() - start) / 1000).also { scene.close() }
        }
        first { MaradonaDiagram(source, Modifier.fillMaxSize(), theme) }
        first { MaradonaPreparedDiagram(prepared) }
        val start = System.nanoTime(); prepare(source, density); val preparing = (System.nanoTime() - start) / 1000
        val usual = (1..5).minOf { first { MaradonaDiagram(source, Modifier.fillMaxSize(), theme, viewportCullingEnabled = false) } }
        val ours = (1..5).minOf { first { MaradonaPreparedDiagram(prepared) } }
        println("PREPARED first frame of 100 nodes: MaradonaDiagram ${usual}us, prepared ${ours}us, preparing ${preparing}us")
        assertTrue(ours < usual, "prepared $ours us, MaradonaDiagram $usual us")
    }
}
