package net.homelab.library.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Colours for the three reading themes. */
data class ReaderColors(val bg: Color, val fg: Color, val link: Color, val bgCss: String, val fgCss: String, val linkCss: String)

fun readerColors(theme: String): ReaderColors = when (theme) {
    "sepia" -> ReaderColors(Color(0xFFF4ECD8), Color(0xFF3B2F1E), Color(0xFF6B4A1E), "#F4ECD8", "#3B2F1E", "#6B4A1E")
    "night" -> ReaderColors(Color(0xFF000000), Color(0xFFD8D8D8), Color(0xFF8AB4F8), "#000000", "#D8D8D8", "#8AB4F8")
    else -> ReaderColors(Color(0xFFFFFFFF), Color(0xFF1A1A1A), Color(0xFF1A4F8B), "#FFFFFF", "#1A1A1A", "#1A4F8B")
}

private val barColor = Color(0xF02E4A3B)

/** Top bar shown when the middle of the page is tapped. */
@Composable
fun ReaderTopBar(title: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .background(barColor)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = onBack,
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF2E4A3B)),
        ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Back", fontSize = 18.sp)
        }
        Spacer(Modifier.width(12.dp))
        Text(
            title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
    }
}

/** Big, plain controls: text size, colours, font. */
@Composable
fun ReaderSettingsPanel(
    textZoom: Int,
    theme: String,
    plainFont: Boolean,
    onZoom: (Int) -> Unit,
    onTheme: (String) -> Unit,
    onPlainFont: (Boolean) -> Unit,
    extra: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .background(barColor)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Text size", color = Color.White, fontSize = 18.sp, modifier = Modifier.width(110.dp))
            BigButton("A−", Modifier.weight(1f)) { onZoom((textZoom - 15).coerceAtLeast(70)) }
            Spacer(Modifier.width(10.dp))
            Text("$textZoom%", color = Color.White, fontSize = 18.sp)
            Spacer(Modifier.width(10.dp))
            BigButton("A+", Modifier.weight(1f)) { onZoom((textZoom + 15).coerceAtMost(300)) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Colours", color = Color.White, fontSize = 18.sp, modifier = Modifier.width(102.dp))
            ChoiceButton("Day", theme == "day", Modifier.weight(1f)) { onTheme("day") }
            ChoiceButton("Sepia", theme == "sepia", Modifier.weight(1f)) { onTheme("sepia") }
            ChoiceButton("Night", theme == "night", Modifier.weight(1f)) { onTheme("night") }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Font", color = Color.White, fontSize = 18.sp, modifier = Modifier.width(102.dp))
            ChoiceButton("Book's", !plainFont, Modifier.weight(1f)) { onPlainFont(false) }
            ChoiceButton("Plain", plainFont, Modifier.weight(1f)) { onPlainFont(true) }
        }
        extra()
    }
}

@Composable
fun BigButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier.height(52.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF2E4A3B)),
    ) { Text(label, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
}

@Composable
fun ChoiceButton(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    if (selected) {
        Button(
            onClick = onClick, modifier = modifier.height(50.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF2E4A3B)),
        ) { Text(label, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
    } else {
        OutlinedButton(
            onClick = onClick, modifier = modifier.height(50.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
        ) { Text(label, fontSize = 17.sp, maxLines = 1) }
    }
}
