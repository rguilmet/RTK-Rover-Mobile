package com.rtkrover.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * Horizontally scrollable action row that surfaces subtle edge chevrons (`<` / `>`)
 * whenever off-screen buttons/chips are available to scroll into view.
 */
@Composable
fun ScrollableActionRow(
  modifier: Modifier = Modifier,
  edgeBgColor: Color = Color(0xFF151E29),
  horizontalSpacing: Dp = 6.dp,
  verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
  content: @Composable RowScope.() -> Unit
) {
  val scrollState = rememberScrollState()
  val scope = rememberCoroutineScope()

  Box(modifier = modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(scrollState),
      horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
      verticalAlignment = verticalAlignment,
      content = content
    )

    if (scrollState.canScrollBackward) {
      Box(
        modifier = Modifier
          .align(Alignment.CenterStart)
          .width(26.dp)
          .height(36.dp)
          .background(
            Brush.horizontalGradient(
              listOf(
                edgeBgColor.copy(alpha = 0.96f),
                edgeBgColor.copy(alpha = 0.72f),
                Color.Transparent
              )
            )
          )
          .clickable {
            scope.launch {
              scrollState.animateScrollTo((scrollState.value - 220).coerceAtLeast(0))
            }
          },
        contentAlignment = Alignment.CenterStart
      ) {
        Text(
          text = "<",
          color = Color(0xFF38BDF8),
          fontWeight = FontWeight.ExtraBold,
          fontSize = 15.sp,
          modifier = Modifier.padding(start = 2.dp, end = 6.dp)
        )
      }
    }

    if (scrollState.canScrollForward) {
      Box(
        modifier = Modifier
          .align(Alignment.CenterEnd)
          .width(26.dp)
          .height(36.dp)
          .background(
            Brush.horizontalGradient(
              listOf(
                Color.Transparent,
                edgeBgColor.copy(alpha = 0.72f),
                edgeBgColor.copy(alpha = 0.96f)
              )
            )
          )
          .clickable {
            scope.launch {
              scrollState.animateScrollTo((scrollState.value + 220).coerceAtMost(scrollState.maxValue))
            }
          },
        contentAlignment = Alignment.CenterEnd
      ) {
        Text(
          text = ">",
          color = Color(0xFF38BDF8),
          fontWeight = FontWeight.ExtraBold,
          fontSize = 15.sp,
          modifier = Modifier.padding(start = 6.dp, end = 2.dp)
        )
      }
    }
  }
}
