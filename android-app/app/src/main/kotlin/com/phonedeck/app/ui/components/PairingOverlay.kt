package com.phonedeck.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.phonedeck.app.data.transport.DeckTransportManager
import com.phonedeck.app.data.transport.DiscoveredMac
import com.phonedeck.app.data.transport.PairingUriParser
import com.phonedeck.app.ui.theme.DeckColors
import com.phonedeck.app.ui.theme.DeckFonts

@Composable
fun PairingOverlay(
    currentHost: String,
    currentPort: Int,
    authError: String?,
    discoveredMacs: List<DiscoveredMac>,
    onConnect: (host: String, port: Int, pin: String) -> Unit,
    onDemoMode: () -> Unit,
    onDismiss: () -> Unit
) {
    var host by remember(currentHost) { mutableStateOf(currentHost) }
    var portText by remember(currentPort) { mutableStateOf(currentPort.toString()) }
    var pin by remember { mutableStateOf("") }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = DeckColors.InkPrimary,
        unfocusedBorderColor = DeckColors.HairlineStrong,
        focusedTextColor = DeckColors.InkPrimary,
        unfocusedTextColor = DeckColors.InkPrimary,
        focusedLabelColor = DeckColors.InkSecondary,
        unfocusedLabelColor = DeckColors.InkMuted,
        cursorColor = DeckColors.SignalRed
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        val shape = RoundedCornerShape(16.dp)
        Column(
            modifier = Modifier
                .safeDrawingPadding()
                .imePadding()
                .fillMaxWidth(0.92f)
                .clip(shape)
                .background(DeckColors.SurfaceRecessed)
                .border(1.dp, DeckColors.HairlineStrong, shape)
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "PAIR NEW MAC",
                        color = DeckColors.InkPrimary,
                        style = TextStyle(
                            fontFamily = DeckFonts.Mono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            letterSpacing = 0.8.sp
                        )
                    )
                    Text(
                        text = "Enter 6-digit PIN from Mac menu bar or scan QR",
                        color = DeckColors.InkMuted,
                        fontFamily = DeckFonts.Interface,
                        fontSize = 11.sp
                    )
                }

                Text(
                    text = "DEMO",
                    color = DeckColors.InkSecondary,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .border(1.dp, DeckColors.Hairline, RoundedCornerShape(7.dp))
                        .clickable(onClick = onDemoMode)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            if (!authError.isNullOrBlank()) {
                Text(
                    text = authError,
                    color = DeckColors.SignalRed,
                    fontFamily = DeckFonts.Interface,
                    fontSize = 12.sp
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HostTargetCard(
                    label = "USB",
                    subtitle = "127.0.0.1:7742",
                    selected = host == DeckTransportManager.USB_LOOPBACK_HOST,
                    onClick = {
                        host = DeckTransportManager.USB_LOOPBACK_HOST
                        portText = "7742"
                    }
                )
                discoveredMacs.take(2).forEach { mac ->
                    HostTargetCard(
                        label = mac.name,
                        subtitle = "${mac.host}:${mac.port}",
                        selected = host == mac.host,
                        onClick = {
                            host = mac.host
                            portText = mac.port.toString()
                        }
                    )
                }
            }

            OutlinedTextField(
                value = pin,
                onValueChange = { if (it.length <= 6) pin = it.filter(Char::isDigit) },
                label = { Text("6-digit PIN") },
                placeholder = { Text("482910") },
                singleLine = true,
                colors = fieldColors,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        onConnect(host.trim(), portText.toIntOrNull() ?: 7742, pin.trim())
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { input ->
                        val parsed = PairingUriParser.parse(input)
                        if (parsed != null) {
                            host = parsed.host
                            portText = parsed.port.toString()
                            if (parsed.pin != null) pin = parsed.pin
                        } else {
                            host = input
                        }
                    },
                    label = { Text("Host or phonedeck:// URI") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.weight(1.75f)
                )
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it.filter(Char::isDigit) },
                    label = { Text("Port") },
                    singleLine = true,
                    colors = fieldColors,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(0.85f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Box(
                    modifier = Modifier
                        .height(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(DeckColors.Surface)
                        .border(1.dp, DeckColors.HairlineStrong, RoundedCornerShape(10.dp))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "CLOSE",
                        color = DeckColors.InkSecondary,
                        style = TextStyle(fontFamily = DeckFonts.Mono, fontSize = 11.sp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .height(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(DeckColors.SurfaceInverted)
                        .clickable {
                            onConnect(host.trim(), portText.toIntOrNull() ?: 7742, pin.trim())
                        }
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "CONNECT",
                        color = DeckColors.Canvas,
                        style = TextStyle(
                            fontFamily = DeckFonts.Mono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 11.sp
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun HostTargetCard(
    label: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) DeckColors.SurfaceRaised else DeckColors.Surface)
            .border(1.dp, if (selected) DeckColors.SignalRed else DeckColors.Hairline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            color = DeckColors.InkPrimary,
            fontFamily = DeckFonts.Interface,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp
        )
        Text(
            text = subtitle,
            color = DeckColors.InkMuted,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontSize = 10.sp,
                fontFeatureSettings = "tnum"
            )
        )
    }
}
