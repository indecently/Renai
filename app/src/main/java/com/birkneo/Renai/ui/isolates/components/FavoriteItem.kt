package com.birkneo.Renai.ui.isolates.components

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.birkneo.Renai.data.entity.ChatSession
import com.birkneo.Renai.ui.theme.AppIcons
import com.birkneo.Renai.ui.theme.RenaiPillIconBadge
import com.birkneo.Renai.ui.theme.renaiElasticPress
import com.birkneo.Renai.ui.theme.renaiOrbitalBorder

@Composable
fun FavoriteItem(
    session: ChatSession,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    val favPhase = androidx.compose.runtime.remember(session.id) {
        ((session.id.hashCode() and 0x7FFFFFFF) % 360).toFloat()
    }
    Surface(
        onClick = {
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onClick()
        },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.86f),
        tonalElevation = 2.dp,
        shadowElevation = 2.dp,
        modifier = modifier
            .padding(vertical = 4.dp)
            .renaiElasticPress(pressedScale = 0.94f)
            .renaiOrbitalBorder(
                isPill = true,
                borderWidth = 1.dp,
                baseAlpha = 0.16f,
                glowAlpha = 0.36f,
                phaseOffsetDegrees = favPhase
            )
    ) {
        Row(
            modifier = Modifier.padding(start = 7.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RenaiPillIconBadge(
                size = 32.dp,
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f),
                orbitalEnabled = false
            ) {
                if (session.imageUri != null) {
                    AsyncImage(
                        model = session.imageUri,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Icon(
                        AppIcons.Person,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            Text(
                text = session.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 120.dp)
            )

            Spacer(modifier = Modifier.width(8.dp))

            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFFFD54F).copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = AppIcons.Star,
                    contentDescription = "Favorite",
                    modifier = Modifier.size(13.dp),
                    tint = Color(0xFFFFC107)
                )
            }
        }
    }
}
