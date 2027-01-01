package app.vela.ui.icons

import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath

/** [Sym]'s glyph as a path for a plain Android canvas (the car's map), [SYM_VIEWPORT] wide and tall
 *  with its origin at the top left. */
internal fun ImageVector.androidPath(): android.graphics.Path {
    val out = android.graphics.Path()
    fun walk(g: VectorGroup, dx: Float, dy: Float) {
        for (n in g) when (n) {
            is VectorGroup -> walk(n, dx + n.translationX, dy + n.translationY)
            is VectorPath -> out.addPath(n.pathData.toPath().asAndroidPath(), dx, dy)
        }
    }
    walk(root, 0f, 0f)
    return out
}

internal const val SYM_VIEWPORT = 960f
