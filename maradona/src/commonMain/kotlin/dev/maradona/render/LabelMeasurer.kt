package dev.maradona.render

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density

/**
 * Measures a diagram's labels with [measurer], each measurement inside [runMeasurement].
 *
 * Layout is long and measuring is short, and Compose does not let text be measured on two threads at once where it
 * draws with Skia. This is what lets a layout run on one thread and its measurements on another.
 */
@Immutable
internal class LabelMeasurer(
    private val measurer: TextMeasurer,
    private val runMeasurement: (measure: () -> Unit) -> Unit = { it() },
) {
    fun measure(
        text: AnnotatedString,
        style: TextStyle,
        constraints: Constraints,
        density: Density,
        maxLines: Int = Int.MAX_VALUE,
        placeholders: List<AnnotatedString.Range<Placeholder>> = emptyList(),
    ): TextLayoutResult {
        var result: TextLayoutResult? = null
        runMeasurement {
            result = measurer.measure(
                text = text,
                style = style,
                maxLines = maxLines,
                constraints = constraints,
                placeholders = placeholders,
                density = density,
            )
        }
        return checkNotNull(result) { "runMeasurement returned without running the measurement." }
    }
}

/** A [LabelMeasurer] for layout in composition, where measuring and layout share a thread. */
@Composable
internal fun rememberLabelMeasurer(): LabelMeasurer {
    val measurer = rememberTextMeasurer()
    return remember(measurer) { LabelMeasurer(measurer) }
}
