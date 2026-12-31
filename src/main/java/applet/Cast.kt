package applet

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

/** The YouTube app discovers and controls the TV. No viewing link or account leaves this applet. */
@Composable
internal fun CastSheet(desk: Desk) {
    val app = desk.app
    val player = desk.player
    var code by remember { mutableStateOf(false) }
    var missing by remember { mutableStateOf(false) }
    val here = desk.showing

    fun launch() {
        fun current() = app.desk === desk && desk.inSight && desk.showing === here && desk.sheet == Sheets.Cast
        if (!current()) return
        player.pause()
        app.leaves(::current) {
            // Home only. A watch link could reveal a private video or start sound in another account.
            val home = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/"))
                .setPackage("com.google.android.youtube")
            try {
                app.activity.startActivity(home)
                desk.sheet = null
            } catch (_: ActivityNotFoundException) {
                missing = true
            } catch (_: SecurityException) {
                missing = true
            }
        }
    }

    SheetTitle("Play on")
    val still = LocalReducedMotion.current
    val playing by remember(player) { derivedStateOf {
        player.stage != Stage.HIDDEN && player.now.id == player.id && player.now.playing
    } }
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { desk.dismiss() }
        .semantics { selected = true }.padding(horizontal = Gutter, vertical = 12.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Icon(Glyph.PHONE, color = onSurfaceAccent, size = 21.dp)
        Column(Modifier.weight(1f)) {
            Label("This phone")
            Label(if (playing) "Playing now" else "Stay in this applet", size = 13, color = muted)
        }
        Icon(Glyph.CHECK, color = onSurfaceAccent, size = 20.dp)
    }
    Divider()
    Line(Glyph.CAST, "Open the YouTube app",
        "This pauses playback here. Check your account there, tap Cast, choose a TV on the same Wi-Fi and select a video.",
        chevron = true) { launch() }
    Line(Glyph.LINK, "Link with TV code", if (code) "Hide instructions" else "Use a different Wi-Fi network",
        chevron = !code) { code = !code }
    AnimatedVisibility(code, enter = if (still) EnterTransition.None else expandVertically(Motion.quick()) + fadeIn(Motion.quick()),
        exit = if (still) ExitTransition.None else shrinkVertically(Motion.quickOut()) + fadeOut(Motion.quickOut())) {
        Label("On the TV, open YouTube settings and choose Link with TV code. On your phone, open the YouTube app, tap Cast, choose Link with TV code and enter the number shown on your TV.",
            Modifier.padding(Gutter), 14, colors.body)
    }
    if (missing) Label("The YouTube app couldn't open. Install or enable it on this phone and try again.",
        Modifier.padding(Gutter).semantics { liveRegion = LiveRegionMode.Polite }, 14, colors.error)
    Line(Glyph.HELP, "Help with casting", "Open YouTube Help") {
        if (desk.showing === here && desk.sheet == Sheets.Cast) {
            player.pause()
            desk.sheet = null
            app.browse("https://support.google.com/youtube/answer/7640706")
        }
    }
}
