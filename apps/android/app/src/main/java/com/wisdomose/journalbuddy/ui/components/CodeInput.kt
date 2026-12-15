package com.wisdomose.journalbuddy.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.wisdomose.journalbuddy.ui.theme.JbColors
import com.wisdomose.journalbuddy.ui.theme.JbShapes
import com.wisdomose.journalbuddy.ui.theme.JbType

enum class CodeState { Normal, Error, Success }

const val CODE_LENGTH = 6

/** Keeps digits only, at most six: what typing or pasting into the code boxes leaves. */
fun sanitiseCode(input: String): String = input.filter { it in '0'..'9' }.take(CODE_LENGTH)

/**
 * Six boxes over one hidden text field, so typing, deleting, pasting and the SMS/email code
 * autofill all behave as a single input. The next empty box is outlined in black.
 */
@Composable
fun CodeInput(
    code: String,
    onCodeChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    state: CodeState = CodeState.Normal,
    enabled: Boolean = true,
    autoFocus: Boolean = true,
) {
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val fieldState = rememberSyncedTextFieldState(code, onCodeChange)
    LaunchedEffect(autoFocus) { if (autoFocus && enabled) focus.requestFocus() }

    BasicTextField(
        state = fieldState,
        enabled = enabled,
        lineLimits = TextFieldLineLimits.SingleLine,
        inputTransformation = DigitsOnly,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
        modifier = modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { focused = it.isFocused },
        decorator = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(CODE_LENGTH) { i ->
                    val digit = code.getOrNull(i)?.toString() ?: ""
                    val (fill, stroke, ink, width) = when (state) {
                        CodeState.Error -> Quad(JbColors.app, JbColors.loss, JbColors.loss, 1.5f)
                        CodeState.Success -> Quad(JbColors.okBg, JbColors.gain, JbColors.gain, 1.5f)
                        CodeState.Normal ->
                            if (focused && i == code.length) Quad(JbColors.app, JbColors.black, JbColors.text, 1.5f)
                            else Quad(JbColors.app, JbColors.border, JbColors.text, 1f)
                    }
                    Box(
                        Modifier.weight(1f).height(56.dp).background(fill, JbShapes.input).border(width.dp, stroke, JbShapes.input),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(digit, style = JbType.codeDigit.copy(color = ink))
                    }
                }
            }
        },
    )
}

/** Digits only, at most six, whether typed, pasted or autofilled. */
private object DigitsOnly : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        val cleaned = sanitiseCode(asCharSequence().toString())
        if (cleaned != asCharSequence().toString()) replace(0, length, cleaned)
    }
}

private data class Quad(val fill: Color, val stroke: Color, val ink: Color, val width: Float)
