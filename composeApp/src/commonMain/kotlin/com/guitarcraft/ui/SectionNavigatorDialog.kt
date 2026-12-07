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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import com.guitarcraft.model.Marker
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Score

private val SEC_DIALOG_BG = Color(0xFF1E232B)
private val SEC_CARD_BG = Color(0xFF252B35)
private val SEC_ROW_CURRENT_BG = Color(0xFF2D3A4F)
private val SEC_BORDER = Color(0xFF333C4A)
private val SEC_ACCENT = Color(0xFF60A5FA)
private val SEC_AMBER = Color(0xFFE8A23A)
private val SEC_MUTED = Color(0xFF9CA3AF)
private val SEC_DANGER = Color(0xFFF87171)

private data class SectionEntry(
    val barIndex: Int,
    val masterBar: MasterBar,
    val marker: Marker,
)

@Composable
fun SectionNavigatorDialog(
    score: Score,
    currentBarIndex: Int,
    onJumpToSection: (barIndex: Int) -> Unit,
    onSaveSectionAtCurrentBar: (title: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    val currentMasterBar = score.masterBars.getOrNull(currentBarIndex)
    val existingTitle = currentMasterBar?.marker?.title?.takeIf { it.isNotBlank() }.orEmpty()
    var sectionTitle by remember(currentBarIndex, existingTitle) { mutableStateOf(existingTitle) }
    val focusRequester = remember { FocusRequester() }

    val allSections = remember(score.masterBars) {
        score.masterBars.mapIndexedNotNull { idx, mb ->
            val marker = mb.marker
            if (marker != null && marker.title.isNotBlank()) {
                SectionEntry(barIndex = idx, masterBar = mb, marker = marker)
            } else {
                null
            }
        }
    }

    val filteredSections = remember(allSections, searchQuery) {
        val tokens = searchQuery.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) {
            allSections
        } else {
            allSections.filter { entry ->
                val ts = "${entry.masterBar.timeSignature.numerator}/${entry.masterBar.timeSignature.denominator}"
                val haystack = tr("Bar %1 %2 %3", entry.barIndex + 1, ts, entry.marker.title)
                tokens.all { token -> haystack.contains(token, ignoreCase = true) }
            }
        }
    }

    LaunchedEffect(Unit) {
        try { focusRequester.requestFocus() } catch (_: Throwable) {}
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(min = 340.dp, max = 560.dp)
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                        onDismiss()
                        true
                    } else {
                        false
                    }
                },
            color = SEC_DIALOG_BG,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, SEC_BORDER),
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
                        text = tr("Section Navigator"),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = tr(if (allSections.size == 1) "%1 section" else "%1 sections", allSections.size),
                        color = SEC_MUTED,
                        fontSize = 11.sp,
                    )
                }

                // Filter input
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(
                            text = tr("Filter sections by title or bar..."),
                            color = SEC_MUTED,
                            fontSize = 12.sp,
                        )
                    },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = SEC_ACCENT,
                        focusedBorderColor = SEC_ACCENT,
                        unfocusedBorderColor = SEC_BORDER,
                        focusedContainerColor = Color(0xFF151920),
                        unfocusedContainerColor = Color(0xFF151920),
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester),
                )

                // Sections list
                if (filteredSections.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 110.dp)
                            .background(Color(0xFF171B22), RoundedCornerShape(8.dp))
                            .padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (allSections.isEmpty()) {
                                tr("No sections marked in the score.")
                            } else {
                                tr("No sections found for \"%1\".", searchQuery)
                            },
                            color = SEC_MUTED,
                            fontSize = 12.sp,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 110.dp, max = 260.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(filteredSections, key = { it.barIndex }) { entry ->
                            val isCurrent = entry.barIndex == currentBarIndex
                            val tsText = "${entry.masterBar.timeSignature.numerator}/${entry.masterBar.timeSignature.denominator}"
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        onJumpToSection(entry.barIndex)
                                        onDismiss()
                                    },
                                color = if (isCurrent) SEC_ROW_CURRENT_BG else SEC_CARD_BG,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, if (isCurrent) SEC_ACCENT else Color.Transparent),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Surface(
                                        color = if (isCurrent) SEC_AMBER.copy(alpha = 0.20f) else SEC_ACCENT.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(5.dp),
                                    ) {
                                        Text(
                                            text = tr("Bar %1", entry.barIndex + 1),
                                            color = if (isCurrent) SEC_AMBER else Color(0xFF93C5FD),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }

                                    Surface(
                                        color = Color(0xFF151920),
                                        shape = RoundedCornerShape(4.dp),
                                        border = BorderStroke(1.dp, SEC_BORDER),
                                    ) {
                                        Text(
                                            text = tsText,
                                            color = SEC_MUTED,
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }

                                    Text(
                                        text = entry.marker.title,
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }

                // Inline section editor for current bar
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = SEC_CARD_BG,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, SEC_BORDER),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = tr("Section of Bar %1", currentBarIndex + 1),
                            color = SEC_AMBER,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        OutlinedTextField(
                            value = sectionTitle,
                            onValueChange = { sectionTitle = it },
                            placeholder = {
                                Text(
                                    text = tr("E.g. Intro, Verse, Chorus, Solo..."),
                                    color = SEC_MUTED,
                                    fontSize = 12.sp,
                                )
                            },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                cursorColor = SEC_AMBER,
                                focusedBorderColor = SEC_AMBER,
                                unfocusedBorderColor = SEC_BORDER,
                                focusedContainerColor = Color(0xFF151920),
                                unfocusedContainerColor = Color(0xFF151920),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        sectionTitle = ""
                                        onSaveSectionAtCurrentBar(null)
                                    },
                                    enabled = existingTitle.isNotEmpty(),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        text = tr("Remove"),
                                        color = if (existingTitle.isNotEmpty()) SEC_DANGER else SEC_MUTED,
                                        fontSize = 12.sp,
                                    )
                                }
                                Button(
                                    onClick = {
                                        val clean = sectionTitle.trim()
                                        if (clean.isNotEmpty()) {
                                            onSaveSectionAtCurrentBar(clean)
                                        }
                                    },
                                    enabled = sectionTitle.isNotBlank(),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = SEC_AMBER,
                                        contentColor = Color(0xFF111827),
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Text(tr("Save Section"), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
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
