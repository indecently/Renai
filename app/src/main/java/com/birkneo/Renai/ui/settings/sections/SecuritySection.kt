package com.birkneo.Renai.ui.settings.sections

import android.content.Intent
import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.birkneo.Renai.di.GemmaContainer
import com.birkneo.Renai.settings.SettingsManager
import com.birkneo.Renai.ui.settings.components.SettingsLayoutGuard
import com.birkneo.Renai.ui.settings.components.SettingsSection
import com.birkneo.Renai.ui.theme.AppIcons
import com.birkneo.Renai.ui.theme.renaiElasticPress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
fun SecuritySection(
    settingsManager: SettingsManager,
    scope: CoroutineScope,
    expanded: Boolean,
    onExpandToggle: () -> Unit,
    lockEnabled: Boolean,
    lockPassword: String?
) {
    val view = LocalView.current
    val context = LocalContext.current
    var isCreatingPassword by remember { mutableStateOf(false) }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    val hasConfiguredPassword = !lockPassword.isNullOrEmpty()

    SettingsSection(
        icon = AppIcons.Shield,
        title = "Digital Assistant & Security",
        expanded = expanded,
        onExpandToggle = onExpandToggle
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // System Digital Assistant Overlay Configuration
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("System Digital Assistant Overlay", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Invoke Renai from anywhere in Android (long-press power/home, corner swipe, or Quick Settings Tile) as a floating capsule overlay. Local inference continues in the background even if the overlay is dismissed.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            runCatching {
                                val intent = Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(intent)
                            }.onFailure {
                                runCatching {
                                    val fallback = Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    context.startActivity(fallback)
                                }
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                            .renaiElasticPress(),
                        shape = CircleShape
                    ) {
                        Icon(
                            imageVector = AppIcons.Voice,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Set Default")
                    }

                    Button(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            val activeVoiceService = com.birkneo.Renai.service.GemmaAssistantService.activeInstance
                            if (activeVoiceService != null) {
                                val shown = runCatching {
                                    activeVoiceService.showSession(
                                        android.os.Bundle(),
                                        android.service.voice.VoiceInteractionSession.SHOW_WITH_ASSIST or android.service.voice.VoiceInteractionSession.SHOW_WITH_SCREENSHOT
                                    )
                                }.isSuccess
                                if (shown) return@Button
                            }
                            GemmaContainer.getAssistantInferenceManager(context).showInAppOverlay()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                            .renaiElasticPress(),
                        shape = CircleShape
                    ) {
                        Icon(
                            imageVector = AppIcons.Welcome,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Launch Overlay")
                    }
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 4.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("App Screen Lock", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Hides task previews while away and locks after 30 seconds. This passcode does not encrypt database storage; rely on Android device lock for physical security.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
                Switch(
                    checked = lockEnabled || isCreatingPassword,
                    onCheckedChange = {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        if (it) {
                            if (!hasConfiguredPassword) {
                                isCreatingPassword = true
                            } else {
                                scope.launch { settingsManager.setAppLockEnabled(true) }
                            }
                        } else {
                            isCreatingPassword = false
                            scope.launch { settingsManager.setAppLockEnabled(false) }
                        }
                    }
                )
            }

            AnimatedVisibility(
                visible = isCreatingPassword,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                    )

                    Text(
                        "Set Screen Lock Passcode",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )

                    OutlinedTextField(
                        value = newPassword,
                        onValueChange = { newPassword = it },
                        label = { Text("New Passcode (Numeric)") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = CircleShape,
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                    )

                    OutlinedTextField(
                        value = confirmPassword,
                        onValueChange = { confirmPassword = it },
                        label = { Text("Confirm Passcode") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = CircleShape,
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        isError = confirmPassword.isNotEmpty() && newPassword != confirmPassword,
                        supportingText = {
                            if (confirmPassword.isNotEmpty() && newPassword != confirmPassword) {
                                Text("Passcodes do not match")
                            } else if (newPassword.length in 1..3) {
                                Text("Minimum 4 digits")
                            }
                        }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                isCreatingPassword = false
                                newPassword = ""
                                confirmPassword = ""
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = CircleShape
                        ) {
                            Text("Cancel")
                        }

                        Button(
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                scope.launch {
                                    settingsManager.setAppLockPassword(newPassword)
                                    settingsManager.setAppLockEnabled(true)
                                    isCreatingPassword = false
                                    newPassword = ""
                                    confirmPassword = ""
                                }
                            },
                            enabled = newPassword.length >= 4 && newPassword == confirmPassword,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = CircleShape
                        ) {
                            Text("Save Passcode")
                        }
                    }
                }
            }

            if (lockEnabled && !isCreatingPassword) {
                SettingsLayoutGuard(visible = lockEnabled) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            newPassword = ""
                            confirmPassword = ""
                            isCreatingPassword = true
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = CircleShape
                    ) {
                        Text("Change Screen Lock Passcode")
                    }
                }
            }
        }
    }
}
