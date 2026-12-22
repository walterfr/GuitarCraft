package com.guitarcraft.ui

import com.guitarcraft.i18n.tr
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.guitarcraft.model.LyricLine

private val LYR_DIALOG_BG = Color(0xFF1E232B)
private val LYR_BORDER = Color(0xFF333C4A)
private val LYR_ACCENT = Color(0xFF60A5FA)
private val LYR_AMBER = Color(0xFFE8A23A)
private val LYR_MUTED = Color(0xFF9CA3AF)
private const val LYR_MAX_LINES = 5 // GP3-GP5 limit

/** Edits up to 5 lyrics lines of one track; bars are shown 1-based, stored 0-based in [LyricLine.startBar]. */
@Composable
fun LyricsEditorDialog(
    trackName: String,
    initial: List<LyricLine>,
    onApply: (List<LyricLine>) -> Unit,
    onDismiss: () -> Unit,
) {
    val bars = remember(initial) {
        mutableStateListOf<String>().apply { repeat(LYR_MAX_LINES) { add((initial.getOrNull(it)?.startBar?.plus(1) ?: 1).toString()) } }
    }
    val texts = remember(initial) {
        mutableStateListOf<String>().apply { repeat(LYR_MAX_LINES) { add(initial.getOrNull(it)?.text.orEmpty()) } }
    }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
        cursorColor = LYR_ACCENT,
        focusedBorderColor = LYR_ACCENT,
        unfocusedBorderColor = LYR_BORDER,
        focusedContainerColor = Color(0xFF151920),
        unfocusedContainerColor = Color(0xFF151920),
    )

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                        onDismiss()
                        true
                    } else {
                        false
                    }
                },
            color = LYR_DIALOG_BG,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, LYR_BORDER),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(tr("Lyrics — %1", trackName), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(
                    tr("Syllables separated by spaces or hyphens, one per note (rests are ignored), starting at the given bar. Each extra space skips a note."),
                    color = LYR_MUTED,
                    fontSize = 11.sp,
                )
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (i in 0 until LYR_MAX_LINES) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                            OutlinedTextField(
                                value = bars[i],
                                onValueChange = { v -> bars[i] = v.filter { it.isDigit() }.take(4) },
                                label = { Text(tr("Bar"), fontSize = 10.sp, color = LYR_MUTED) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = fieldColors,
                                modifier = Modifier.widthIn(min = 84.dp, max = 96.dp),
                            )
                            OutlinedTextField(
                                value = texts[i],
                                onValueChange = { texts[i] = it },
                                label = { Text(tr("Line %1", i + 1), fontSize = 10.sp, color = LYR_MUTED) },
                                minLines = 2,
                                maxLines = 4,
                                colors = fieldColors,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    OutlinedButton(onClick = onDismiss) { Text(tr("Cancel"), color = LYR_MUTED) }
                    Button(
                        onClick = {
                            onApply(
                                (0 until LYR_MAX_LINES).map { i ->
                                    LyricLine(((bars[i].toIntOrNull() ?: 1) - 1).coerceAtLeast(0), texts[i].trimEnd())
                                }.filter { it.text.isNotEmpty() },
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = LYR_AMBER, contentColor = Color.Black),
                    ) { Text(tr("Save")) }
                }
            }
        }
    }
}
