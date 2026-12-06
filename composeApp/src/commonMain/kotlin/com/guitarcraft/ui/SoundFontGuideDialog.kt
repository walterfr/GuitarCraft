package com.guitarcraft.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

private val SF_DIALOG_BG = Color(0xFF1A1E25)
private val SF_CARD_BG = Color(0xFF222731)
private val SF_BORDER = Color(0xFF333C4A)
private val SF_ACCENT = Color(0xFF60A5FA)
private val SF_GREEN = Color(0xFF34D399)
private val SF_MUTED = Color(0xFF9CA3AF)

@Composable
fun SoundFontGuideDialog(
    loadedSoundFontName: String?,
    savedSoundFontPath: String?,
    onPickSoundFont: () -> Unit,
    onResetSoundFont: () -> Unit,
    onDismiss: () -> Unit,
) {
    val hasCustomSoundFont = !savedSoundFontPath.isNullOrBlank()
    val activeLabel = loadedSoundFontName?.takeIf { it.isNotBlank() }
        ?: "Sintetizador padrão do sistema"

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(min = 340.dp, max = 560.dp),
            color = SF_DIALOG_BG,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, SF_BORDER),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "SoundFont (.sf2)",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = if (hasCustomSoundFont) "Customizado" else "Padrão",
                        color = if (hasCustomSoundFont) SF_GREEN else SF_MUTED,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                // Active synth & saved path card
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = SF_CARD_BG,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, SF_BORDER),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Sintetizador ativo",
                            color = SF_MUTED,
                            fontSize = 11.sp,
                        )
                        Text(
                            text = activeLabel,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (hasCustomSoundFont) {
                            Text(
                                text = "Caminho salvo",
                                color = SF_MUTED,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                            Text(
                                text = savedSoundFontPath!!,
                                color = Color(0xFF93C5FD),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }

                // Instructions
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Como usar um SoundFont",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "1. Baixe um arquivo .sf2 aberto compatível com General MIDI.\n" +
                            "2. Clique em \"Selecionar arquivo .sf2...\" abaixo para carregá-lo.\n" +
                            "3. O caminho escolhido fica salvo automaticamente para as próximas execuções.",
                        color = SF_MUTED,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }

                // Free/open SF2 recommendations
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = SF_CARD_BG,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, SF_BORDER),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Bibliotecas .sf2 gratuitas recomendadas",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        SoundFontRecommendationRow(
                            name = "FluidR3_GM",
                            license = "MIT",
                            summary = "Banco General MIDI completo (~140 MB) com guitarras, baixos, teclados e bateria equilibrados.",
                        )
                        SoundFontRecommendationRow(
                            name = "GeneralUser GS",
                            license = "Free",
                            summary = "SoundFont leve (~30 MB), limpo e rápido para reprodução General MIDI.",
                        )
                    }
                }

                // Actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = onPickSoundFont,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SF_ACCENT,
                                contentColor = Color(0xFF0F172A),
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = "Selecionar arquivo .sf2...",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }

                        if (hasCustomSoundFont) {
                            OutlinedButton(
                                onClick = onResetSoundFont,
                                border = BorderStroke(1.dp, SF_BORDER),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = "Usar padrão do sistema",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = onDismiss,
                        border = BorderStroke(1.dp, SF_BORDER),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = "Fechar",
                            color = Color.White,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SoundFontRecommendationRow(
    name: String,
    license: String,
    summary: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = name,
                color = Color(0xFF93C5FD),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "($license)",
                color = SF_GREEN,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Text(
            text = summary,
            color = SF_MUTED,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
    }
}
