package com.movieshelf.tv

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Input: Label, action, and style. Output: Focusable control. Goal: Make remote selection visible.
// Description: Scale changes drawing only, keeping neighboring controls stationary.
@Composable
internal fun ShelfButton(
    label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    selected: Boolean = false, primary: Boolean = false, icon: Int? = null,
    description: String = label, pill: Boolean = false, field: Boolean = false, danger: Boolean = false, navigation: Boolean = false
) {
    // Input: Focus events. Output: Focus state. Goal: Paint outline and scale. Description: Only direct focus activates styling.
    var focused by remember { mutableStateOf(false) }
    // Input: Control variant. Output: Corner shape. Goal: Distinguish chips and buttons. Description: Pills have fully rounded ends.
    val shape = if (pill) CircleShape else controlShape
    // Input: Focus and variant. Output: Outline color. Goal: Keep focus visible in error state. Description: Focus wins over the error border.
    val outline = when {
        focused -> shelfAccent
        danger -> shelfDanger
        primary -> shelfAccent
        navigation -> Color.Transparent
        pill -> shelfBorder
        else -> shelfStrong
    }
    // Input: Variant and focus. Output: Control fill. Goal: Show selection. Description: A focused primary darkens to reveal its ring.
    val fill = when {
        primary && !focused -> shelfAccent
        primary -> shelfSoft
        field -> shelfBackground
        selected && pill && !navigation -> shelfSoft
        selected -> shelfElevated
        navigation -> Color.Transparent
        pill -> shelfSurface
        else -> shelfElevated
    }
    // Input: Control state. Output: Foreground tint. Goal: Maintain contrast. Description: Disabled tabs use faint text.
    val tint = when {
        !enabled -> shelfFaint
        primary && !focused -> shelfOnAccent
        focused -> shelfAccent
        selected && pill && !navigation -> shelfAccent
        else -> shelfText
    }
    Row(modifier.heightIn(min = if (field) 42.dp else 38.dp)
        .onFocusChanged { focused = it.isFocused }
        .graphicsLayer { scaleX = if (focused && !field) 1.045f else 1f; scaleY = scaleX }
        .clip(shape).background(fill).border(if (focused || danger) 2.dp else 1.dp, outline, shape)
        .then(if (description != label) Modifier.semantics { contentDescription = description } else Modifier)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = if (pill) 10.dp else 14.dp, vertical = 4.dp),
        horizontalArrangement = if (field) Arrangement.Start else Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        icon?.let { ShelfIcon(it, if (navigation && selected) shelfAccent else tint) }
        if (label.isNotEmpty()) Text(label, color = tint, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// Input: Local vector and tint. Output: Decorative icon. Goal: Reinforce control labels. Description: The parent supplies accessibility semantics.
@Composable
internal fun ShelfIcon(icon: Int, tint: Color = shelfMuted) {
    Image(painterResource(icon), null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(tint))
}

// Input: Page title. Output: Display heading. Goal: Mark screen hierarchy. Description: Uses the desktop display weight.
@Composable
internal fun PageTitle(title: String) {
    Text(title, color = shelfText, fontSize = 34.sp, fontWeight = FontWeight.Bold)
}

// Input: Metadata label and color. Output: Tracked uppercase text. Goal: Separate labels from values. Description: Uses compact TV type.
@Composable
internal fun ShelfLabel(label: String, color: Color = shelfFaint) {
    Text(label.uppercase(), color = color, fontSize = 11.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
}

// Input: Reachability and label. Output: Status pill. Goal: Report connection status. Description: Accent indicates online and salmon indicates offline.
@Composable
internal fun StatusPill(label: String, online: Boolean, modifier: Modifier = Modifier) {
    Row(modifier.background(shelfSurface, CircleShape).border(1.dp, shelfBorder, CircleShape).padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).background(if (online) shelfAccent else shelfDanger, CircleShape))
        Text(label, color = shelfMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// Input: None. Output: Horizontal rule. Goal: Separate sections. Description: Matches the desktop border token.
@Composable
internal fun ShelfDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(shelfBorder))
}

// Input: Copy list. Output: Source caption. Goal: Identify availability. Description: Distinct addresses count as distinct sources.
internal fun MovieGroup.sourceCaption(): String {
    // Input: Copies. Output: Distinct sources. Goal: Count hosts. Description: A host can have more than one copy.
    val sources = copies.map { it.source }.distinctBy { it.address }
    return if (sources.size == 1) sources.first().name else "${sources.size} sources"
}

// Input: Optional movie copy and its host. Output: Bitmap state. Goal: Fetch pinned artwork off the UI thread. Description: Old requests cannot replace a new key.
@Composable
internal fun rememberPoster(copy: MovieCopy?, hosts: Map<Source, Host>, cache: PosterCache): Bitmap? {
    // Input: Selected copy and active clients. Output: Matched host. Goal: Route playback. Description: A removed source cannot start a new session.
    val host = hosts[copy?.source]
    // Input: Copy and host. Output: Optional cover bitmap. Goal: Show decoded artwork. Description: A missing image falls back to the title.
    var bitmap by remember(copy, host) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(copy, host) {
        if (copy != null && host != null) {
            bitmap = withContext(Dispatchers.IO) { cache.load(host, copy) }
        }
    }
    return bitmap
}

// Input: Movie and card size. Output: Poster or title fallback. Goal: Make each movie identifiable. Description: Artwork fills the frame.
@Composable
internal fun Poster(group: MovieGroup, hosts: Map<Source, Host>, cache: PosterCache, modifier: Modifier) {
    // Input: Copy and host. Output: Optional cover bitmap. Goal: Show decoded artwork. Description: A missing image falls back to the title.
    val bitmap = rememberPoster(group.posterCopy, hosts, cache)
    Box(modifier.background(Brush.verticalGradient(listOf(Color(0xFF433222), shelfElevated))), contentAlignment = Alignment.Center) {
        if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else ShelfIcon(R.drawable.ic_film, shelfFaint)
    }
}



