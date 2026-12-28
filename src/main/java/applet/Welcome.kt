package applet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun Welcome(signIn: () -> Unit, guest: () -> Unit, settings: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().background(paper).safeDrawingPadding().verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 16.dp)) {
        Box(Modifier.align(Alignment.End)) { settings() }
        Label("Watch first, everything else after.", size = 30, weight = FontWeight.Bold)
        Label("Sign in on YouTube. Your password goes only to Google and your session stays on this phone.",
            Modifier.padding(vertical = 16.dp))
        Action("Sign in with Google", Modifier.fillMaxWidth(), Tone.MAIN, action = signIn)
        Action("Watch without an account", Modifier.fillMaxWidth(), Tone.PLAIN, action = guest)
    }
}
