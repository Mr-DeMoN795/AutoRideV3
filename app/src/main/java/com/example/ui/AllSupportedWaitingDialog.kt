package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.service.AcceptedTaxiProvider

data class AllSupportedWaitingCopy(
    val title: String,
    val acceptedFrom: String,
    val providerName: String,
    val explanation: String,
    val continueLabel: String
)

fun allSupportedWaitingCopy(isArabic: Boolean, provider: AcceptedTaxiProvider): AllSupportedWaitingCopy {
    val providerName = when (provider) {
        AcceptedTaxiProvider.JEENY -> if (isArabic) "جيني" else "Jeeny"
        AcceptedTaxiProvider.PETRA -> if (isArabic) "بترا رايد" else "Petra Ride"
    }
    return if (isArabic) {
        AllSupportedWaitingCopy(
            title = "أوتو رايد في وضع الانتظار",
            acceptedFrom = "تم قبول طلب من:",
            providerName = providerName,
            explanation = "لن يتم قبول أي طلب آخر حتى تنتهي الرحلة الحالية.",
            continueLabel = "إكمال"
        )
    } else {
        AllSupportedWaitingCopy(
            title = "Auto Ride is Waiting",
            acceptedFrom = "An order was accepted from:",
            providerName = providerName,
            explanation = "No other order will be accepted until the current trip is finished.",
            continueLabel = "Continue"
        )
    }
}

@Composable
fun AllSupportedWaitingDialog(
    isArabic: Boolean,
    provider: AcceptedTaxiProvider,
    onContinue: () -> Unit
) {
    val copy = allSupportedWaitingCopy(isArabic, provider)
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false
        )
    ) {
        CompositionLocalProvider(
            LocalLayoutDirection provides if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
        ) {
            Box(
                modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth().widthIn(max = 440.dp),
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(2.dp, Color(0xFFD89A16)),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF8E8))
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 30.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(copy.title, color = Color(0xFF332719), fontSize = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(20.dp))
                        Text(copy.acceptedFrom, color = Color(0xFF332719), fontSize = 18.sp, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(8.dp))
                        Text(copy.providerName, color = Color(0xFF8B6E45), fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(18.dp))
                        Text(copy.explanation, color = Color(0xFF332719), fontSize = 17.sp, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(26.dp))
                        Button(
                            onClick = onContinue,
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8B6E45))
                        ) {
                            Text(copy.continueLabel, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
