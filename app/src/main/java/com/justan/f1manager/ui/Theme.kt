package com.justan.f1manager.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.layout.PaddingValues as Paddings

val Cream = Color(0xFFF4EFE4)
val CreamDark = Color(0xFFEAE3D4)
val CardBg = Color(0xFFFFFDF8)
val Ink = Color(0xFF1F2A22)
val InkSoft = Color(0xFF6E7469)
val Forest = Color(0xFF1F5A3D)
val ForestDark = Color(0xFF143D29)
val Amber = Color(0xFFD9A441)
val Wine = Color(0xFFB23A2B)
val Hairline = Color(0xFFE1D9C9)
val TrackBg = Color(0xFF26372B)

private val scheme = lightColorScheme(
    primary = Forest,
    onPrimary = Color(0xFFFFFBF2),
    secondary = Amber,
    background = Cream,
    onBackground = Ink,
    surface = CardBg,
    onSurface = Ink,
    surfaceVariant = CreamDark,
    onSurfaceVariant = InkSoft,
    error = Wine
)

@Composable
fun F1ManagerTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme) {
        Surface(color = Cream, contentColor = Ink) { content() }
    }
}

@Composable
fun SerifTitle(text: String, size: Int = 26, color: Color = Ink, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Start) {
    Text(
        text = text,
        modifier = modifier,
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Bold,
        fontSize = size.sp,
        lineHeight = (size * 1.12f).sp,
        color = color,
        textAlign = align
    )
}

@Composable
fun Label(text: String, color: Color = InkSoft, size: Int = 11, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        modifier = modifier,
        fontSize = size.sp,
        letterSpacing = 1.4.sp,
        fontWeight = FontWeight.SemiBold,
        color = color
    )
}

@Composable
fun Mono(text: String, size: Int = 14, color: Color = Ink, modifier: Modifier = Modifier, weight: FontWeight = FontWeight.Medium, maxLines: Int = 1) {
    Text(text = text, modifier = modifier, fontFamily = FontFamily.Monospace, fontSize = size.sp, color = color, fontWeight = weight, maxLines = maxLines)
}

@Composable
fun SoftCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    background: Color = CardBg,
    padding: Dp = 16.dp,
    border: Color = Hairline,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(18.dp)
    val base = modifier
        .clip(shape)
        .background(background)
        .border(1.dp, border, shape)
    val clickMod = if (onClick != null) base.clickable { onClick() } else base
    Box(modifier = clickMod.padding(padding)) { content() }
}

@Composable
fun PrimaryButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = Forest,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(52.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = color,
            contentColor = Color(0xFFFFFBF2),
            disabledContainerColor = Color(0xFFCFC8B9),
            disabledContentColor = Color(0xFF8C887B)
        ),
        contentPadding = Paddings(horizontal = 18.dp, vertical = 0.dp)
    ) {
        Text(text = text, fontWeight = FontWeight.Bold, fontSize = 15.sp, letterSpacing = 0.4.sp)
    }
}

@Composable
fun GhostButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = 44.dp,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(height),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.Transparent,
            contentColor = Forest,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = Color(0xFFA9A697)
        ),
        border = BorderStroke(1.dp, if (enabled) Forest.copy(alpha = 0.5f) else Hairline),
        contentPadding = Paddings(horizontal = 14.dp, vertical = 0.dp)
    ) {
        Text(text = text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    }
}

@Composable
fun TeamBar(color: Color, modifier: Modifier = Modifier, height: Dp = 22.dp) {
    Box(modifier = modifier.width(5.dp).height(height).clip(RoundedCornerShape(3.dp)).background(color))
}

@Composable
fun Dot(color: Color, size: Dp = 10.dp, modifier: Modifier = Modifier) {
    Box(modifier = modifier.size(size).clip(CircleShape).background(color))
}

@Composable
fun TopBar(
    title: String? = null,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            Box(
                modifier = Modifier.size(40.dp).clip(CircleShape).background(CreamDark).clickable { onBack() },
                contentAlignment = Alignment.Center
            ) { Text("‹", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Ink) }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            if (title != null) SerifTitle(title, size = 22)
            if (subtitle != null) Text(subtitle, fontSize = 12.sp, color = InkSoft, modifier = Modifier.padding(top = 2.dp))
        }
        if (trailing != null) trailing()
    }
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Row(modifier = modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(text, color = Ink)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f).height(1.dp).background(Hairline))
    }
}

@Composable
fun StatChip(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color = Ink) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(CreamDark.copy(alpha = 0.7f))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(
            text = label.uppercase(),
            fontSize = 9.sp,
            letterSpacing = 1.0.sp,
            lineHeight = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = InkSoft,
            maxLines = 2
        )
        Spacer(Modifier.height(3.dp))
        Mono(value, size = 14, color = valueColor, weight = FontWeight.Bold, modifier = Modifier.fillMaxWidth(), maxLines = 1)
    }
}

/** Equal-width KPI row: every chip gets the same width and height so the last one never gets squeezed. */
@Composable
fun StatRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
        content = content
    )
}

@Composable
fun RowScope.StatCell(label: String, value: String, valueColor: Color = Ink) {
    StatChip(label, value, Modifier.weight(1f).fillMaxHeight(), valueColor)
}

@Composable
fun Meter(progress: Float, modifier: Modifier = Modifier, color: Color = Forest, track: Color = CreamDark, height: Dp = 8.dp) {
    Box(modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(height)).background(track)) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(height).clip(RoundedCornerShape(height)).background(color))
    }
}

@Composable
fun EmptyHint(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, color = InkSoft, fontSize = 13.sp, textAlign = TextAlign.Center)
    }
}

fun money(m: Double): String = when {
    kotlin.math.abs(m) < 0.005 -> "$0.0M"
    m >= 100.0 -> "$%.1fM".format(m)
    else -> "$%.2fM".format(m)
}

fun money2(m: Double): String = "$%.2fM".format(m)

@Composable
fun DividerLine(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(Hairline))
}

@Composable
fun RowSpace(height: Dp = 12.dp) { Spacer(Modifier.height(height)) }

@Composable
fun Chip(text: String, active: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (active) Forest else CardBg)
            .border(1.dp, if (active) Forest else Hairline, shape)
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(text, color = if (active) Color(0xFFFFFBF2) else Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun Tag(text: String, color: Color = Amber, modifier: Modifier = Modifier) {
    Box(modifier.clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = 0.16f)).padding(horizontal = 7.dp, vertical = 3.dp)) {
        Text(text.uppercase(), color = color, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
    }
}

@Composable
fun VSpace(h: Dp) { Spacer(Modifier.height(h)) }

@Composable
fun HSpace(w: Dp) { Spacer(Modifier.width(w)) }

val ScreenPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)

@Composable
fun ControlsSettingsDialog(
    sliderHoldMode: Boolean,
    onSelectHoldMode: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(22.dp), color = CardBg) {
            Column(Modifier.padding(20.dp)) {
                Label("Controls · Throttle & Brake", color = Forest)
                VSpace(4.dp)
                SerifTitle("Slider behavior", size = 24)
                VSpace(4.dp)
                Text(
                    "Choose what happens when you lift your finger off the throttle/brake slider.",
                    fontSize = 12.sp, color = InkSoft, lineHeight = 17.sp
                )
                VSpace(14.dp)
                SliderModeOptionCard(
                    title = "Jump back to 0 (Coast)",
                    desc = "Releasing your finger springs the slider back to 0% neutral coast.",
                    selected = !sliderHoldMode,
                    onClick = { onSelectHoldMode(false) }
                )
                VSpace(10.dp)
                SliderModeOptionCard(
                    title = "Stay at set speed / position (Hold)",
                    desc = "Slider stays at the throttle or brake level you set until you move it again (tap center line for 0% coast).",
                    selected = sliderHoldMode,
                    onClick = { onSelectHoldMode(true) }
                )
                VSpace(16.dp)
                PrimaryButton("Done", modifier = Modifier.fillMaxWidth()) { onDismiss() }
            }
        }
    }
}

@Composable
private fun SliderModeOptionCard(
    title: String,
    desc: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) Forest.copy(alpha = 0.08f) else Cream.copy(alpha = 0.65f))
            .border(if (selected) 1.6.dp else 1.dp, if (selected) Forest else Hairline, shape)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .size(18.dp)
                .clip(CircleShape)
                .border(1.8.dp, if (selected) Forest else InkSoft, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(Forest))
            }
        }
        HSpace(12.dp)
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (selected) Forest else Ink)
            VSpace(2.dp)
            Text(desc, fontSize = 12.sp, color = InkSoft, lineHeight = 16.sp)
        }
    }
}
