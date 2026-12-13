package com.jox3.docs.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/**
 * Campo para nombres: al tocarlo, todo el texto queda seleccionado para
 * escribir encima de una vez (sin borrar letra por letra).
 */
@Composable
fun NameTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    autoFocus: Boolean = false,
) {
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(0, value.length))) }
    var focused by remember { mutableStateOf(false) }
    // Justo después de enfocar, el toque mueve el cursor; ese primer cambio se ignora
    var keepSelection by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    // Si el nombre cambia desde afuera (por ejemplo, un nombre sugerido), se actualiza
    LaunchedEffect(value) {
        if (value != field.text) field = TextFieldValue(value, TextRange(0, value.length))
    }

    OutlinedTextField(
        value = field,
        onValueChange = { v ->
            if (keepSelection && v.text == field.text) {
                keepSelection = false
                field = field.copy(selection = TextRange(0, field.text.length))
            } else {
                keepSelection = false
                field = v
                if (v.text != value) onValueChange(v.text)
            }
        },
        label = { Text(label) },
        singleLine = true,
        modifier = modifier
            .focusRequester(focus)
            .onFocusChanged { st ->
                if (st.isFocused && !focused) {
                    field = field.copy(selection = TextRange(0, field.text.length))
                    keepSelection = true
                }
                focused = st.isFocused
            },
    )

    if (autoFocus) {
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    }
}
