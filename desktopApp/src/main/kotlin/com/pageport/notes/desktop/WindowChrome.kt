package com.pageport.notes.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.awt.ComposeWindow
import java.awt.Frame
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Rectangle
import java.awt.event.WindowEvent
import java.awt.event.WindowStateListener
import kotlin.math.abs

private enum class WindowControl { MINIMIZE, MAXIMIZE, RESTORE, CLOSE }

/**
 * Client-side window title bar used on Linux (Wayland/X11), where the window manager
 * decorations cannot follow the app theme. Compose provides the borderless resize edges via
 * WindowDecoration.Undecorated; this bar adds the title, drag-to-move/double-click-maximize
 * and the minimize/maximize/close controls in the active Pageport theme.
 */
@Composable
fun CustomTitleBar(
  title: String,
  window: ComposeWindow,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var maximized by remember(window) {
    mutableStateOf((window.extendedState and Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH)
  }
  var restoreBounds by remember(window) { mutableStateOf<Rectangle?>(null) }
  val lastClickAt = remember(window) { longArrayOf(0L) }

  DisposableEffect(window) {
    val listener =
      WindowStateListener { event: WindowEvent ->
        maximized = (event.newState and Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH
      }
    window.addWindowStateListener(listener)
    onDispose { window.removeWindowStateListener(listener) }
  }

  fun toggleMaximize() {
    if ((window.extendedState and Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH) {
      window.extendedState = Frame.NORMAL
      restoreBounds?.let { window.bounds = it }
      restoreBounds = null
    } else {
      restoreBounds = window.bounds
      window.extendedState = Frame.MAXIMIZED_BOTH
    }
  }

  Column(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)) {
    Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
      Box(
        Modifier
          .weight(1f)
          .fillMaxHeight()
          .pointerInput(window) {
            awaitEachGesture {
              val down = awaitFirstDown(requireUnconsumed = false)
              val startPointer = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()
              val startWindow = window.location
              var dragging = false
              var dx = 0f
              var dy = 0f
              while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                val delta = change.positionChange()
                dx += delta.x
                dy += delta.y
                if (!dragging && abs(dx) + abs(dy) > viewConfiguration.touchSlop) dragging = true
                if (dragging) {
                  if ((window.extendedState and Frame.MAXIMIZED_BOTH) != Frame.MAXIMIZED_BOTH) {
                    val nowPointer = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()
                    if (startPointer != null && nowPointer != null) {
                      window.location =
                        Point(
                          startWindow.x + (nowPointer.x - startPointer.x),
                          startWindow.y + (nowPointer.y - startPointer.y),
                        )
                    }
                  }
                  change.consume()
                }
                if (!change.pressed) break
              }
              if (!dragging) {
                val now = System.currentTimeMillis()
                if (now - lastClickAt[0] <= 400L) {
                  toggleMaximize()
                  lastClickAt[0] = 0L
                } else {
                  lastClickAt[0] = now
                }
              }
            }
          }
      ) {
        Row(
          Modifier.align(Alignment.CenterStart).padding(start = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Image(
            painter = painterResource("pageport.png"),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Text(
            title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      WindowControlButton(WindowControl.MINIMIZE) {
        window.extendedState = window.extendedState or Frame.ICONIFIED
      }
      WindowControlButton(if (maximized) WindowControl.RESTORE else WindowControl.MAXIMIZE, onClick = ::toggleMaximize)
      WindowControlButton(WindowControl.CLOSE, isClose = true, onClick = onClose)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
  }
}

@Composable
private fun WindowControlButton(kind: WindowControl, isClose: Boolean = false, onClick: () -> Unit) {
  val interaction = remember { MutableInteractionSource() }
  val hovered by interaction.collectIsHoveredAsState()
  val background =
    when {
      hovered && isClose -> Color(0xFFE81123)
      hovered -> MaterialTheme.colorScheme.surfaceVariant
      else -> Color.Transparent
    }
  val tint =
    when {
      hovered && isClose -> Color.White
      else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
  Box(
    Modifier
      .fillMaxHeight()
      .width(42.dp)
      .hoverable(interaction)
      .clickable(onClick = onClick)
      .background(background),
    contentAlignment = Alignment.Center,
  ) {
    Canvas(Modifier.size(12.dp)) { drawWindowControlGlyph(kind, tint) }
  }
}

private fun DrawScope.drawWindowControlGlyph(kind: WindowControl, color: Color) {
  val w = size.width
  val h = size.height
  val stroke = w * 0.10f
  when (kind) {
    WindowControl.MINIMIZE -> {
      drawLine(
        color,
        Offset(w * 0.12f, h * 0.56f),
        Offset(w * 0.88f, h * 0.56f),
        strokeWidth = stroke,
        cap = StrokeCap.Round,
      )
    }
    WindowControl.MAXIMIZE -> {
      drawRect(
        color,
        Offset(w * 0.16f, h * 0.16f),
        Size(w * 0.68f, h * 0.68f),
        style = Stroke(width = stroke),
      )
    }
    WindowControl.RESTORE -> {
      drawRect(
        color,
        Offset(w * 0.28f, h * 0.12f),
        Size(w * 0.56f, h * 0.56f),
        style = Stroke(width = stroke),
      )
      drawRect(
        color,
        Offset(w * 0.12f, h * 0.32f),
        Size(w * 0.56f, h * 0.56f),
        style = Stroke(width = stroke),
      )
    }
    WindowControl.CLOSE -> {
      drawLine(
        color,
        Offset(w * 0.18f, h * 0.18f),
        Offset(w * 0.82f, h * 0.82f),
        strokeWidth = stroke,
        cap = StrokeCap.Round,
      )
      drawLine(
        color,
        Offset(w * 0.82f, h * 0.18f),
        Offset(w * 0.18f, h * 0.82f),
        strokeWidth = stroke,
        cap = StrokeCap.Round,
      )
    }
  }
}
