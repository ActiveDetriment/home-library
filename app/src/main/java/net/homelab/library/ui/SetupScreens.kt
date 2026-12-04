package net.homelab.library.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import net.homelab.library.data.ApiException
import net.homelab.library.data.KavitaApi
import net.homelab.library.data.LocalLibrary
import net.homelab.library.data.Prefs

private val bigField = Modifier.fillMaxWidth()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupScreen(api: KavitaApi, prefs: Prefs, onDone: () -> Unit) {
    var server by remember { mutableStateOf(prefs.serverUrl.ifBlank { "http://192.168.1.20:5000" }) }
    var user by remember { mutableStateOf(prefs.username) }
    var pass by remember { mutableStateOf("") }
    var showPass by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var noDownloadWarning by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Home Library") },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Forest, titleContentColor = Color.White),
            )
        },
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Connect to the library", style = MaterialTheme.typography.titleLarge)
            Text(
                "This only needs doing once. Use the same name and password as the Kavita website.",
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedTextField(
                value = server, onValueChange = { server = it }, singleLine = true,
                label = { Text("Library address") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                textStyle = MaterialTheme.typography.bodyLarge, modifier = bigField,
            )
            OutlinedTextField(
                value = user, onValueChange = { user = it }, singleLine = true,
                label = { Text("Username") },
                textStyle = MaterialTheme.typography.bodyLarge, modifier = bigField,
            )
            OutlinedTextField(
                value = pass, onValueChange = { pass = it }, singleLine = true,
                label = { Text("Password") },
                visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    TextButton(onClick = { showPass = !showPass }) { Text(if (showPass) "Hide" else "Show", fontSize = 16.sp) }
                },
                textStyle = MaterialTheme.typography.bodyLarge, modifier = bigField,
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge) }
            Button(
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            val r = api.login(server, user.trim(), pass)
                            if (r.canDownload) onDone() else noDownloadWarning = true
                        } catch (e: ApiException) {
                            error = e.message
                        } catch (e: Exception) {
                            error = "Something went wrong: ${e.message}"
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy && server.isNotBlank() && user.isNotBlank() && pass.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().height(60.dp),
            ) {
                if (busy) CircularProgressIndicator(color = Color.White) else Text("Connect", fontSize = 22.sp)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "At home, the address is usually http://192.168.1.20:5000. Away from home it works the same as long as Tailscale is switched on.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    if (noDownloadWarning) {
        AlertDialog(
            onDismissRequest = { noDownloadWarning = false; onDone() },
            title = { Text("Signed in") },
            text = {
                Text(
                    "You can browse, but this account isn't allowed to download books yet. " +
                        "Ask whoever runs the library to turn on \"Download\" for you in Kavita (Settings → Users).",
                )
            },
            confirmButton = { Button(onClick = { noDownloadWarning = false; onDone() }) { Text("OK") } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(prefs: Prefs, lib: LocalLibrary, onBack: () -> Unit, onSignedOut: () -> Unit) {
    val context = LocalContext.current
    var confirmSignOut by remember { mutableStateOf(false) }
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
    }
    val count = lib.books.value.count { it.saved }
    val usedMb = remember(count) { lib.booksDir.listFiles()?.sumOf { it.length() }?.div(1_000_000) ?: 0L }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Forest, titleContentColor = Color.White),
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Library", style = MaterialTheme.typography.titleMedium)
            Text(prefs.serverUrl, style = MaterialTheme.typography.bodyLarge)
            Text("Signed in as ${prefs.username}", style = MaterialTheme.typography.bodyLarge)
            HorizontalDivider()
            Text("On this phone", style = MaterialTheme.typography.titleMedium)
            Text("$count books, about $usedMb MB", style = MaterialTheme.typography.bodyLarge)
            HorizontalDivider()
            OutlinedButton(onClick = { confirmSignOut = true }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                Text("Sign out")
            }
            Text("Version $version", style = MaterialTheme.typography.bodySmall)
        }
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Sign out?") },
            text = { Text("Your downloaded books stay on the phone. You'll need the password to sign back in.") },
            confirmButton = {
                Button(onClick = { confirmSignOut = false; prefs.signOut(); onSignedOut() }) { Text("Sign out") }
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
        )
    }
}
