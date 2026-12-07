package com.guitarcraft.ui

import com.guitarcraft.i18n.tr
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

private val PALETTE_BG = Color(0xFF1E232B)
private val PALETTE_ROW_BG = Color(0xFF252B35)
private val PALETTE_ROW_SELECTED = Color(0xFF2D3A4F)
private val PALETTE_BORDER = Color(0xFF333C4A)
private val PALETTE_ACCENT = Color(0xFF60A5FA)
private val PALETTE_AMBER = Color(0xFFE8A23A)
private val PALETTE_MUTED = Color(0xFF9CA3AF)

private val BAR_JUMP_REGEX = Regex("^(?:bar|compasso|#)\\s*(\\d+)$", RegexOption.IGNORE_CASE)

data class CommandAction(
    val id: String,
    val category: String,
    val title: String,
    val shortcut: String = "",
    val enabled: Boolean = true,
    val onExecute: () -> Unit,
)

@Composable
fun CommandPaletteDialog(
    actions: List<CommandAction>,
    onQuickChord: (String) -> Unit,
    onJumpToBar: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selectedIndex by remember { mutableStateOf(0) }
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()

    val entries = remember(query, actions) {
        buildPaletteEntries(
            query = query,
            actions = actions,
            onQuickChord = onQuickChord,
            onJumpToBar = onJumpToBar,
        )
    }

    LaunchedEffect(Unit) {
        try { focusRequester.requestFocus() } catch (_: Throwable) {}
    }

    LaunchedEffect(query) {
        selectedIndex = 0
    }

    LaunchedEffect(entries.size) {
        selectedIndex = if (entries.isEmpty()) 0 else selectedIndex.coerceIn(0, entries.lastIndex)
    }

    LaunchedEffect(selectedIndex, entries.size) {
        if (entries.isNotEmpty() && selectedIndex in entries.indices) {
            try { listState.animateScrollToItem(selectedIndex) } catch (_: Throwable) {}
        }
    }

    fun executeEntry(entry: CommandAction) {
        if (!entry.enabled) return
        entry.onExecute()
        onDismiss()
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(min = 340.dp, max = 580.dp)
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.Escape -> {
                            onDismiss()
                            true
                        }
                        Key.DirectionDown -> {
                            if (entries.isNotEmpty()) {
                                selectedIndex = (selectedIndex + 1) % entries.size
                            }
                            true
                        }
                        Key.DirectionUp -> {
                            if (entries.isNotEmpty()) {
                                selectedIndex = (selectedIndex - 1 + entries.size) % entries.size
                            }
                            true
                        }
                        Key.Enter, Key.NumPadEnter -> {
                            val current = entries.getOrNull(selectedIndex)
                            if (current != null && current.enabled) {
                                executeEntry(current)
                            }
                            true
                        }
                        else -> false
                    }
                },
            color = PALETTE_BG,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, PALETTE_BORDER),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = tr("Command Palette"),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = tr("↑↓ navigate · Enter run · Esc close"),
                        color = PALETTE_MUTED,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false).padding(start = 12.dp),
                    )
                }

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = {
                        Text(
                            text = tr("Search commands, or type >Am7, >bar 12, >#12..."),
                            color = PALETTE_MUTED,
                            fontSize = 12.sp,
                        )
                    },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = PALETTE_ACCENT,
                        focusedBorderColor = PALETTE_ACCENT,
                        unfocusedBorderColor = PALETTE_BORDER,
                        focusedContainerColor = Color(0xFF151920),
                        unfocusedContainerColor = Color(0xFF151920),
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester),
                )

                if (entries.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp)
                            .background(Color(0xFF171B22), RoundedCornerShape(8.dp))
                            .padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (query.trimStart().startsWith(">")) {
                                tr("Type >bar 12, >#12 or >Am7")
                            } else {
                                tr("No commands found for \"%1\".", query)
                            },
                            color = PALETTE_MUTED,
                            fontSize = 12.sp,
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 340.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        itemsIndexed(entries, key = { index, item -> "${item.id}_$index" }) { index, entry ->
                            val isSelected = index == selectedIndex
                            val rowBg = when {
                                isSelected -> PALETTE_ROW_SELECTED
                                else -> PALETTE_ROW_BG
                            }
                            val borderColor = if (isSelected) PALETTE_ACCENT else Color.Transparent

                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = entry.enabled) { executeEntry(entry) },
                                color = rowBg,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, borderColor),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Surface(
                                        color = if (entry.enabled) {
                                            PALETTE_ACCENT.copy(alpha = 0.16f)
                                        } else {
                                            Color(0xFF2B313B)
                                        },
                                        shape = RoundedCornerShape(5.dp),
                                    ) {
                                        Text(
                                            text = entry.category,
                                            color = if (entry.enabled) Color(0xFF93C5FD) else PALETTE_MUTED,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }

                                    Text(
                                        text = entry.title,
                                        color = if (entry.enabled) Color.White else PALETTE_MUTED,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )

                                    if (entry.shortcut.isNotBlank()) {
                                        Surface(
                                            color = Color(0xFF151920),
                                            shape = RoundedCornerShape(4.dp),
                                            border = BorderStroke(1.dp, PALETTE_BORDER),
                                        ) {
                                            Text(
                                                text = entry.shortcut,
                                                color = if (entry.enabled) PALETTE_AMBER else PALETTE_MUTED,
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = tr(if (entries.size == 1) "%1 item" else "%1 items", entries.size),
                        color = PALETTE_MUTED,
                        fontSize = 11.sp,
                    )
                    OutlinedButton(
                        onClick = onDismiss,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Text(tr("Close"), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

private fun buildPaletteEntries(
    query: String,
    actions: List<CommandAction>,
    onQuickChord: (String) -> Unit,
    onJumpToBar: (Int) -> Unit,
): List<CommandAction> {
    val trimmed = query.trimStart()
    if (trimmed.startsWith(">")) {
        val rawCommand = trimmed.drop(1).trim()
        if (rawCommand.isEmpty()) return emptyList()

        val barMatch = BAR_JUMP_REGEX.matchEntire(rawCommand)
        if (barMatch != null) {
            val barNumber = barMatch.groupValues[1].toIntOrNull()
            if (barNumber != null && barNumber >= 1) {
                return listOf(
                    CommandAction(
                        id = "quick_jump_bar_$barNumber",
                        category = tr("Bar"),
                        title = tr("Go to bar %1", barNumber),
                        shortcut = ">$rawCommand",
                        enabled = true,
                        onExecute = { onJumpToBar(barNumber - 1) },
                    ),
                )
            }
            return emptyList()
        }

        if (rawCommand.equals("bar", ignoreCase = true) ||
            rawCommand.equals("compasso", ignoreCase = true) ||
            rawCommand == "#"
        ) {
            return emptyList()
        }

        return listOf(
            CommandAction(
                id = "quick_chord_$rawCommand",
                category = tr("Chord"),
                title = tr("Apply chord '%1' to the current beat", rawCommand),
                shortcut = ">$rawCommand",
                enabled = true,
                onExecute = { onQuickChord(rawCommand) },
            ),
        )
    }

    val tokens = trimmed.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return actions

    return actions.filter { action ->
        val haystack = "${action.category} ${action.title} ${action.shortcut}"
        tokens.all { token -> haystack.contains(token, ignoreCase = true) }
    }
}
