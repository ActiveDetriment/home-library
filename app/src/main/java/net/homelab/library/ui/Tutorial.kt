package net.homelab.library.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class TourStep(val icon: ImageVector, val title: String, val body: String)

private val steps = listOf(
    TourStep(
        Icons.Filled.Info, "Welcome to Home Library",
        "Your books from the home library, on your phone.\n\nThis short guide shows you around. It takes about a minute.",
    ),
    TourStep(
        Icons.Filled.Home, "My Books",
        "Books saved on this phone. They work even without internet.\n\nTap a book to read it.\nPress and hold a book for more choices, like removing it.",
    ),
    TourStep(
        Icons.Filled.Search, "Find",
        "Look through everything in the library, or type a title in the search box.\n\nTap a book to see what it's about. Then tap \"Read now\", or \"Download to phone\" to keep it for reading offline.",
    ),
    TourStep(
        Icons.Filled.Favorite, "Favorites",
        "Books you'd like to read later.\n\nOn a book's page, tap \"Add to Favorites\".",
    ),
    TourStep(
        Icons.AutoMirrored.Filled.List, "History",
        "Every book you've started, newest first, so it's easy to pick up where you left off. This includes books read on the computer.",
    ),
    TourStep(
        Icons.Filled.Settings, "Settings",
        "The gear at the top right. Make the text bigger, choose colours that are easy on your eyes, and choose how pages turn.\n\nYou can see this guide again from Settings at any time.",
    ),
)

/** A simple step-by-step welcome guide, shown once after signing in (and from Settings). */
@Composable
fun WelcomeTour(onDone: () -> Unit) {
    var i by remember { mutableIntStateOf(0) }
    val step = steps[i]
    val last = i == steps.lastIndex
    Surface(Modifier.fillMaxSize(), color = Color.White) {
        Column(Modifier.fillMaxSize().padding(24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Step ${i + 1} of ${steps.size}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                if (!last) TextButton(onClick = onDone) { Text("Skip guide") }
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    Modifier.size(120.dp).background(ForestLight, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(step.icon, contentDescription = null, tint = Forest, modifier = Modifier.size(64.dp))
                }
                Spacer(Modifier.height(28.dp))
                Text(step.title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, color = Forest)
                Spacer(Modifier.height(18.dp))
                Text(step.body, style = MaterialTheme.typography.bodyLarge, fontSize = 22.sp, lineHeight = 31.sp, textAlign = TextAlign.Center)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (i > 0) {
                    OutlinedButton(onClick = { i-- }, modifier = Modifier.weight(1f).heightIn(min = 62.dp)) {
                        Text("Back", fontSize = 22.sp)
                    }
                }
                Button(
                    onClick = { if (last) onDone() else i++ },
                    modifier = Modifier.weight(1f).heightIn(min = 62.dp),
                ) { Text(if (last) "Start" else "Next", fontSize = 22.sp) }
            }
        }
    }
}
