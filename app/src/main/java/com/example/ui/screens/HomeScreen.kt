package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    isFlashlightOn: Boolean,
    isRecording: Boolean,
    onTapFlashlight: () -> Unit,
    onLongPressRecord: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }

    val scale by animateFloatAsState(
        targetValue = if (isFlashlightOn) 1.03f else 1.0f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 400f),
        label = "glassButtonScale"
    )
    val rimColor by animateColorAsState(
        targetValue = if (isFlashlightOn) {
            Color.White.copy(alpha = 0.65f)
        } else {
            Color.White.copy(alpha = 0.34f)
        },
        label = "glassRimColor"
    )

    // Strictly 3 elements on Pure Black #0D0D0D background:
    // 1. Top Left: "Anti Flash Light" Title - 24sp Bold White
    // 2. Top Right: Small Settings Gear Icon
    // 3. Center: One Medium Circular Glass Button - 140dp, Frosted Glass, White Flashlight Icon Inside
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0D0D0D))
            .systemBarsPadding()
    ) {
        // Top Header Row: Title (Top Left) + Gear Icon (Top Right)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Anti Flash Light",
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.testTag("home_title")
            )

            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("settings_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Settings,
                    contentDescription = "Settings",
                    tint = Color.White,
                    modifier = Modifier.size(26.dp)
                )
            }
        }

        // Center: One Medium Circular Frosted Glass Button (140dp)
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .scale(scale)
                .size(140.dp)
                .drawBehind {
                    if (isFlashlightOn) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.20f),
                                    Color.White.copy(alpha = 0.04f),
                                    Color.Transparent
                                ),
                                center = center,
                                radius = size.minDimension * 0.72f
                            ),
                            radius = size.minDimension * 0.72f
                        )
                    }
                }
                .clip(CircleShape)
                .background(
                    brush = Brush.linearGradient(
                        colors = if (isFlashlightOn) {
                            listOf(
                                Color(0x66DCE6EE),
                                Color(0x428A97A3),
                                Color(0x52C7D3DD)
                            )
                        } else {
                            listOf(
                                Color(0x4AD4DEE6),
                                Color(0x285B646D),
                                Color(0x3895A0AA)
                            )
                        },
                        start = Offset(0f, 0f),
                        end = Offset(400f, 400f)
                    )
                )
                .border(
                    width = 1.5.dp,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            rimColor,
                            Color.White.copy(alpha = 0.14f),
                            rimColor.copy(alpha = 0.45f)
                        )
                    ),
                    shape = CircleShape
                )
                .drawBehind {
                    // Subtle top-left frosted specular arc highlight
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.24f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.30f, size.height * 0.22f),
                            radius = size.minDimension * 0.45f
                        )
                    )
                }
                .semantics {
                    contentDescription = if (isRecording) {
                        "Flashlight button, active"
                    } else if (isFlashlightOn) {
                        "Flashlight on, tap to turn off"
                    } else {
                        "Flashlight off, tap to turn on"
                    }
                }
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = ripple(bounded = true, color = Color.White),
                    role = Role.Button,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onTapFlashlight()
                    },
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLongPressRecord()
                    }
                )
                .testTag("flashlight_center_button"),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_flashlight_glyph),
                contentDescription = "Flashlight",
                modifier = Modifier.size(64.dp)
            )
        }
    }
}
