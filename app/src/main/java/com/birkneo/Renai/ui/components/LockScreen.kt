package com.birkneo.Renai.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.birkneo.Renai.ui.mascot.DreadmireAnimationState
import com.birkneo.Renai.ui.mascot.DreadmireHeroShowcase
import com.birkneo.Renai.ui.theme.AppIcons
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

@Composable
fun LockScreen(
    onUnlock: suspend (String) -> Boolean,
    onIncognitoChat: () -> Unit = {}
) {
    var password by remember { mutableStateOf("") }
    var lastLookAngle by remember { mutableStateOf<Float?>(null) }
    var isVerifying by remember { mutableStateOf(false) }
    var unlockFailed by remember { mutableStateOf(false) }
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Shift header content downwards
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(top = 44.dp)
        ) {
            DreadmireHeroShowcase(
                state = when {
                    unlockFailed -> DreadmireAnimationState.FAILED
                    isVerifying -> DreadmireAnimationState.REVIEW
                    password.isNotEmpty() -> DreadmireAnimationState.REVIEW
                    else -> DreadmireAnimationState.WAITING
                },
                lookAngleDegrees = if (password.isNotEmpty()) lastLookAngle else null,
                spriteSize = 96.dp,
                statusBadgeText = when {
                    isVerifying -> "Verifying Passcode..."
                    unlockFailed -> "Incorrect Passcode"
                    password.isNotEmpty() -> "Passcode Ready"
                    else -> "Dreadmire Guard Active"
                }
            )
            
            Spacer(modifier = Modifier.height(20.dp))
            
            Text(
                text = "Screen Locked",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onBackground
            )
            
            Text(
                text = if (unlockFailed) "That passcode did not match. Try again."
                    else "Enter your screen lock passcode using the keypad, then tap Unlock.",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp)
            )

            Spacer(modifier = Modifier.height(32.dp))

            // Shortened width to match keypad (3 * 72dp + 2 * 24dp = 264dp)
            OutlinedTextField(
                value = password,
                onValueChange = { },
                readOnly = true,
                label = { Text("Password") },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.width(264.dp),
                shape = CircleShape,
                singleLine = true,
                trailingIcon = {
                    if (isVerifying) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        TextButton(
                            onClick = {
                                if (password.isNotEmpty()) {
                                    scope.launch {
                                        isVerifying = true
                                        unlockFailed = false
                                        val unlocked = try {
                                            onUnlock(password)
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (_: Exception) {
                                            false
                                        } finally {
                                            isVerifying = false
                                        }
                                        unlockFailed = !unlocked
                                    }
                                }
                            },
                            enabled = password.isNotEmpty() && !isVerifying
                        ) {
                            Text("Unlock")
                        }
                    }
                }
            )
        }

        // Numerical Keypad
        Column(
            modifier = Modifier.padding(bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "chat", "0", "backspace")
            
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                for (i in 0 until 4) {
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        for (j in 0 until 3) {
                            val key = keys[i * 3 + j]
                            if (key.isNotEmpty()) {
                                KeypadButton(
                                    text = if (key == "backspace" || key == "chat") "" else key,
                                    icon = when(key) {
                                        "backspace" -> AppIcons.Delete
                                        "chat" -> AppIcons.Chat
                                        else -> null
                                    },
                                    enabled = !isVerifying,
                                    onClick = {
                                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                        // Map keypad column/row to Dreadmire's 16-direction downward gaze angles
                                        lastLookAngle = when (j) {
                                            0 -> if (i < 2) 135f else 112.5f
                                            1 -> 90f
                                            else -> if (i < 2) 45f else 67.5f
                                        }
                                        when (key) {
                                            "backspace" -> {
                                                if (password.isNotEmpty()) {
                                                    password = password.dropLast(1)
                                                }
                                                unlockFailed = false
                                            }
                                            "chat" -> {
                                                onIncognitoChat()
                                            }
                                            else -> {
                                                password += key
                                                unlockFailed = false
                                            }
                                        }
                                    }
                                )
                            } else {
                                Spacer(modifier = Modifier.size(72.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun KeypadButton(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(72.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        contentColor = MaterialTheme.colorScheme.primary
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (icon != null) {
                Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(24.dp))
            } else {
                Text(
                    text = text,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
