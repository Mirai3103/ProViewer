package com.proviewer.app.reader.display

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer

/**
 * Draws the content through the colour filter [matrix] (see [displayColorMatrix]); null leaves it
 * alone. The content is recorded into one graphics layer that carries the filter, so the pager
 * pages, the zoomable units and the Webtoon viewport are all filtered by the GPU as a whole.
 * Pass a matrix that is remembered per settings value: a new array re-creates the filter.
 */
@Composable
fun Modifier.displayFilter(matrix: FloatArray?): Modifier {
    if (matrix == null) return this
    val layer = rememberGraphicsLayer()
    val filter = remember(matrix) { ColorFilter.colorMatrix(ColorMatrix(matrix)) }
    return this.drawWithContent {
        layer.colorFilter = filter
        layer.record { this@drawWithContent.drawContent() }
        drawLayer(layer)
    }
}
