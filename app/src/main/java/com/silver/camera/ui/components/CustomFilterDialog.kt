package com.silver.camera.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import com.silver.camera.model.CUSTOM_ACCENT_PALETTE
import com.silver.camera.model.CustomWbTarget
import com.silver.camera.model.DngDevelopRecipe
import com.silver.camera.model.FilmStock
import com.silver.camera.model.FilterDialogState
import com.silver.camera.ui.glass.LiquidGlassPanel
import com.silver.camera.ui.glass.LiquidGlassPill
import com.silver.camera.ui.theme.SilverColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CustomFilterDialog(
    dialogState: FilterDialogState,
    canHideOrDelete: Boolean,
    hasHiddenBuiltIns: Boolean,
    onDismiss: () -> Unit,
    onSaveNew: (
        displayName: String,
        shortLabel: String,
        accentColorArgb: Long,
        wbTarget: CustomWbTarget,
        defaultHalation: Boolean,
    ) -> Unit,
    onUpdateCustom: (
        id: String,
        displayName: String,
        shortLabel: String,
        accentColorArgb: Long,
        wbTarget: CustomWbTarget,
        defaultHalation: Boolean,
    ) -> Unit,
    onDeleteCustom: (id: String) -> Unit,
    onHideBuiltIn: (FilmStock) -> Unit,
    onRestoreBuiltIns: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.62f))
            .clickable(onClick = onDismiss)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(modifier = Modifier.clickable(enabled = false, onClick = {})) {
            when (dialogState) {
                is FilterDialogState.CreateFromDng -> {
                    FilterEditorCard(
                        title = "NEW DNG FILTER",
                        subtitle = dialogState.sourceFileName,
                        recipe = dialogState.recipe,
                        initialName = dialogState.suggestedName,
                        initialShort = dialogState.suggestedShortLabel,
                        initialAccent = CUSTOM_ACCENT_PALETTE.first(),
                        initialWb = if (dialogState.recipe.temperatureKelvin != null) {
                            CustomWbTarget.DNG_TEMPERATURE
                        } else {
                            CustomWbTarget.DAYLIGHT_5500K
                        },
                        initialHalation = false,
                        confirmLabel = "SAVE & USE",
                        destructiveLabel = null,
                        onDismiss = onDismiss,
                        onConfirm = onSaveNew,
                        onDestructive = {},
                    )
                }

                is FilterDialogState.EditCustom -> {
                    val f = dialogState.filter
                    FilterEditorCard(
                        title = "EDIT FILTER",
                        subtitle = if (f.supportsBwFilters) "B&W DNG Recipe" else "Color DNG Recipe",
                        recipe = f.recipe,
                        initialName = f.displayName,
                        initialShort = f.shortLabel,
                        initialAccent = f.accentColorArgb,
                        initialWb = f.wbTarget,
                        initialHalation = f.defaultHalation,
                        confirmLabel = "SAVE",
                        destructiveLabel = if (canHideOrDelete) "DELETE" else null,
                        onDismiss = onDismiss,
                        onConfirm = { name, short, accent, wb, hal ->
                            onUpdateCustom(f.id, name, short, accent, wb, hal)
                        },
                        onDestructive = { onDeleteCustom(f.id) },
                    )
                }

                is FilterDialogState.BuiltInActions -> {
                    val stock = dialogState.stock
                    val accent = Color(stock.accentColorArgb)
                    LiquidGlassPanel(
                        accentColor = accent,
                        accentStrength = 0.25f,
                        contentPadding = PaddingValues(20.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text(
                                text = stock.displayName.uppercase(),
                                style = MaterialTheme.typography.titleMedium,
                                color = SilverColors.GlassTextPrimary,
                            )
                            Text(
                                text = stock.subtitle,
                                style = MaterialTheme.typography.labelMedium,
                                color = SilverColors.GlassTextSecondary,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            ) {
                                if (hasHiddenBuiltIns) {
                                    LiquidGlassPill(
                                        onClick = onRestoreBuiltIns,
                                        accentColor = accent,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    ) {
                                        Text(
                                            text = "RESTORE ALL",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = SilverColors.GlassTextPrimary,
                                        )
                                    }
                                }
                                if (canHideOrDelete) {
                                    LiquidGlassPill(
                                        onClick = { onHideBuiltIn(stock) },
                                        accentColor = SilverColors.AlertCrimson,
                                        isActive = true,
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                    ) {
                                        Text(
                                            text = "HIDE FILM",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = SilverColors.AlertCrimson,
                                        )
                                    }
                                }
                                LiquidGlassPill(
                                    onClick = onDismiss,
                                    accentColor = accent,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                ) {
                                    Text(
                                        text = "CLOSE",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = SilverColors.GlassTextPrimary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterEditorCard(
    title: String,
    subtitle: String,
    recipe: DngDevelopRecipe,
    initialName: String,
    initialShort: String,
    initialAccent: Long,
    initialWb: CustomWbTarget,
    initialHalation: Boolean,
    confirmLabel: String,
    destructiveLabel: String?,
    onDismiss: () -> Unit,
    onConfirm: (String, String, Long, CustomWbTarget, Boolean) -> Unit,
    onDestructive: () -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    var shortLabel by remember(initialShort) { mutableStateOf(initialShort) }
    var accentArgb by remember(initialAccent) { mutableLongStateOf(initialAccent) }
    var wbTarget by remember(initialWb) { mutableStateOf(initialWb) }
    var halation by remember(initialHalation) { mutableStateOf(initialHalation) }

    val accent = Color(accentArgb)
    val badges = remember(recipe) { recipe.detectedEditBadges() }

    LiquidGlassPanel(
        accentColor = accent,
        accentStrength = 0.24f,
        contentPadding = PaddingValues(18.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = SilverColors.GlassTextPrimary,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = SilverColors.GlassTextMuted,
                )
            }

            if (badges.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    badges.forEach { badge ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(accent.copy(alpha = 0.16f))
                                .border(0.8.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = SilverColors.GlassTextPrimary,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GlassTextInput(
                    label = "NAME",
                    value = name,
                    onValueChange = { if (it.length <= 22) name = it },
                    accentColor = accent,
                    modifier = Modifier.weight(1.7f),
                )
                GlassTextInput(
                    label = "PILL",
                    value = shortLabel,
                    onValueChange = { if (it.length <= 5) shortLabel = it.uppercase() },
                    accentColor = accent,
                    modifier = Modifier.weight(1f),
                )
            }

            // Accent swatch row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "ACCENT",
                    style = MaterialTheme.typography.labelSmall,
                    color = SilverColors.GlassTextMuted,
                )
                CUSTOM_ACCENT_PALETTE.forEach { swatchArgb ->
                    val isSel = swatchArgb == accentArgb
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(Color(swatchArgb))
                            .border(
                                width = if (isSel) 2.dp else 1.dp,
                                color = if (isSel) Color.White else Color.White.copy(alpha = 0.25f),
                                shape = CircleShape,
                            )
                            .clickable { accentArgb = swatchArgb },
                    )
                }
            }

            // WB target selector
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CustomWbTarget.entries.forEach { target ->
                    if (target == CustomWbTarget.DNG_TEMPERATURE && recipe.temperatureKelvin == null) {
                        return@forEach
                    }
                    val label = if (target == CustomWbTarget.DNG_TEMPERATURE && recipe.temperatureKelvin != null) {
                        "${recipe.temperatureKelvin}K"
                    } else {
                        target.shortLabel
                    }
                    LiquidGlassPill(
                        onClick = { wbTarget = target },
                        accentColor = accent,
                        isActive = wbTarget == target,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (wbTarget == target) accent else SilverColors.GlassTextSecondary,
                        )
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                LiquidGlassPill(
                    onClick = { halation = !halation },
                    accentColor = SilverColors.ColorNight800TAccent,
                    isActive = halation,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = if (halation) "HALATION ON" else "HALATION OFF",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (halation) {
                            SilverColors.ColorNight800TAccent
                        } else {
                            SilverColors.GlassTextSecondary
                        },
                    )
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                if (destructiveLabel != null) {
                    LiquidGlassPill(
                        onClick = onDestructive,
                        accentColor = SilverColors.AlertCrimson,
                        isActive = true,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = destructiveLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = SilverColors.AlertCrimson,
                        )
                    }
                }
                LiquidGlassPill(
                    onClick = onDismiss,
                    accentColor = accent,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = "CANCEL",
                        style = MaterialTheme.typography.labelMedium,
                        color = SilverColors.GlassTextSecondary,
                    )
                }
                LiquidGlassPill(
                    onClick = { onConfirm(name, shortLabel, accentArgb, wbTarget, halation) },
                    accentColor = accent,
                    isActive = true,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = confirmLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = accent,
                    )
                }
            }
        }
    }
}

@Composable
private fun GlassTextInput(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = SilverColors.GlassTextMuted,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White.copy(alpha = 0.06f))
                .border(0.8.dp, accentColor.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.labelLarge.copy(color = SilverColors.GlassTextPrimary),
                cursorBrush = SolidColor(accentColor),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
