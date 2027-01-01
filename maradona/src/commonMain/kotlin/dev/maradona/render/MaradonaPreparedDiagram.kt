package dev.maradona.render

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.maradona.layout.DiagramRect
import dev.maradona.layout.LayoutOptions
import dev.maradona.layout.SequenceLayoutOptions
import dev.maradona.model.Direction
import dev.maradona.model.MaradonaNodeClickEvent
import dev.maradona.parse.MaradonaDiagramModel
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A diagram measured and laid out ahead of time by [prepare], ready to be drawn by the composable of the same name.
 *
 * [MaradonaDiagram] measures and lays out in composition, on the main thread. Preparing does that work wherever the
 * caller runs it, and tells the caller how large the diagram is before anything is composed.
 *
 * @property size The diagram's size in pixels at [density].
 * @property density The density it was laid out for, and is drawn at. Preparing with a scaled density gives a scaled
 * diagram whose text and strokes stay crisp.
 */
@Immutable
class MaradonaPreparedDiagram internal constructor(
    val size: IntSize,
    val density: Density,
    internal val model: MaradonaDiagramModel,
    internal val theme: MaradonaTheme,
    internal val layoutOptions: LayoutOptions,
    private val key: Any,
    private val result: Any,
) {
    /** What was measured for [diagram], or null when that was for another diagram, theme or density. */
    internal fun resultFor(diagram: Any, theme: MaradonaTheme, density: Density): Any? = result.takeIf {
        key === diagram && this.theme == theme &&
            abs(this.density.density - density.density) < 1e-4f && abs(this.density.fontScale - density.fontScale) < 1e-4f
    }

    companion object {
        /**
         * Measures and lays out [model]. It touches no composition, so it may run on any thread, with a [textMeasurer]
         * that no other thread is using.
         *
         * Measuring is another matter. Except on Android, Compose keeps one cache of text styles for the whole program
         * and does not lock it, so text measured here while the app measures its own on the main thread can end the
         * program, even with a measurer and a font resolver of one's own. Give a [runMeasurement] that runs what it is
         * given on the main thread and waits for it: layout, the long part, then stays where it was called.
         *
         * Images inside labels are not resolved: a diagram that needs [LocalMaradonaImageResolver] is drawn by
         * [MaradonaDiagram]. Prepare again when a font the theme names has finished loading.
         *
         * @param availableWidth The width there is, in pixels at [density]. A diagram drawn sideways that does not fit
         * a width below 640 dp is laid out downwards instead, as [MaradonaDiagram] does with `autoDirection`.
         * @param runMeasurement Runs each measurement of a label, a short one at a time, and returns once it has run. It
         * may throw, to give the layout up.
         */
        fun prepare(
            model: MaradonaDiagramModel,
            theme: MaradonaTheme,
            textMeasurer: TextMeasurer,
            density: Density,
            layoutOptions: LayoutOptions = LayoutOptions(),
            availableWidth: Int = Int.MAX_VALUE,
            runMeasurement: (measure: () -> Unit) -> Unit = { it() },
        ): MaradonaPreparedDiagram {
            val labels = LabelMeasurer(textMeasurer, runMeasurement)
            var options = layoutOptions
            fun turns(direction: Direction, width: Float): Boolean =
                (direction == Direction.LR || direction == Direction.RL) &&
                    layoutOptions.directionOverride == null &&
                    availableWidth in 1 until with(density) { 640.dp.roundToPx() } &&
                    width > availableWidth

            val measured = when (model) {
                is MaradonaDiagramModel.FlowchartModel -> {
                    var measured = premeasureFlowchartLayout(model.chart, theme, layoutOptions, density, labels)
                    if (turns(model.chart.direction, measured.naturalLayout.width)) {
                        options = layoutOptions.copy(directionOverride = Direction.TB)
                        measured = premeasureFlowchartLayout(model.chart, theme, options, density, labels)
                    }
                    Measured(model.chart, measured, measured.naturalLayout.width, measured.naturalLayout.height)
                }
                is MaradonaDiagramModel.SequenceModel ->
                    premeasureSequenceLayout(model.diagram, theme, SequenceLayoutOptions(), density, labels).let { Measured(model.diagram, it, it.layout.width, it.layout.height) }
                is MaradonaDiagramModel.ClassModel -> {
                    var measured = premeasureClassLayout(model.diagram, theme, layoutOptions, density, labels)
                    if (turns(model.diagram.direction, measured.naturalLayout.width)) {
                        options = layoutOptions.copy(directionOverride = Direction.TB)
                        measured = premeasureClassLayout(model.diagram, theme, options, density, labels)
                    }
                    Measured(model.diagram, measured, measured.naturalLayout.width, measured.naturalLayout.height)
                }
                is MaradonaDiagramModel.StateModel -> {
                    var measured = premeasureStateLayout(model.diagram, theme, layoutOptions, density, labels)
                    if (turns(model.diagram.direction, measured.naturalLayout.width)) {
                        options = layoutOptions.copy(directionOverride = Direction.TB)
                        measured = premeasureStateLayout(model.diagram, theme, options, density, labels)
                    }
                    Measured(model.diagram, measured, measured.naturalLayout.width, measured.naturalLayout.height)
                }
                is MaradonaDiagramModel.ErModel -> {
                    var measured = premeasureErLayout(model.diagram, theme, layoutOptions, density, labels)
                    if (turns(model.diagram.direction, measured.naturalLayout.width)) {
                        options = layoutOptions.copy(directionOverride = Direction.TB)
                        measured = premeasureErLayout(model.diagram, theme, options, density, labels)
                    }
                    Measured(model.diagram, measured, measured.naturalLayout.width, measured.naturalLayout.height)
                }
                is MaradonaDiagramModel.MindmapModel ->
                    premeasureMindmapLayout(model.diagram, theme, layoutOptions, density, labels).let { Measured(model.diagram, it, it.layout.width, it.layout.height) }
                is MaradonaDiagramModel.GanttModel ->
                    premeasureGanttLayout(model.diagram, theme, layoutOptions, density, labels).let { Measured(model.diagram, it, it.layout.width, it.layout.height) }
                is MaradonaDiagramModel.PieModel ->
                    premeasurePieLayout(model.diagram, theme, layoutOptions, density, labels).let { Measured(model.diagram, it, it.layout.width, it.layout.height) }
                is MaradonaDiagramModel.GitGraphModel ->
                    premeasureGitGraphLayout(model.diagram, theme, layoutOptions, density, labels).let { Measured(model.diagram, it, it.layout.width, it.layout.height) }
                is MaradonaDiagramModel.TimelineModel ->
                    premeasureTimelineLayout(model.diagram, theme, layoutOptions, density, labels).let { Measured(model.diagram, it, it.layout.width, it.layout.height) }
                is MaradonaDiagramModel.JourneyModel ->
                    premeasureJourneyLayout(model.diagram, theme, layoutOptions, density, labels).let { Measured(model.diagram, it, it.layout.width, it.layout.height) }
                is MaradonaDiagramModel.QuadrantModel ->
                    premeasureQuadrantLayout(model.diagram, theme, layoutOptions, density, labels).let { Measured(model.diagram, it, it.layout.width, it.layout.height) }
                is MaradonaDiagramModel.XyChartModel ->
                    premeasureXyChartLayout(model.diagram, theme, layoutOptions, density, labels).let { Measured(model.diagram, it, it.layout.width, it.layout.height) }
                is MaradonaDiagramModel.KanbanModel ->
                    premeasureKanbanLayout(model.diagram, theme, layoutOptions, density, labels).let { Measured(model.diagram, it, it.layout.width, it.layout.height) }
                is MaradonaDiagramModel.SankeyModel ->
                    premeasureSankeyLayout(model.diagram, theme, layoutOptions, density, labels).let { Measured(model.diagram, it, it.layout.width, it.layout.height) }
                is MaradonaDiagramModel.RequirementModel -> {
                    var measured = premeasureRequirementLayout(model.diagram, theme, layoutOptions, density, labels)
                    if (turns(model.diagram.direction, measured.naturalLayout.width)) {
                        options = layoutOptions.copy(directionOverride = Direction.TB)
                        measured = premeasureRequirementLayout(model.diagram, theme, options, density, labels)
                    }
                    Measured(model.diagram, measured, measured.naturalLayout.width, measured.naturalLayout.height)
                }
                is MaradonaDiagramModel.PacketModel ->
                    premeasurePacketLayout(model.diagram, theme, layoutOptions, density, labels).let { Measured(model.diagram, it, it.layout.width, it.layout.height) }
                is MaradonaDiagramModel.RadarModel ->
                    premeasureRadarLayout(model.diagram, theme, layoutOptions, density, labels).let { Measured(model.diagram, it, it.layout.width, it.layout.height) }
                is MaradonaDiagramModel.BlockModel ->
                    premeasureBlockLayout(model.diagram, theme, layoutOptions, density, labels).let { Measured(model.diagram, it, it.layout.width, it.layout.height) }
                is MaradonaDiagramModel.ArchitectureModel ->
                    premeasureArchitectureLayout(model.diagram, theme, layoutOptions, density, labels).let { Measured(model.diagram, it, it.layout.width, it.layout.height) }
                is MaradonaDiagramModel.TreemapModel ->
                    premeasureTreemapLayout(model.diagram, theme, layoutOptions, density, labels).let { Measured(model.diagram, it, it.layout.width, it.layout.height) }
                is MaradonaDiagramModel.C4Model ->
                    premeasureC4Layout(model.diagram, theme, layoutOptions, density, labels).let { Measured(model.diagram, it, it.layout.width, it.layout.height) }
                is MaradonaDiagramModel.ZenUmlModel ->
                    premeasureZenUmlLayout(model.diagram, theme, layoutOptions, density, labels).let { Measured(model.diagram, it, it.layout.width, it.layout.height) }
            }
            return MaradonaPreparedDiagram(
                size = IntSize(measured.width.roundToInt(), measured.height.roundToInt()),
                density = density,
                model = model,
                theme = theme,
                layoutOptions = options,
                key = measured.diagram,
                result = measured.result,
            )
        }
    }
}

private class Measured(val diagram: Any, val result: Any, val width: Float, val height: Float)

/** What a prepared diagram's composable uses instead of measuring and laying out itself. */
internal val LocalPremeasuredDiagram = staticCompositionLocalOf<MaradonaPreparedDiagram?> { null }

/** Everything is on screen, so nothing is skipped. */
private val everything: (Float, Float) -> DiagramRect? = { width, height ->
    DiagramRect(-width - 1000f, -height - 1000f, 3 * width + 2000f, 3 * height + 2000f)
}

/**
 * Draws [prepared] at exactly its [MaradonaPreparedDiagram.size], without measuring or laying it out again. It does not
 * zoom, pan or scale: for another size, prepare the diagram again at another density. It draws no background.
 *
 * @param onNodeClick Called when something in the diagram is activated. When null, a node with a link opens it, as in
 * [MaradonaDiagram].
 */
@Composable
fun MaradonaPreparedDiagram(
    prepared: MaradonaPreparedDiagram,
    modifier: Modifier = Modifier,
    onNodeClick: ((MaradonaNodeClickEvent) -> Unit)? = null,
) {
    CompositionLocalProvider(
        LocalDensity provides prepared.density,
        LocalMaradonaTheme provides prepared.theme,
        LocalMaradonaImageResolver provides null,
        LocalPremeasuredDiagram provides prepared,
    ) {
        PreparedContent(prepared, modifier, onNodeClick)
    }
}

@Composable
private fun PreparedContent(
    prepared: MaradonaPreparedDiagram,
    modifier: Modifier,
    onNodeClick: ((MaradonaNodeClickEvent) -> Unit)?,
) {
    val theme = prepared.theme
    val layoutOptions = prepared.layoutOptions
    when (val model = prepared.model) {
        is MaradonaDiagramModel.FlowchartModel -> MaradonaLayout(
            chart = model.chart,
            theme = theme,
            modifier = modifier,
            autoDirection = false,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.SequenceModel -> MaradonaSequenceLayout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            options = SequenceLayoutOptions(),
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.ClassModel -> MaradonaClassLayout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            autoDirection = false,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.StateModel -> MaradonaStateLayout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            autoDirection = false,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.ErModel -> MaradonaErLayout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            autoDirection = false,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.MindmapModel -> MaradonaMindmapLayout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.GanttModel -> MaradonaGanttLayout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.PieModel -> MaradonaPieLayout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.GitGraphModel -> MaradonaGitGraphLayout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.TimelineModel -> MaradonaTimelineLayout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.JourneyModel -> MaradonaJourneyLayout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.QuadrantModel -> MaradonaQuadrantLayout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.XyChartModel -> MaradonaXyChartLayout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.KanbanModel -> MaradonaKanbanLayout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.SankeyModel -> MaradonaSankeyLayout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.RequirementModel -> MaradonaRequirementLayout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            autoDirection = false,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.PacketModel -> MaradonaPacketLayout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.RadarModel -> MaradonaRadarLayout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.BlockModel -> MaradonaBlockLayout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.ArchitectureModel -> MaradonaArchitectureLayout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.TreemapModel -> MaradonaTreemapLayout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.C4Model -> MaradonaC4Layout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
        is MaradonaDiagramModel.ZenUmlModel -> MaradonaZenUmlLayout(
            diagram = model.diagram,
            theme = theme,
            modifier = modifier,
            layoutOptions = layoutOptions,
            viewportResolver = everything,
            onNodeClick = onNodeClick,
        )
    }
}
