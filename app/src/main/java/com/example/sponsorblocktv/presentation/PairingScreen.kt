package com.example.sponsorblocktv.presentation

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
fun PairingScreen(onConnect: (String) -> Unit) {
    var tvCode by remember { mutableStateOf("") }
    val sanitizedCode = tvCode.replace(" ", "").replace("-", "")

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Connexion TV",
                style = MaterialTheme.typography.titleLarge
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Entrez le code de liaison TV a 12 chiffres depuis les parametres YouTube de votre televiseur.",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(20.dp))

            OutlinedTextField(
                value = tvCode,
                onValueChange = { tvCode = it.filter { char -> char.isDigit() || char == ' ' || char == '-' } },
                label = { Text("Code TV") },
                placeholder = { Text("123 456 789 012") },
                supportingText = { Text("${sanitizedCode.length}/12 chiffres") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(20.dp))

            Button(
                onClick = { onConnect(tvCode) },
                enabled = sanitizedCode.length == 12,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Lier")
            }

            TextButton(
                onClick = { tvCode = "" },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Effacer le code")
            }
        }
    }
}
