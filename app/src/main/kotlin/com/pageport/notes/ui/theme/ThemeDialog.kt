package com.pageport.notes.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pageport.notes.R
import com.pageport.notes.core.ThemeCatalog
import com.pageport.notes.core.ThemeId
import com.pageport.notes.core.ThemePalette

/** Theme picker: "System" plus the four shared themes, each with a little colour preview. */
@Composable
fun ThemeDialog(currentPreference: String?, onSelect: (String) -> Unit, onDismiss: () -> Unit) {
  val selected = ThemeCatalog.normalizePreference(currentPreference)
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.theme_dialog_title)) },
    text = {
      Column(Modifier.verticalScroll(rememberScrollState())) {
        ThemeRow(
          label = stringResource(R.string.theme_system),
          selected = selected == ThemeCatalog.PREF_SYSTEM,
          left = ThemeCatalog.palette(ThemeId.GITHUB_LIGHT_HIGH_CONTRAST),
          right = ThemeCatalog.palette(ThemeId.GITHUB_DARK_HIGH_CONTRAST),
          onClick = { onSelect(ThemeCatalog.PREF_SYSTEM) },
        )
        ThemeCatalog.all.forEach { palette ->
          ThemeRow(
            label = palette.displayName,
            selected = selected == palette.id.storageKey,
            left = palette,
            right = null,
            onClick = { onSelect(palette.id.storageKey) },
          )
        }
      }
    },
    confirmButton = {},
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
  )
}

@Composable
private fun ThemeRow(
  label: String,
  selected: Boolean,
  left: ThemePalette,
  right: ThemePalette?,
  onClick: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    ThemeSwatch(left, right)
    Spacer(Modifier.width(12.dp))
    Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    RadioButton(selected = selected, onClick = null)
  }
}

@Composable
private fun ThemeSwatch(left: ThemePalette, right: ThemePalette?) {
  Row(
    Modifier.size(width = 52.dp, height = 30.dp)
      .clip(RoundedCornerShape(6.dp))
      .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp))
  ) {
    SwatchHalf(left)
    if (right != null) SwatchHalf(right)
  }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.SwatchHalf(palette: ThemePalette) {
  Box(
    Modifier.weight(1f).fillMaxHeight().background(Color(palette.background)),
    contentAlignment = Alignment.Center,
  ) {
    Text("Aa", color = Color(palette.primary), fontSize = 10.sp, fontWeight = FontWeight.Bold)
  }
}
