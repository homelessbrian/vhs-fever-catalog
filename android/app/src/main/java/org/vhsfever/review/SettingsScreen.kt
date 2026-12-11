package org.vhsfever.review

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import java.io.File

@Composable
fun SettingsScreen(m: AppModel, installApk: (File) -> Unit) {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        VfHeader("Settings", onBack = { m.back() })
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.md).padding(bottom = Space.lg),
            verticalArrangement = Arrangement.spacedBy(Space.md)) {

            VfCard {
                SectionLabel("Save reviews to GitHub", C.gold)
                if (m.token.isNotBlank()) {
                    Text("Signed in as ${m.githubUser}", color = C.text)
                    Text(m.syncStatus, color = C.muted, fontSize = Type.body)
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                        VfButton("Sync now", onClick = { m.syncNow() })
                        TextButton(onClick = { m.signOut() }, modifier = Modifier.height(Touch.min)) { Text("Remove token", color = C.muted) }
                    }
                } else {
                    var token by remember { mutableStateOf("") }
                    var err by remember { mutableStateOf<String?>(null) }
                    var busy by remember { mutableStateOf(false) }
                    Text("Paste a GitHub token once. Your reviews are always kept on this phone; the token lets the app back them up to your repo and update itself.",
                        color = C.muted, fontSize = Type.body)
                    VfLinkButton("How to make one ↗", onClick = {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/settings/personal-access-tokens/new")))
                    }, alignStart = true)
                    Text("Fine-grained token → Repository access: only vhs-fever-catalog → Permissions: Contents “Read and write”, Actions “Read-only”.",
                        color = C.muted, fontSize = Type.bodySmall)
                    OutlinedTextField(token, { token = it }, singleLine = true, label = { Text("GitHub token") },
                        visualTransformation = PasswordVisualTransformation(), colors = fieldColors(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
                    err?.let { Text(it, color = C.bad, fontSize = Type.body) }
                    VfButton(if (busy) "Checking…" else "Save token", enabled = token.isNotBlank() && !busy,
                        onClick = { busy = true; m.saveToken(token) { e -> err = e; busy = false; if (e == null) { token = ""; m.showToast("Token saved") } } })
                }
            }

            CurtainCard(m)

            VfCard {
                SectionLabel("App updates", C.gold)
                Text("This is version ${BuildConfig.VERSION_NAME}", color = C.text)
                m.updateStatus?.let { Text(it, color = C.muted, fontSize = Type.body) }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    if (m.pendingUpdate != null) VfButton("Install update", onClick = { m.downloadUpdate(installApk) },
                        container = C.good, content = C.onGood)
                    TextButton(onClick = { m.checkForUpdate() }, modifier = Modifier.height(Touch.min)) { Text("Check for update", color = C.gold) }
                }
            }

            VfCard {
                SectionLabel("Movie list")
                m.listInfo?.let { Text(it, color = C.text, fontSize = Type.body) }
                val movies = m.files.filter { !it.adult || m.curtainOpen }.map { it.titleId }.distinct().size
                Text("$movies movies · ${m.files.size} files · ${m.audio.size} sound checks", color = C.muted, fontSize = Type.body)
                Text("Only full-length VHS movies are listed. The bot adds more as it reads new Archive pages.", color = C.muted, fontSize = Type.bodySmall)
                TextButton(onClick = { m.reloadCatalog() }, modifier = Modifier.height(Touch.min)) { Text("Reload the list from GitHub", color = C.gold) }
            }
        }
    }
}

/** The red curtain: adult tapes, hidden until opened with a PIN. Closes again when the app closes. */
@Composable
private fun CurtainCard(m: AppModel) {
    var pin by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    val adultMovies = m.files.filter { it.adult }.map { it.titleId }.distinct().size
    val red = ButtonDefaults.buttonColors(containerColor = C.curtain, contentColor = Color.White)
    VfCard {
        SectionLabel("Behind the red curtain", C.curtain)
        Text("Adult tapes are kept apart, like the back room of a rental store. They never show in the normal lists or on the TV shelves.",
            color = C.muted, fontSize = Type.body)
        when {
            m.curtainOpen -> {
                Text("The curtain is open · $adultMovies adult tapes", color = C.text)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Button(onClick = { m.mode = QueueMode.CURTAIN; m.back() }, colors = red, modifier = Modifier.height(Touch.min)) { Text("Go to the tapes") }
                    TextButton(onClick = { m.closeCurtain() }, modifier = Modifier.height(Touch.min)) { Text("Close the curtain", color = C.gold) }
                }
            }
            !m.curtainPinSet -> {
                Text("Pick a PIN (4 to 8 numbers). You'll need it each time you open the app.", color = C.muted, fontSize = Type.body)
                PinField(pin, { pin = it; err = null }, "New PIN")
                err?.let { Text(it, color = C.bad, fontSize = Type.body) }
                Button(enabled = pin.length >= 4, onClick = { err = m.setCurtainPin(pin); if (err == null) pin = "" }, colors = red, modifier = Modifier.height(Touch.min)) {
                    Text("I'm 18 or older · set PIN and open")
                }
            }
            else -> {
                PinField(pin, { pin = it; err = null }, "PIN")
                err?.let { Text(it, color = C.bad, fontSize = Type.body) }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Button(enabled = pin.length >= 4, onClick = {
                        if (m.openCurtain(pin)) pin = "" else err = "Wrong PIN."
                    }, colors = red, modifier = Modifier.height(Touch.min)) { Text("Open the curtain") }
                    TextButton(enabled = pin.length >= 4, onClick = {
                        if (m.clearCurtainPin(pin)) pin = "" else err = "Wrong PIN."
                    }, modifier = Modifier.height(Touch.min)) { Text("Change PIN", color = C.muted) }
                }
            }
        }
    }
}

@Composable
private fun PinField(value: String, onChange: (String) -> Unit, label: String) {
    OutlinedTextField(value, { onChange(it.filter(Char::isDigit).take(8)) }, singleLine = true, label = { Text(label) },
        visualTransformation = PasswordVisualTransformation(), colors = fieldColors(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
}
