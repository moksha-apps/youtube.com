package applet

import java.util.Base64
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// What a search may be narrowed to. YouTube does the narrowing itself, so it covers every result and not only the loaded ones.

/** One choice. [bytes] is how YouTube's own search addresses spell it. */
internal enum class Pickable(val group: String, val title: String, vararg val bytes: Int) {
    VIDEOS("Type", "Videos", 0x10, 1), SHORTS("Type", "Shorts", 0x10, 9), CHANNELS("Type", "Channels", 0x10, 2), PLAYLISTS("Type", "Playlists", 0x10, 3), MOVIES("Type", "Movies", 0x10, 4),
    BRIEF("Duration", "Under 3 min", 0x18, 4), MIDDLE("Duration", "3–20 min", 0x18, 5), LONG("Duration", "Over 20 min", 0x18, 2),
    TODAY("Upload date", "Today", 0x08, 2), WEEK("Upload date", "This week", 0x08, 3), MONTH("Upload date", "This month", 0x08, 4), YEAR("Upload date", "This year", 0x08, 5),
    LIVE("Features", "Live", 0x40, 1), FOUR_K("Features", "4K", 0x70, 1), HD("Features", "HD", 0x20, 1), CAPTIONED("Features", "Captions", 0x28, 1), COMMONS("Features", "Creative Commons", 0x30, 1),
    ROUND("Features", "360°", 0x78, 1), VR180("Features", "VR180", 0xD0, 1, 1), DEEP("Features", "3D", 0x38, 1), HDR("Features", "HDR", 0xC8, 1, 1), PLACE("Features", "Location", 0xB8, 1, 1), BOUGHT("Features", "Purchased", 0x48, 1),
    POPULAR("Sort by", "Popularity", 0x08, 3);
}

private const val FEATURES = "Features"
private const val SORT = "Sort by"

/** Everything chosen for one search. Of a group only one can be on, except for the features. */
@Immutable
internal data class Sift(val picks: Set<Pickable> = emptySet()) {
    fun with(one: Pickable) = Sift(if (one in picks) picks - one else (if (one.group == FEATURES) picks else picks.filterTo(LinkedHashSet()) { it.group != one.group }) + one)
    fun without(one: Pickable) = Sift(picks - one)

    /** The value of `sp` in a search address, before it is escaped. */
    val code: String get() {
        val inside = picks.filter { it.group != SORT }.sorted().flatMap { it.bytes.toList() }
        val bytes = (if (Pickable.POPULAR in picks) Pickable.POPULAR.bytes.toList() else emptyList()) + (if (inside.isEmpty()) emptyList() else listOf(0x12, inside.size) + inside)
        return if (bytes.isEmpty()) "" else Base64.getEncoder().encodeToString(ByteArray(bytes.size) { bytes[it].toByte() })
    }
}

/** The row above the results. One quick choice stays a lit chip; more of them each wear a cross. */
@Composable
internal fun SiftChips(desk: Desk, page: Place.Page, shorts: Boolean) {
    val picks = page.sift.picks
    val quick = listOf(null, null, Pickable.VIDEOS, Pickable.SHORTS, Pickable.WEEK, Pickable.LIVE, Pickable.CHANNELS, Pickable.PLAYLISTS).filter { shorts || it != Pickable.SHORTS }
    // Without the account nobody may see what is left once its watched videos are gone.
    val known = desk.live.guest || desk.proven
    if (picks.isEmpty() || picks.size == 1 && picks.first() in quick) {
        val names = quick.mapIndexed { at, one -> when { at == 0 -> "All"; one == null -> UNWATCHED; one == Pickable.WEEK -> "Recently uploaded"; else -> one.title } }
        val offered = names.indices.filter { known || it != 1 }
        Chips(offered.map { at -> names[at] to when { at == 0 -> picks.isEmpty() && (page.filter == "All" || !known); at == 1 -> page.filter == UNWATCHED; else -> quick[at] in picks } }) { chosen ->
            val at = offered[chosen]
            if (at == 1) page.filter = UNWATCHED
            else { page.filter = "All"; val next = Sift(setOfNotNull(quick[at])); if (next != page.sift) desk.sift(page, next) }
        }
    } else androidx.compose.foundation.lazy.LazyRow(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentPadding = PaddingValues(horizontal = Gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(picks.size, { picks.elementAt(it).name }) { at ->
            val one = picks.elementAt(at)
            Chip(one.title, true, Modifier.animateItem(Motion.quick(), Motion.quick(), Motion.quickOut()), trail = Glyph.CLOSE, role = Role.Button) { desk.sift(page, page.sift.without(one)) }
        }
    }
}

/** Every way to narrow a search. Nothing is asked for until the choice is complete. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SiftSheet(desk: Desk, page: Place.Page, close: () -> Unit) {
    var chosen by remember(page) { mutableStateOf(page.sift) }
    SheetTitle("Filters")
    Column(Modifier.padding(horizontal = Gutter)) {
        for ((group, all) in Pickable.entries.groupBy { it.group }) {
            Label(group.uppercase(), Modifier.padding(top = 12.dp).semantics { heading() }, 11, colors.error, FontWeight.Medium, family = Mono, spacing = 1.sp)
            FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                if (group == SORT) Chip("Relevance", Pickable.POPULAR !in chosen.picks) { chosen = chosen.without(Pickable.POPULAR) }
                for (one in all) if (desk.prefs.shorts || one != Pickable.SHORTS) Chip(one.title, one in chosen.picks, role = if (group == FEATURES) Role.Checkbox else Role.Tab) { if (group != SORT || one !in chosen.picks) chosen = chosen.with(one) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Action("Reset", Modifier.weight(1f), enabled = chosen.picks.isNotEmpty()) { chosen = Sift() }
            Action("Show results", Modifier.weight(1f), Tone.MAIN) { close(); if (chosen != page.sift) desk.sift(page, chosen) }
        }
    }
}
