package com.guitarcraft.ui

import com.guitarcraft.i18n.I18n
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class CommandPaletteDialogTest {
    init { I18n.language = "pt" } // these tests look nodes up by pt-BR text

    private fun runPalette(
        actions: List<CommandAction>,
        block: androidx.compose.ui.test.ComposeUiTest.() -> Unit,
    ) = runComposeUiTest {
        setContent { CommandPaletteDialog(actions, onQuickChord = {}, onJumpToBar = {}, onDismiss = {}) }
        block()
    }

    @Test
    fun typingFiltersListToMatchingCommands() {
        val actions = listOf(
            CommandAction("a", "Arquivo", "Abrir partitura") {},
            CommandAction("b", "Edicao", "Duplicar compasso") {},
        )
        runPalette(actions) {
            onNodeWithText("Abrir partitura").assertExists()
            onNodeWithText("Duplicar compasso").assertExists()
            onNode(hasSetTextAction()).performTextInput("duplic")
            waitForIdle()
            onNodeWithText("Duplicar compasso").assertExists()
            onNodeWithText("Abrir partitura").assertDoesNotExist()
        }
    }

    @Test
    fun enterRunsHighlightedCommandButNeverADisabledOne() {
        val ran = mutableListOf<String>()
        val actions = listOf(
            CommandAction("off", "Edicao", "Comando bloqueado", enabled = false) { ran += "off" },
            CommandAction("on", "Edicao", "Comando ativo") { ran += "on" },
        )
        runPalette(actions) {
            val field = onNode(hasSetTextAction())
            field.performKeyInput { pressKey(Key.Enter) } // first row (disabled) highlighted
            waitForIdle()
            assertEquals(emptyList(), ran)
            field.performTextInput("ativo")
            waitForIdle()
            field.performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            assertEquals(listOf("on"), ran)
        }
    }
}
