package com.movieshelf.tv

import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.view.WindowManager
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.foundation.background
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.platform.LocalView
import androidx.tv.material3.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// Input: Pairing and dismissal callbacks. Output: Modal form. Goal: Pair with the remote.
// Description: Only the activated field mounts a native editor. Other fields are buttons.
@Composable
internal fun AddServerDialog(onClose: () -> Unit, onAdd: suspend (String, String, String, String) -> Unit) {
    // Input: Four entries. Output: Transient text. Goal: Preserve values across edit sessions. Description: Password is never saved.
    val entries = remember { mutableStateListOf("", "", "", "") }
    // Input: Form order. Output: Focus targets. Goal: Move without starting another input session. Description: Final target is Add server.
    val targets = remember { List(5) { FocusRequester() } }
    // Input: OK or editor exit. Output: Optional editing index. Goal: Mount one editor. Description: Null is D-pad navigation mode.
    var editing by remember { mutableStateOf<Int?>(null) }
    // Input: IME exit. Output: Focus destination. Goal: Restore D-pad navigation. Description: Back returns to the same field.
    var destination by remember { mutableIntStateOf(0) }
    // Input: Pairing request. Output: Busy flag. Goal: Guard submission. Description: Primary stays focusable during the request.
    var busy by remember { mutableStateOf(false) }
    // Input: Pairing failure. Output: Inline error. Goal: Explain why pairing stopped. Description: Cleared on retry.
    var error by remember { mutableStateOf<String?>(null) }
    // Input: Dialog lifecycle. Output: Coroutine scope. Goal: Cancel submission when dismissed. Description: Host IO is handled by the caller.
    val scope = rememberCoroutineScope()
    // Input: Form specification. Output: Field labels and input types. Goal: Configure the TV IME. Description: Code requests uppercase without suggestions.
    val fields = listOf(
        "Name (optional)" to InputType.TYPE_CLASS_TEXT,
        "Host address" to (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI),
        "Pairing code" to (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS),
        "Host password" to (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
    )
    Dialog(onDismissRequest = {
        editing?.let { destination = it; editing = null } ?: onClose()
    }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // Input: Dialog view parent. Output: Native dialog window. Goal: Keep the editor in the upper safe area. Description: Gboard for TV can report zero IME inset.
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING) }

        // Input: Current edit mode. Output: Optional field index. Goal: Give the editor a stable position above Gboard. Description: The complete form returns on Back or Next.
        val active = editing
        Box(Modifier.fillMaxSize().padding(48.dp),
            contentAlignment = if (active == null) Alignment.Center else Alignment.TopCenter) {
            Column(Modifier.width(390.dp).background(shelfSurface, panelShape).border(1.dp, shelfStrong, panelShape)
                .verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Add a server", fontSize = 26.sp, color = shelfText, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    if (active == null) ShelfButton("", onClose, icon = R.drawable.ic_close, description = "Close")
                }
                if (active != null) {
                    // Input: Active field index. Output: Editor label and type. Goal: Show a compact edit state. Description: Lower fields stay visible above an overlay keyboard.
                    val (label, inputType) = fields[active]
                    Text(label, color = shelfText, fontSize = 13.sp)
                    TvEditor(entries[active], label, inputType, active == fields.lastIndex) { value, advance ->
                        entries[active] = value
                        destination = if (advance) active + 1 else active
                        editing = null
                    }
                } else {
                    fields.forEachIndexed { index, (label, _) ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(label, color = shelfText, fontSize = 13.sp)
                            ShelfButton(
                                if (index == fields.lastIndex) "•".repeat(entries[index].length) else entries[index],
                                { if (!busy) editing = index },
                                Modifier.fillMaxWidth().focusRequester(targets[index]), description = label,
                                field = true, danger = index == fields.lastIndex && error != null
                            )
                        }
                    }
                    error?.let { Text(it, color = shelfDanger, fontSize = 13.sp) }
                    Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ShelfButton("Cancel", onClose)
                        ShelfButton(if (busy) "Pairing…" else "Add server", {
                            if (!busy) {
                                busy = true
                                error = null
                                scope.launch {
                                    try {
                                        onAdd(entries[1], entries[2], entries[3], entries[0])
                                        onClose()
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (failure: Exception) {
                                        error = when (failure) {
                                            is IllegalArgumentException -> failure.message
                                            is javax.net.ssl.SSLException -> "Host certificate could not be verified for this address."
                                            else -> failure.message?.takeIf { it.startsWith("Host ") } ?: "Could not connect to host."
                                        }
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        }, Modifier.focusRequester(targets.last()), primary = true, icon = R.drawable.ic_plus)
                    }
                }
            }
        }
        LaunchedEffect(editing) {
            if (editing == null) targets[destination].requestFocus()
        }
    }
}

// Input: Initial text, label, input type, action and callback. Output: Native text editor. Goal: Support Gboard for TV.
// Description: Intercept Back before the IME so the editor leaves the focus graph when the keyboard closes.
@Composable
private fun TvEditor(value: String, label: String, inputType: Int, last: Boolean, onExit: (String, Boolean) -> Unit) {
    AndroidView(modifier = Modifier.fillMaxWidth().height(42.dp).border(2.dp, shelfAccent, controlShape), factory = { context ->
        object : EditText(context) {
            // Input: Back key before IME dispatch. Output: Event consumption. Goal: Close editing without dismissing the dialog.
            // Description: Wait for key-up so the same Back press cannot also close the dialog.
            override fun onKeyPreIme(keyCode: Int, event: KeyEvent): Boolean {
                if (keyCode != KeyEvent.KEYCODE_BACK) return super.onKeyPreIme(keyCode, event)
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) finishEditing(false)
                return true
            }

            // Input: IME action or Back. Output: Committed value and focus choice. Goal: Leave editing immediately.
            // Description: Hide the soft keyboard before restoring the Compose focus target.
            fun finishEditing(advance: Boolean) {
                context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
                onExit(text.toString(), advance)
            }
        }.apply {
            contentDescription = label
            setSingleLine(true)
            this.inputType = inputType
            if (inputType and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS != 0) filters = arrayOf(InputFilter.AllCaps())
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or if (last) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT
            background = null
            setPadding(14.dp.roundToPxForView(context), 0, 14.dp.roundToPxForView(context), 0)
            setTextColor(0xFFFFF6E6.toInt())
            textSize = 16f
            setText(value)
            setSelection(text.length)
            isFocusableInTouchMode = true
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_DONE || action == EditorInfo.IME_ACTION_NEXT) {
                    finishEditing(true)
                    true
                } else false
            }
            post {
                requestFocus()
                context.getSystemService(InputMethodManager::class.java).showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    })
}

// Input: Dp and view context. Output: Native pixel padding. Goal: Match Compose spacing.
// Description: Density conversion uses pixels = dp × display density to match native view units.
private fun androidx.compose.ui.unit.Dp.roundToPxForView(context: Context): Int =
    kotlin.math.round(value * context.resources.displayMetrics.density).toInt()

