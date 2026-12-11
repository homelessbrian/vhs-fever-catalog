package org.vhsfever.review

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The review app's design system: tokens and shared components in one place.
 * Screens compose these instead of hand-rolling colors, sizes and buttons.
 * Palette values are the app's existing Ink navy / gold / cream look.
 */
object C {
    val bg = Color(0xFF121014)
    val panel = Color(0xFF1C191F)
    val panel2 = Color(0xFF2A2530)
    val line = Color(0xFF3A333C)
    val text = Color(0xFFF1EAE0)
    val muted = Color(0xFFB9AEA3)
    val gold = Color(0xFFF2A93B)
    val good = Color(0xFF5CC48A)
    val bad = Color(0xFFE86A5C)
    val blue = Color(0xFFA9D0FF)
    val blueBg = Color(0xFF1E3550)
    val warnBg = Color(0xFF4A3A14)
    val warn = Color(0xFFFFD98A)
    val curtain = Color(0xFF9E1B22)
    // Text/icon color that sits on a filled gold, good or bad surface.
    val onGold = Color(0xFF1A1206)
    val onGood = Color(0xFF0D2416)
    val onBad = Color(0xFF2B100C)
    val onBadStrong = Color(0xFF2A0C08)
    // Tinted fills and their matching text, for status tags and buttons.
    val goodBg = Color(0xFF1F3D27)
    val goodText = Color(0xFFA8E6B4)
    val badBg = Color(0xFF3D1F1B)
    val badText = Color(0xFFFFB3AA)
    val chosenBg = Color(0xFF1A2A1F)
    val notMatched = Color(0xFFFFAA3C)
    // Overlays on pictures and the toast pill.
    val scrim = Color(0x88000000)
    val scrimStrong = Color(0x99000000)
    val toastBg = Color(0xF02A2530)
}

/** Spacing on a 4dp grid. Screen edge padding is [screen]. */
object Space {
    val xxs = 4.dp
    val xs = 8.dp
    val sm = 12.dp
    val md = 16.dp
    val lg = 24.dp
    val xl = 32.dp
    val screen = 16.dp
}

/** Type scale. Nothing readable below [bodySmall]; nothing tappable below [label]. */
object Type {
    val display = 36.sp
    val headline = 28.sp
    val headlineSmall = 24.sp
    val titleLarge = 22.sp
    val title = 18.sp
    val titleSmall = 14.sp
    val bodyLarge = 16.sp
    val body = 14.sp
    val bodySmall = 12.sp
    val label = 14.sp
    val labelSmall = 12.sp
}

object Radius {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val pill = 24.dp
}

/** Minimum touch target, with at least [Space.xs] clear between neighbours. */
object Touch {
    val min = 48.dp
}

/** The one filled button. At least 48dp tall; callers may ask for taller. */
@Composable
fun VfButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
             container: Color = C.gold, content: Color = C.onGold, enabled: Boolean = true) {
    Button(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(Radius.md),
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = content),
        modifier = modifier.height(Touch.min)) {
        Text(label, fontSize = Type.label, fontWeight = FontWeight.Bold)
    }
}

/** A tappable text label with a real 48dp hit area, not a bare text link. */
@Composable
fun VfLinkButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
                 color: Color = C.gold, background: Color = Color.Transparent,
                 alignStart: Boolean = false, enabled: Boolean = true) {
    Box(modifier.height(Touch.min).clip(RoundedCornerShape(Radius.sm)).background(background)
        .clickable(enabled = enabled, onClick = onClick).padding(horizontal = Space.xs),
        contentAlignment = if (alignStart) Alignment.CenterStart else Alignment.Center) {
        Text(label, color = color, fontSize = Type.label, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The one selectable chip: 48dp tall, label type, gold when selected. */
@Composable
fun Chip(label: String, selected: Boolean, onClick: () -> Unit,
         selectedColor: Color = C.gold, selectedText: Color = C.onGold, enabled: Boolean = true) {
    Box(
        Modifier.height(Touch.min).clip(RoundedCornerShape(Radius.pill))
            .background(if (selected) selectedColor else C.panel)
            .border(1.dp, if (selected) selectedColor else C.line, RoundedCornerShape(Radius.pill))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = Space.md),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (selected) selectedText else C.text, fontSize = Type.label,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
    }
}

/** A small non-tappable status label. Tappable shelves use [Chip] instead. */
@Composable
fun Tag(label: String, bg: Color = C.panel2, fg: Color = C.muted) {
    Text(label, color = fg, fontSize = Type.labelSmall,
        modifier = Modifier.clip(RoundedCornerShape(Radius.md)).background(bg)
            .padding(horizontal = Space.xs, vertical = Space.xxs))
}

@Composable
fun SectionLabel(text: String, color: Color = C.muted) {
    Text(text.uppercase(), color = color, fontSize = Type.labelSmall,
        fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp)
}

/** The one card surface: panel fill, large radius, screen-grid padding. */
@Composable
fun VfCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.lg)).background(C.panel)
        .padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.xs)) { content() }
}

/** Screen header: one clear way back, title, and where you are. */
@Composable
fun VfHeader(title: String, sub: String? = null, onBack: (() -> Unit)? = null,
             action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.xxs, vertical = Space.xxs),
        verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = C.text)
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = C.text, fontSize = Type.titleLarge, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            sub?.let { Text(it, color = C.muted, fontSize = Type.bodySmall, maxLines = 1,
                overflow = TextOverflow.Ellipsis) }
        }
        action?.invoke()
    }
}

/** Loading state: spinner plus a plain label, never a black box. */
@Composable
fun LoadingState(label: String, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            CircularProgressIndicator(color = C.gold)
            Text(label, color = C.muted, fontSize = Type.body)
        }
    }
}

/** Empty state: plain guidance, plus the next action when there is one. */
@Composable
fun EmptyState(message: String, modifier: Modifier = Modifier,
               actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    Box(modifier.padding(Space.lg), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text(message, color = C.muted, fontSize = Type.body, textAlign = TextAlign.Center)
            if (actionLabel != null && onAction != null) VfButton(actionLabel, onAction)
        }
    }
}

/** Error state: plain words plus retry when retrying can help. */
@Composable
fun ErrorState(message: String, modifier: Modifier = Modifier,
               retryLabel: String? = null, onRetry: (() -> Unit)? = null) {
    Box(modifier.padding(Space.lg), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text(message, color = C.warn, fontSize = Type.body, textAlign = TextAlign.Center)
            if (retryLabel != null && onRetry != null) VfButton(retryLabel, onRetry)
        }
    }
}
