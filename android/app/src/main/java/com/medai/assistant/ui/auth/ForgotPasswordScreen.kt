package com.medai.assistant.ui.auth

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Email
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.medai.assistant.ui.theme.AuroraBackground
import com.medai.assistant.ui.theme.PillButton
import com.medai.assistant.ui.theme.Reveal
import com.medai.assistant.ui.theme.RoundIconButton

@Composable
fun ForgotPasswordScreen(
    onBack: () -> Unit,
    viewModel: AuthViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    var email by remember { mutableStateOf("") }

    AuroraBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(24.dp)
        ) {
            RoundIconButton(
                onClick = onBack,
                container = MaterialTheme.colorScheme.surface
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Reveal {
                    Column {
                        Text(
                            text = "Reset your password",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Enter your email and we will send you a link to choose a new password.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.height(24.dp))

                Reveal(delayMillis = 150) {
                    AuthPanel {
                        MedField(
                            value = email,
                            onValueChange = { email = it },
                            label = "Email address",
                            leadingIcon = { Icon(Icons.Default.Email, contentDescription = null) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
                        )

                        StatusBanner(message = state.infoMessage, isError = false)
                        StatusBanner(message = state.error, isError = true)

                        Spacer(Modifier.height(16.dp))

                        PillButton(
                            text = "Send reset link",
                            onClick = { viewModel.sendPasswordReset(email) },
                            enabled = email.isNotBlank(),
                            loading = state.isLoading
                        )
                    }
                }
            }
        }
    }
}
