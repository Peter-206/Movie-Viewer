package com.movieshelf.tv

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Input: Desktop palette. Output: App colors. Goal: Match Movie Shelf. Description: Focus uses the accent, with no glow.
internal val shelfBackground = Color(0xFF0E0D0C)
// Input: Desktop accent token. Output: Amber UI color. Goal: Mark D-pad focus. Description: Matches the desktop accent.
internal val shelfAccent = Color(0xFFF7B538)
// Input: Desktop text token. Output: Primary text color. Goal: Keep labels legible. Description: Warm white on dark surfaces.
internal val shelfText = Color(0xFFFFF6E6)
// Input: Desktop muted token. Output: Secondary text color. Goal: Set information hierarchy. Description: Used for captions and metadata.
internal val shelfMuted = Color(0xFFC9B79C)
// Input: Desktop faint token. Output: Disabled text color. Goal: Show disabled actions. Description: Used in non-interactive buttons.
internal val shelfFaint = Color(0xFF8A7A66)
// Input: Desktop border token. Output: Outline color. Goal: Separate UI controls. Description: Acts as the unfocused outline.
internal val shelfBorder = Color(0xFF2E2822)
// Input: TV corner radius. Output: Rounded shape. Goal: Unify cards and buttons. Description: Shared by borders and clipping.
internal val controlShape = RoundedCornerShape(10.dp)


// Input: Desktop surface token. Output: Panel fill. Goal: Separate panels from the background. Description: Used for dialogs and rows.
internal val shelfSurface = Color(0xFF1B1815)
// Input: Desktop elevated token. Output: Raised fill. Goal: Distinguish selected controls. Description: Used for active tabs.
internal val shelfElevated = Color(0xFF26211C)
// Input: Desktop strong border token. Output: Control outline. Goal: Distinguish interactive surfaces. Description: Used without focus.
internal val shelfStrong = Color(0xFF4A3E33)
// Input: Desktop accent soft token. Output: Tint fill. Goal: Mark metadata and icon tiles. Description: Pairs with amber text.
internal val shelfSoft = Color(0xFF3A2C14)
// Input: Desktop text-on-accent token. Output: Dark label color. Goal: Keep primary actions legible. Description: Used on solid amber.
internal val shelfOnAccent = Color(0xFF1A1206)
// Input: Desktop danger token. Output: Error color. Goal: Mark pairing failures and offline hosts. Description: Warm salmon.
internal val shelfDanger = Color(0xFFFF9B7A)
// Input: Desktop panel radius. Output: Dialog shape. Goal: Match the reference. Description: Uses the largest corner token.
internal val panelShape = RoundedCornerShape(20.dp)

