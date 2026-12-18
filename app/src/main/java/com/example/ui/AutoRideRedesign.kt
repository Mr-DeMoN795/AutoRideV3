package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import com.example.account.InvitationCodeHelper
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.service.NotificationRecord
import com.example.service.NotificationType
import com.example.service.ProtectionIssue
import com.example.service.SubscriptionStatus
import com.example.service.TaxiApp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Ink = Color(0xFF090D10)
private val CardDark = Color(0xFF151B20)
private val CardRaised = Color(0xFF1D252C)
private val Gold = Color(0xFFFFB72B)
private val GoldSoft = Color(0xFFFFD56A)
private val Muted = Color(0xFF9AA4AC)
private val Success = Color(0xFF19A85B)
private val Danger = Color(0xFFE83F50)

internal fun runStopButtonColor(isRunning: Boolean): Color = if (isRunning) Danger else Success

@Composable
private fun ResponsiveContent(content: @Composable BoxScope.() -> Unit) {
    val horizontalMargin = dimensionResource(R.dimen.screen_horizontal_margin)
    val contentMaxWidth = dimensionResource(R.dimen.content_max_width)
    Box(
        modifier = Modifier.fillMaxSize().background(Ink).padding(horizontal = horizontalMargin),
        contentAlignment = Alignment.TopCenter
    ) {
        Box(Modifier.fillMaxWidth().widthIn(max = contentMaxWidth), content = content)
    }
}

@Composable
fun ComparisonChoiceButton(
    label: String,
    selected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .height(44.dp)
            .clip(shape)
            .background(if (selected) Gold else CardRaised)
            .border(1.dp, if (selected) GoldSoft else Color(0xFF39444C), shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (selected) Ink else Muted,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun VerticalScrollIndicator(
    state: androidx.compose.foundation.ScrollState,
    modifier: Modifier = Modifier
) {
    if (state.maxValue <= 0) return
    BoxWithConstraints(modifier.width(4.dp).fillMaxHeight()) {
        val viewportPx = with(LocalDensity.current) { maxHeight.toPx() }
        val visibleFraction = (viewportPx / (viewportPx + state.maxValue.coerceAtLeast(1))).coerceIn(.12f, 1f)
        val thumbHeight = maxHeight * visibleFraction
        val progress = state.value.toFloat() / state.maxValue.toFloat()
        val offset = (maxHeight - thumbHeight) * progress
        Box(
            Modifier.offset(y = offset).fillMaxWidth().height(thumbHeight)
                .background(Gold.copy(alpha = .65f), RoundedCornerShape(50))
        )
    }
}

@Composable
private fun LazyListScrollIndicator(
    state: androidx.compose.foundation.lazy.LazyListState,
    modifier: Modifier = Modifier
) {
    val info = state.layoutInfo
    val visible = info.visibleItemsInfo.size
    if (visible == 0 || info.totalItemsCount <= visible) return
    BoxWithConstraints(modifier.width(4.dp).fillMaxHeight()) {
        val thumbHeight = maxOf(28.dp, maxHeight * (visible.toFloat() / info.totalItemsCount))
        val maxFirst = (info.totalItemsCount - visible).coerceAtLeast(1)
        val progress = info.visibleItemsInfo.first().index.toFloat() / maxFirst
        Box(
            Modifier.offset(y = (maxHeight - thumbHeight) * progress).fillMaxWidth().height(thumbHeight)
                .background(Gold.copy(alpha = .65f), RoundedCornerShape(50))
        )
    }
}

object OrderConditionSummary {
    fun format(
        isArabic: Boolean,
        priceEnabled: Boolean,
        priceGreater: Boolean,
        price: Float,
        timeMinutes: Int
    ): String {
        val parts = mutableListOf<String>()
        if (priceEnabled) {
            val sign = if (priceGreater) "≥" else "≤"
            parts += if (isArabic) "السعر $sign ${"%.2f".format(java.util.Locale.ENGLISH, price)} د.أ"
            else "Price $sign ${"%.2f".format(java.util.Locale.ENGLISH, price)} JOD"
        }
        parts += if (isArabic) "الوقت ≤ $timeMinutes دقيقة" else "ETA ≤ $timeMinutes min"
        return parts.joinToString(" • ")
    }
}

@Composable
fun AutoRideHomeScreen(
    isArabic: Boolean,
    isRunning: Boolean,
    selectedTaxi: TaxiApp,
    soundEnabled: Boolean,
    rejectEnabled: Boolean,
    navigationEnabled: Boolean,
    conditionSummary: String,
    blockedLocations: List<String>,
    onProfile: () -> Unit,
    onOptions: () -> Unit,
    onLanguageToggle: () -> Unit,
    onRunToggle: () -> Unit,
    onTaxiSelected: (TaxiApp) -> Unit,
    onSoundToggle: () -> Unit,
    onRejectToggle: () -> Unit,
    onNavigationToggle: () -> Unit,
    onOrderConditions: () -> Unit,
    onBlockedLocations: () -> Unit,
    batteryGranted: Boolean = true,
    onBatteryFix: () -> Unit = {},
    onBrandFix: () -> Unit = onBatteryFix,
    isAdjustingCaptureBox: Boolean = false,
    unreadNotificationsCount: Int = 0,
    onNotifications: () -> Unit = {}
) {
    fun t(ar: String, en: String) = if (isArabic) ar else en
    val verticalMargin = dimensionResource(R.dimen.screen_vertical_margin)
    val cardSpacing = dimensionResource(R.dimen.card_spacing)
    ResponsiveContent {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = verticalMargin, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(cardSpacing)
        ) {
        item {
            Box(
                modifier = Modifier.fillMaxWidth().height(48.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier.align(Alignment.CenterStart),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    RoundAction(
                        Icons.Default.Person,
                        t("الملف الشخصي", "Profile"),
                        onProfile
                    )
                    NotificationBellAction(
                        description = t("الإشعارات", "Notifications"),
                        unreadCount = unreadNotificationsCount,
                        onClick = onNotifications
                    )
                }
                Text(
                    t("اوتو رايد", "Auto Ride"),
                    color = Gold,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.align(Alignment.Center)
                )
                Row(
                    modifier = Modifier.align(Alignment.CenterEnd),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    LanguageAction(if (isArabic) "AR" else "EN", onLanguageToggle)
                    RoundAction(
                        Icons.Default.Settings,
                        t("الخيارات", "Options"),
                        onOptions
                    )
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onRunToggle),
                colors = CardDefaults.cardColors(containerColor = if (isRunning) Color(0xFF3A2B0D) else CardDark),
                border = BorderStroke(1.dp, if (isRunning) GoldSoft else Gold.copy(alpha = .55f)),
                shape = RoundedCornerShape(22.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier.size(68.dp).background(Gold.copy(alpha = .14f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isRunning) {
                            Box(Modifier.size(22.dp).background(Gold, RoundedCornerShape(4.dp)))
                        } else {
                            Icon(Icons.Default.PlayArrow, null, tint = Gold, modifier = Modifier.size(38.dp))
                        }
                    }
                    Text(t("اوتو رايد", "Auto Ride"), color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    Text(
                        when {
                            isRunning -> t("يعمل الآن", "Detecting orders")
                            isAdjustingCaptureBox -> t("اضبط المربع الأحمر ثم اضغط تثبيت وتشغيل", "Adjust the Red Box, then tap Lock & Run")
                            else -> t("جاهز لاكتشاف الطلبات", "Ready to detect orders")
                        },
                        color = Muted,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                    Button(
                        onClick = onRunToggle,
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        colors = if (!isRunning && isAdjustingCaptureBox) {
                            ButtonDefaults.buttonColors(containerColor = Gold)
                        } else {
                            ButtonDefaults.buttonColors(containerColor = runStopButtonColor(isRunning))
                        },
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        val buttonContentColor = if (!isRunning && isAdjustingCaptureBox) Ink else Color.White
                        if (isRunning) {
                            Box(Modifier.size(14.dp).background(Color.White, RoundedCornerShape(2.dp)))
                        } else {
                            Icon(Icons.Default.PlayArrow, null, tint = buttonContentColor)
                        }
                        Spacer(Modifier.width(7.dp))
                        Text(
                            when {
                                isRunning -> t("إيقاف", "STOP")
                                isAdjustingCaptureBox -> t("تثبيت وتشغيل", "Lock & Run")
                                else -> t("تشغيل", "RUN")
                            },
                            color = buttonContentColor,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        if (!batteryGranted) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onBatteryFix),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF2C2415)),
                    border = BorderStroke(1.dp, Gold),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier.size(40.dp).background(Gold.copy(alpha = 0.2f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Warning, null, tint = Gold, modifier = Modifier.size(24.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = t("حماية التطبيق من الإغلاق في الخلفية", "Prevent Background Kill"),
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = t("اضغط هنا لاختيار وضع 'غير مقيد' وضمان استمرار الخدمة.", "Tap to set battery to 'Unrestricted' and keep AutoRide active."),
                                color = Muted,
                                fontSize = 11.5.sp
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = onBatteryFix,
                            colors = ButtonDefaults.buttonColors(containerColor = Gold),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(t("إصلاح", "Fix"), color = Color(0xFF1E1708), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        item {
            SectionCard(title = t("تطبيق التكسي", "Taxi App"), subtitle = t("اختر تطبيقاً واحداً", "Select one taxi app to work with.")) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProviderTile(R.drawable.ic_jeeny_brand, t("جيني", "Jeeny"), selectedTaxi == TaxiApp.JEENY, Modifier.weight(1f)) {
                        onTaxiSelected(TaxiApp.JEENY)
                    }
                    ProviderTile(R.drawable.ic_petra_brand, t("بترا رايد", "Petra Ride"), selectedTaxi == TaxiApp.PETRA_RIDE, Modifier.weight(1f)) {
                        onTaxiSelected(TaxiApp.PETRA_RIDE)
                    }
                    ProviderTile(R.drawable.ic_all_supported_brand, t("كل التطبيقات", "All Supported"), selectedTaxi == TaxiApp.ALL_SUPPORTED, Modifier.weight(1f)) {
                        onTaxiSelected(TaxiApp.ALL_SUPPORTED)
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FeatureTile(
                    "🔊",
                    t("صوت عند القبول", "Sound on Acceptance"),
                    soundEnabled,
                    Modifier.fillMaxWidth(),
                    onSoundToggle
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FeatureTile(
                        "◆",
                        t("فتح الخريطة", "Auto Opens Map"),
                        navigationEnabled,
                        Modifier.weight(1f),
                        onNavigationToggle
                    )
                    FeatureTile(
                        "⊘",
                        t("الغاء الطلبات", "Reject Non-Matching"),
                        rejectEnabled,
                        Modifier.weight(1f),
                        onRejectToggle
                    )
                }
            }
        }

        item {
            HomeSummaryRow(
                icon = "▣",
                title = t("شروط الطلب", "Order Conditions"),
                summary = conditionSummary,
                onClick = onOrderConditions
            )
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HomeSummaryRow(
                    icon = "●",
                    title = t("المواقع المحظورة", "Blocked Locations"),
                    summary = t("${blockedLocations.size} مواقع", "${blockedLocations.size} locations"),
                    onClick = onBlockedLocations
                )
                if (blockedLocations.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        blockedLocations.take(3).forEach { LocationChip(it, Modifier.weight(1f, fill = false)) }
                        if (blockedLocations.size > 3) LocationChip("+${blockedLocations.size - 3}")
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun RoundAction(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    IconButton(
        onClick = onClick,
        modifier = modifier.size(46.dp).background(CardRaised, CircleShape)
    ) {
        Icon(icon, description, tint = Color.White)
    }
}

@Composable
private fun NotificationBellAction(
    description: String,
    unreadCount: Int,
    onClick: () -> Unit
) {
    Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .size(46.dp)
                .background(CardRaised, CircleShape)
                .testTag("notifications_button")
        ) {
            Icon(Icons.Default.Notifications, description, tint = Color.White)
        }
        if (unreadCount > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .sizeIn(minWidth = 18.dp, minHeight = 18.dp)
                    .background(Danger, CircleShape)
                    .border(1.5.dp, Ink, CircleShape)
                    .padding(horizontal = 4.dp)
                    .testTag("notifications_unread_badge"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (unreadCount > 9) "9+" else unreadCount.toString(),
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        }
    }
}

@Composable
private fun LanguageAction(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(42.dp)
            .widthIn(min = 46.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(CardRaised)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = GoldSoft,
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold
        )
    }
}

@Composable
private fun SectionCard(title: String, subtitle: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(CardDark), shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, Color(0xFF28323A))) {
        Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, color = Muted, fontSize = 11.sp)
            content()
        }
    }
}

@Composable
private fun ProviderTile(
    @DrawableRes iconRes: Int,
    label: String,
    selectedValue: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val tileHeight = dimensionResource(R.dimen.tile_height)
    Card(
        modifier = modifier.height(tileHeight).semantics { selected = selectedValue; role = Role.RadioButton }.clickable(onClick = onClick),
        colors = CardDefaults.cardColors(if (selectedValue) Color(0xFF3A2A09) else CardRaised),
        border = BorderStroke(if (selectedValue) 2.dp else 1.dp, if (selectedValue) Gold else Color(0xFF2A343C)),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Image(
                painter = painterResource(iconRes),
                contentDescription = label,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(10.dp))
            )
            Spacer(Modifier.height(6.dp))
            Text(
                label,
                color = Color.White,
                fontSize = 11.5.sp,
                fontWeight = if (selectedValue) FontWeight.Bold else FontWeight.Normal,
                textAlign = TextAlign.Center,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun FeatureTile(mark: String, label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val tileHeight = dimensionResource(R.dimen.tile_height)
    Card(
        modifier = modifier.height(tileHeight).semantics { selected = enabled; role = Role.Switch }.clickable(onClick = onClick),
        colors = CardDefaults.cardColors(if (enabled) Color(0xFF3A2A09) else CardDark),
        border = BorderStroke(1.dp, if (enabled) Gold else Color(0xFF28323A)),
        shape = RoundedCornerShape(17.dp)
    ) {
        Column(Modifier.fillMaxSize().padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(mark, color = Gold, fontSize = 23.sp)
            Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2)
            Text(if (enabled) "ON" else "OFF", color = if (enabled) GoldSoft else Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ReservedFeatureTile(modifier: Modifier, description: String) {
    val tileHeight = dimensionResource(R.dimen.tile_height)
    Card(modifier = modifier.height(tileHeight).semantics { contentDescription = description }, colors = CardDefaults.cardColors(CardDark), shape = RoundedCornerShape(17.dp)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("+", color = Color(0xFF4B555D), fontSize = 28.sp)
        }
    }
}

@Composable
private fun HomeSummaryRow(icon: String, title: String, summary: String, onClick: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick), colors = CardDefaults.cardColors(CardDark), shape = RoundedCornerShape(15.dp)) {
        Row(Modifier.fillMaxWidth().padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(icon, color = Gold, fontSize = 21.sp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(summary, color = Muted, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text("›", color = Muted, fontSize = 27.sp)
        }
    }
}

@Composable
private fun LocationChip(text: String, modifier: Modifier = Modifier) {
    Text(text, color = GoldSoft, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = modifier.background(CardRaised, RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 5.dp))
}

@Composable
fun BlockedLocationsDraftDialog(
    isArabic: Boolean,
    initialLocations: Set<String>,
    onDismiss: () -> Unit,
    onSave: (Set<String>) -> Unit
) {
    fun t(ar: String, en: String) = if (isArabic) ar else en
    var draft by remember(initialLocations) { mutableStateOf(initialLocations.toSet()) }
    var input by remember { mutableStateOf("") }
    fun addPendingLocation() {
        val value = input.trim()
        if (value.isNotEmpty() && draft.none { it.equals(value, ignoreCase = true) }) {
            draft = draft + value
        }
        input = ""
    }
    val dialogMaxWidth = dimensionResource(R.dimen.dialog_max_width)
    val dialogMargin = dimensionResource(R.dimen.dialog_horizontal_margin)
    val listState = rememberLazyListState()
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(dialogMargin), contentAlignment = Alignment.Center) {
            val availableHeight = maxHeight
            Card(
                modifier = Modifier.fillMaxWidth().widthIn(max = dialogMaxWidth).heightIn(max = availableHeight),
                colors = CardDefaults.cardColors(CardDark),
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, Gold.copy(alpha = .45f))
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.LocationOn, null, tint = Gold)
                        Spacer(Modifier.width(8.dp))
                        Text(t("المواقع المحظورة", "Blocked Locations"), color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, t("إلغاء", "Cancel"), tint = Color.White) }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = input,
                            onValueChange = { input = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            placeholder = { Text(t("اسم الموقع", "Location name")) },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { addPendingLocation() }),
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = Gold)
                        )
                        Button(
                            onClick = { addPendingLocation() },
                            colors = ButtonDefaults.buttonColors(containerColor = Gold),
                            shape = RoundedCornerShape(11.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Text(
                                t("إضافة", "ADD"),
                                color = Ink,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                    Box(Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = availableHeight * .48f)) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxWidth().padding(end = 9.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            items(draft.toList().sorted()) { location ->
                                Row(Modifier.fillMaxWidth().background(CardRaised, RoundedCornerShape(12.dp)).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(location, color = Color.White, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    IconButton(onClick = { draft = draft - location }, modifier = Modifier.size(34.dp)) {
                                        Icon(Icons.Default.Delete, t("إزالة", "Remove"), tint = Danger)
                                    }
                                }
                            }
                        }
                        LazyListScrollIndicator(listState, Modifier.align(Alignment.CenterEnd))
                    }
                    Button(
                        onClick = {
                            val pending = input.trim()
                            val finalDraft = if (pending.isNotEmpty() && draft.none { it.equals(pending, ignoreCase = true) }) {
                                draft + pending
                            } else {
                                draft
                            }
                            onSave(finalDraft)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(Gold)
                    ) {
                        Text(t("حفظ", "Save"), color = Ink, fontWeight = FontWeight.Bold)
                    }
                    TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text(t("إلغاء", "Cancel"), color = Color.White) }
                }
            }
        }
    }
}

@Composable
fun AutoRideOptionsScreen(
    isArabic: Boolean,
    overlayGranted: Boolean,
    accessibilityGranted: Boolean,
    batteryGranted: Boolean,
    notificationsGranted: Boolean,
    versionName: String,
    onBack: () -> Unit,
    onOverlayFix: () -> Unit,
    onAccessibilityFix: () -> Unit,
    onBatteryFix: () -> Unit,
    onNotificationsFix: () -> Unit,
    onBrandFix: () -> Unit = onBatteryFix,
    onCleanCache: () -> Unit = {}
) {
    fun t(ar: String, en: String) = if (isArabic) ar else en
    val verticalMargin = dimensionResource(R.dimen.screen_vertical_margin)
    val cardSpacing = dimensionResource(R.dimen.card_spacing)
    val context = androidx.compose.ui.platform.LocalContext.current
    var showCleanCacheDialog by remember { mutableStateOf(false) }
    var showHuaweiGuideDialog by remember { mutableStateOf(false) }

    if (showHuaweiGuideDialog) {
        HuaweiAppLaunchGuideDialog(
            isArabic = isArabic,
            onDismiss = {
                showHuaweiGuideDialog = false
            },
            onOpenSettings = {
                showHuaweiGuideDialog = false
                onBrandFix()
            },
            onConfirmConfigured = {
                com.example.service.DeviceProtectionHelper.setBrandProtectionConfigured(context, true)
                showHuaweiGuideDialog = false
            }
        )
    }

    if (showCleanCacheDialog) {
        AlertDialog(
            onDismissRequest = { showCleanCacheDialog = false },
            containerColor = CardDark,
            title = {
                Text(
                    text = t("مسح الذاكرة المؤقتة", "Clean Cache"),
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = Gold
                )
            },
            text = {
                Text(
                    text = t(
                        "هل تريد مسح ملفات الذاكرة المؤقتة وإعادة تحديث اتصالات التطبيق؟ لن تفقد أي إعدادات أو شروط محفوظة.",
                        "Do you want to clear temporary cache files and refresh app connections? Your saved settings and conditions will not be lost."
                    ),
                    color = Muted,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showCleanCacheDialog = false
                        onCleanCache()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Gold,
                        contentColor = Color.Black
                    ),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(t("تنظيف الآن", "Clean Now"), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCleanCacheDialog = false }) {
                    Text(t("إلغاء", "Cancel"), color = Muted)
                }
            },
            shape = RoundedCornerShape(16.dp)
        )
    }

    ResponsiveContent {
        Column(Modifier.fillMaxSize().padding(vertical = verticalMargin).navigationBarsPadding().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(cardSpacing)) {
            ScreenHeader(t("الخيارات", "Options"), t("إعداد اوتو رايد", "Configure Auto Ride"), onBack)
            SectionCard(t("الصلاحيات والحماية", "Permissions & Protection"), t("مطلوبة لعمل اوتو رايد بشكل مستمر دون توقف", "Required for Auto Ride to work continuously without stopping.")) {
                PermissionStatusRow(Icons.Default.AccountBox, t("الظهور فوق التطبيقات", "Display Over Apps"), overlayGranted, isArabic, onOverlayFix)
                PermissionStatusRow(Icons.Default.Person, t("خدمة إمكانية الوصول", "Accessibility Service"), accessibilityGranted, isArabic, onAccessibilityFix)
                PermissionStatusRow(Icons.Default.Lock, t("إعدادات البطارية (بدون قيود)", "Battery Exemption (Unrestricted)"), batteryGranted, isArabic, onBatteryFix)
                PermissionStatusRow(Icons.Default.Notifications, t("إشعارات التطبيق", "App Notifications"), notificationsGranted, isArabic, onNotificationsFix)
                if (com.example.service.DeviceProtectionHelper.hasBrandSpecificOptimization()) {
                    val brand = com.example.service.DeviceProtectionHelper.getDeviceBrand()
                    val brandTitle = com.example.service.DeviceProtectionHelper.getBrandProtectionTitle(brand, isArabic)
                    val brandDescription = com.example.service.DeviceProtectionHelper.getBrandProtectionDescription(brand, isArabic)
                    val brandConfigured = remember(showHuaweiGuideDialog, batteryGranted) {
                        com.example.service.DeviceProtectionHelper.isBrandProtectionConfigured(context)
                    }
                    ActionSettingsRow(
                        icon = Icons.Default.Settings,
                        title = brandTitle,
                        subtitle = brandDescription,
                        actionLabel = if (brandConfigured) t("✓ تم الضبط", "✓ Done") else t("فتح", "Open"),
                        isConfigured = brandConfigured,
                        onClick = {
                            if (com.example.service.DeviceProtectionHelper.isHuaweiOrHonor()) {
                                showHuaweiGuideDialog = true
                            } else {
                                onBrandFix()
                            }
                        }
                    )
                }
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = CardRaised.copy(alpha = 0.6f)
                )
                CleanCacheActionRow(
                    isArabic = isArabic,
                    onCleanClick = { showCleanCacheDialog = true }
                )
            }
            ServiceHealthCard(isArabic = isArabic, onAccessibilityFix = onAccessibilityFix, onBatteryFix = onBatteryFix)
            SettingsRow(Icons.Default.Info, t("إصدار التطبيق", "App Version"), t("الإصدار $versionName", "Version $versionName"), null)
        }
    }
}

@Composable
private fun ScreenHeader(title: String, subtitle: String, onBack: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 62.dp), contentAlignment = Alignment.Center) {
        IconButton(onClick = onBack, modifier = Modifier.size(48.dp).align(Alignment.CenterStart).background(CardRaised, CircleShape)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
            if (subtitle.isNotEmpty()) Text(subtitle, color = Muted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun PermissionStatusRow(
    icon: ImageVector,
    title: String,
    granted: Boolean,
    isArabic: Boolean,
    onFix: () -> Unit
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 62.dp).clickable(enabled = !granted, onClick = onFix).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Gold, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(13.dp))
        Text(title, color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
        Text(
            if (granted) {
                if (isArabic) "✓ مفعّل" else "✓ Active"
            } else {
                if (isArabic) "إصلاح" else "Fix"
            },
            color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.background(if (granted) Success else Danger, RoundedCornerShape(10.dp)).padding(horizontal = 13.dp, vertical = 8.dp))
    }
}

@Composable
private fun ActionSettingsRow(
    icon: ImageVector,
    title: String,
    actionLabel: String,
    subtitle: String? = null,
    isConfigured: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 62.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = Gold, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(13.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = Muted,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Button(
            onClick = onClick,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isConfigured) Success else CardRaised,
                contentColor = if (isConfigured) Color.White else Gold
            ),
            shape = RoundedCornerShape(10.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            modifier = Modifier.defaultMinSize(minHeight = 36.dp)
        ) {
            Text(
                text = actionLabel,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun CleanCacheActionRow(
    isArabic: Boolean,
    onCleanClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 62.dp)
            .clickable(onClick = onCleanClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(CardRaised),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = null,
                tint = Gold,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (isArabic) "مسح الذاكرة وتحديث الاتصال" else "Clean Cache & Refresh Connection",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White
            )
            Text(
                text = if (isArabic) "تفريغ الكاش وإعادة مزامنة الخدمات" else "Clear cache & resync services",
                style = MaterialTheme.typography.labelSmall,
                color = Muted
            )
        }
        Spacer(Modifier.width(8.dp))
        Button(
            onClick = onCleanClick,
            colors = ButtonDefaults.buttonColors(
                containerColor = CardRaised,
                contentColor = Gold
            ),
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            modifier = Modifier.defaultMinSize(minHeight = 36.dp)
        ) {
            Text(
                text = if (isArabic) "تنظيف" else "Clean",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
            )
        }
    }
}

@Composable
private fun SettingsRow(icon: ImageVector, title: String, value: String, onClick: (() -> Unit)?) {
    val rowHeight = dimensionResource(R.dimen.settings_row_height)
    val cornerRadius = dimensionResource(R.dimen.card_corner_radius)
    Card(modifier = Modifier.fillMaxWidth().heightIn(min = rowHeight).clickable(enabled = onClick != null) { onClick?.invoke() }, colors = CardDefaults.cardColors(CardDark), shape = RoundedCornerShape(cornerRadius)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = Gold, modifier = Modifier.size(27.dp))
            Spacer(Modifier.width(12.dp))
            Text(title, color = Color.White, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(value, color = Muted, fontSize = 13.sp)
            if (onClick != null) Text("  ›", color = Muted, fontSize = 23.sp)
        }
    }
}

@Composable
fun AutoRideProfileScreen(
    isArabic: Boolean,
    accountId: String,
    phone: String,
    email: String,
    subscriptionStatus: SubscriptionStatus,
    subscriptionRemaining: String,
    onBack: () -> Unit,
    onResubscribe: () -> Unit = {},
    invitationCode: String = "",
    onJoinGroup: () -> Unit,
    onSupport: () -> Unit,
    onLogoutConfirmed: () -> Unit
) {
    fun t(ar: String, en: String) = if (isArabic) ar else en
    val context = LocalContext.current
    var confirmLogout by remember { mutableStateOf(false) }
    val verticalMargin = dimensionResource(R.dimen.screen_vertical_margin)
    val cardSpacing = dimensionResource(R.dimen.card_spacing)
    ResponsiveContent {
      LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = verticalMargin, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(cardSpacing)) {
        item { ScreenHeader(t("الملف الشخصي", "Profile"), "", onBack) }
        item {
            SectionCard(t("معلومات الحساب", "Account Information"), "") {
                ProfileValueRow(t("معرف الحساب", "Account ID"), accountId.ifBlank { "—" })
                ProfileValueRow(t("رقم الهاتف", "Phone Number"), phone.ifBlank { "—" })
            }
        }
        if (invitationCode.isNotBlank()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(CardDark),
                    border = BorderStroke(1.dp, Gold.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth().testTag("invitation_code_card")
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = null,
                                tint = Gold,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = t("دعوة الأصدقاء (اكسب 3 أيام)", "Invite Friends (Earn 3 Days)"),
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp
                                )
                                Text(
                                    text = t(
                                        "شارك رمزك مع أصدقائك، وعند تسجيلهم ستحصل على 3 أيام اشتراك إضافية!",
                                        "Share your code with friends. When they register, you receive 3 bonus days of subscription!"
                                    ),
                                    color = Muted,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp
                                )
                            }
                        }

                        // Code Display Container with Copy & Share Actions
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(CardRaised, RoundedCornerShape(12.dp))
                                .border(1.dp, Gold.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(
                                    text = t("رمز الدعوة الخاص بك", "Your Invitation Code"),
                                    color = Muted,
                                    fontSize = 11.sp
                                )
                                Text(
                                    text = invitationCode,
                                    color = Gold,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 2.sp
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                var isCopied by remember { mutableStateOf(false) }
                                androidx.compose.runtime.LaunchedEffect(isCopied) {
                                    if (isCopied) {
                                        kotlinx.coroutines.delay(2000)
                                        isCopied = false
                                    }
                                }

                                // Copy Button
                                IconButton(
                                    onClick = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        if (clipboard != null) {
                                            val clip = ClipData.newPlainText("Auto Ride Invite Code", invitationCode)
                                            runCatching {
                                                clipboard.setPrimaryClip(clip)
                                            }.onSuccess {
                                                isCopied = true
                                                Toast.makeText(
                                                    context,
                                                    t("تم نسخ رمز الدعوة", "Invitation code copied"),
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                    },
                                    modifier = Modifier
                                        .size(42.dp)
                                        .background(Gold.copy(alpha = 0.15f), RoundedCornerShape(10.dp))
                                        .testTag("copy_invite_code_button")
                                ) {
                                    if (isCopied) {
                                        Icon(
                                            imageVector = Icons.Default.Done,
                                            contentDescription = t("تم النسخ", "Copied"),
                                            tint = Success,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    } else {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_copy),
                                            contentDescription = t("نسخ", "Copy"),
                                            tint = Gold,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                                // Share Button
                                IconButton(
                                    onClick = {
                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(
                                                Intent.EXTRA_TEXT,
                                                InvitationCodeHelper.shareMessage(invitationCode, isArabic)
                                            )
                                        }
                                        runCatching {
                                            context.startActivity(
                                                Intent.createChooser(shareIntent, t("مشاركة رمز الدعوة", "Share Invitation Code"))
                                            )
                                        }
                                    },
                                    modifier = Modifier
                                        .size(42.dp)
                                        .background(Gold, RoundedCornerShape(10.dp))
                                        .testTag("share_invite_code_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Share,
                                        contentDescription = t("مشاركة", "Share"),
                                        tint = Color.Black,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(Color(0xFF211B0D)), border = BorderStroke(1.dp, Gold.copy(alpha = .6f)), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("♛", color = Gold, fontSize = 24.sp)
                        Spacer(Modifier.width(8.dp))
                        Text(t("اشتراك اوتو رايد", "Auto Ride Subscription"), color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        val statusLabel = when (subscriptionStatus) {
                            SubscriptionStatus.ACTIVE -> t("نشط", "Active")
                            SubscriptionStatus.EXPIRED -> t("منتهي", "Expired")
                            SubscriptionStatus.INACTIVE -> t("غير نشط", "Inactive")
                            else -> t("قيد التحقق", "Unverified")
                        }
                        Text(statusLabel, color = Color.White, fontSize = 11.sp,
                            modifier = Modifier.background(if (subscriptionStatus == SubscriptionStatus.ACTIVE) Success else Danger, RoundedCornerShape(9.dp)).padding(horizontal = 9.dp, vertical = 5.dp))
                    }
                    CompositionLocalProvider(
                        LocalLayoutDirection provides
                            if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
                    ) {
                        Text(
                            subscriptionRemaining,
                            color = Color.White,
                            fontSize = 14.sp,
                            textAlign = if (isArabic) TextAlign.Start else TextAlign.Start,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
        item { SettingsRow(Icons.Default.Person, t("انضم لمجموعة واتساب", "Join WhatsApp Group"), "", onJoinGroup) }
        item { SettingsRow(Icons.Default.Send, t("الدعم (واتساب)", "Support (WhatsApp)"), "", onSupport) }
        item {
            Button(onClick = { confirmLogout = true }, modifier = Modifier.fillMaxWidth().height(52.dp), colors = ButtonDefaults.buttonColors(Color(0xFF3A1014)), border = BorderStroke(1.dp, Danger), shape = RoundedCornerShape(14.dp)) {
                Text(t("تسجيل الخروج", "Log out"), color = Danger, fontWeight = FontWeight.Bold)
            }
        }
      }
    }
    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            containerColor = CardDark,
            title = { Text(t("تسجيل الخروج من اوتو رايد؟", "Log out of Auto Ride?"), color = Color.White) },
            confirmButton = { TextButton(onClick = { confirmLogout = false; onLogoutConfirmed() }) { Text(t("تسجيل الخروج", "Log out"), color = Danger) } },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text(t("إلغاء", "Cancel"), color = Color.White) } }
        )
    }
}

@Composable
private fun ProfileValueRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().background(CardRaised, RoundedCornerShape(12.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = Muted, fontSize = 11.sp)
            Text(value, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun HuaweiAppLaunchGuideDialog(
    isArabic: Boolean,
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit,
    onConfirmConfigured: () -> Unit = {}
) {
    fun t(ar: String, en: String) = if (isArabic) ar else en

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1E1B18),
        shape = RoundedCornerShape(24.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(36.dp).background(Gold.copy(alpha = 0.2f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Settings, contentDescription = null, tint = Gold, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = t("إعدادات التشغيل والحماية (هواوي / هونر)", "App Launch & Protection (Huawei / Honor)"),
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = t(
                        "لضمان بقاء اوتو رايد يعمل باستمرار في الخلفية دون أن يوقفه نظام الهاتف، اضبط الإعدادات التالية في شاشة النظام:",
                        "To prevent EMUI / MagicOS from stopping Auto Ride in the background, configure these settings in the system screen:"
                    ),
                    color = Muted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )

                // Step 1: Manage Automatically OFF
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = CardDark),
                    border = BorderStroke(1.dp, Color(0xFF3F3B35)),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = t("1. إيقاف «إدارة تلقائية»", "1. Turn OFF «Manage Automatically»"),
                            color = Gold,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF282520), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(t("إدارة تلقائية", "Manage automatically"), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text(t("تقييد التشغيل غير الضروري لتوفير الطاقة", "Restrict unnecessary operations to save power"), color = Muted, fontSize = 10.5.sp)
                            }
                            // Visual Switch OFF
                            Box(
                                modifier = Modifier
                                    .width(42.dp)
                                    .height(24.dp)
                                    .background(Color(0xFF555048), RoundedCornerShape(12.dp))
                                    .padding(2.dp),
                                contentAlignment = androidx.compose.ui.AbsoluteAlignment.CenterLeft
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .background(Color.White, CircleShape)
                                )
                            }
                        }
                    }
                }

                // Step 2: Manage Manually (all 3 ON)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = CardDark),
                    border = BorderStroke(1.dp, Color(0xFF3F3B35)),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = t("2. تفعيل خيارات «إدارة يدوية» الثلاثة", "2. Turn ON all 3 «Manage Manually» toggles"),
                            color = Gold,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )

                        val manualItems = listOf(
                            Pair(t("التشغيل التلقائي", "Auto-launch"), t("عند تشغيل الجهاز أو في الخلفية", "At startup or in background")),
                            Pair(t("التشغيل الثانوي", "Secondary launch"), t("إمكانية تشغيل تطبيق بواسطة تطبيقات أخرى", "Can be started by other apps")),
                            Pair(t("التشغيل في الخلفية", "Run in background"), t("السماح للتطبيقات بالعمل في الخلفية باستمرار", "Allow apps to run in background"))
                        )

                        manualItems.forEach { (title, subtitle) ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color(0xFF282520), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(title, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                                    Text(subtitle, color = Muted, fontSize = 10.sp)
                                }
                                // Visual Switch ON (Blue active switch)
                                Box(
                                    modifier = Modifier
                                        .width(42.dp)
                                        .height(24.dp)
                                        .background(Color(0xFF2196F3), RoundedCornerShape(12.dp))
                                        .padding(2.dp),
                                    contentAlignment = androidx.compose.ui.AbsoluteAlignment.CenterRight
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(20.dp)
                                            .background(Color.White, CircleShape)
                                    )
                                }
                            }
                        }
                    }
                }

                // Step 3: RAM lock tip
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = CardDark),
                    border = BorderStroke(1.dp, Color(0xFF3F3B35)),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier.size(32.dp).background(Color(0xFF352F24), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, tint = Gold, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                text = t("3. قفل التطبيق في قائمة التطبيقات الحديثة", "3. Lock App in Recent Apps"),
                                color = Gold,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = t(
                                    "اسحب نافذة اوتو رايد للأسفل في قائمة التطبيقات واضغط على أيقونة القفل لمنع إغلاقه عند تنظيف الرام.",
                                    "Swipe down on Auto Ride in Recent Apps and tap the lock icon to keep it in memory."
                                ),
                                color = Muted,
                                fontSize = 11.sp,
                                lineHeight = 15.sp
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onOpenSettings,
                    colors = ButtonDefaults.buttonColors(containerColor = Gold),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Settings, contentDescription = null, tint = Color(0xFF1E1708), modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = t("فتح إعدادات التشغيل الآن", "Open Launch Settings Now"),
                        color = Color(0xFF1E1708),
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }
                Button(
                    onClick = onConfirmConfigured,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = t("تم الضبط (تأكيد التفعيل)", "Confirmed (Mark as Done)"),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(text = t("إغلاق", "Close"), color = Muted, fontSize = 13.sp)
            }
        }
    )
}

@Composable
fun ProtectionIssueDialog(
    issue: ProtectionIssue,
    isArabic: Boolean,
    onDismiss: () -> Unit,
    onFix: () -> Unit
) {
    fun t(ar: String, en: String) = if (isArabic) ar else en

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .border(1.dp, Gold, RoundedCornerShape(20.dp)),
        containerColor = CardDark,
        shape = RoundedCornerShape(20.dp),
        icon = {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .background(Color(0xFF3D1E1E), CircleShape)
                    .border(1.5.dp, Danger, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = Danger,
                    modifier = Modifier.size(28.dp)
                )
            }
        },
        title = {
            Text(
                text = issue.localizedTitle(isArabic),
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = issue.localizedDescription(isArabic),
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    textAlign = if (isArabic) TextAlign.Right else TextAlign.Left
                )

                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E252C)),
                    border = BorderStroke(1.dp, Color(0xFF2E3A45)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = null,
                                tint = Gold,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = t("طريقة الحل السريع:", "Direct Fix:"),
                                color = Gold,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.5.sp
                            )
                        }
                        Text(
                            text = issue.localizedFixHint(isArabic),
                            color = Muted,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            textAlign = if (isArabic) TextAlign.Right else TextAlign.Left,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onFix,
                colors = ButtonDefaults.buttonColors(containerColor = Gold),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = null,
                    tint = Color(0xFF1E1708),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = t("إصلاح الآن", "Fix Now"),
                    color = Color(0xFF1E1708),
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = t("إغلاق", "Dismiss"),
                    color = Muted,
                    fontSize = 13.sp
                )
            }
        }
    )
}

@Composable
fun AutoRideNotificationsScreen(
    isArabic: Boolean,
    notifications: List<NotificationRecord>,
    onBack: () -> Unit,
    onDelete: (String) -> Unit,
    onClearAll: () -> Unit
) {
    fun t(ar: String, en: String) = if (isArabic) ar else en
    val verticalMargin = dimensionResource(R.dimen.screen_vertical_margin)
    val cardSpacing = dimensionResource(R.dimen.card_spacing)
    val dateFormat = remember(isArabic) {
        SimpleDateFormat("dd MMM • hh:mm a", if (isArabic) Locale("ar") else Locale.ENGLISH)
    }

    ResponsiveContent {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = verticalMargin, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(cardSpacing)
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                ScreenHeader(
                    title = t("الإشعارات", "Notifications"),
                    subtitle = if (notifications.isEmpty()) {
                        t("رسائل الإدارة والتنبيهات", "Admin & system alerts")
                    } else {
                        t("${notifications.size} إشعار", "${notifications.size} alerts")
                    },
                    onBack = onBack
                )
                if (notifications.isNotEmpty()) {
                    TextButton(
                        onClick = onClearAll,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .heightIn(min = 48.dp)
                            .testTag("clear_all_notifications_button")
                    ) {
                        Text(
                            text = t("مسح الكل", "Clear All"),
                            color = Danger,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            if (notifications.isEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
                    colors = CardDefaults.cardColors(containerColor = CardDark),
                    border = BorderStroke(1.dp, Color(0xFF28323A)),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .background(CardRaised, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Notifications,
                                contentDescription = null,
                                tint = Gold,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Text(
                            text = t("لا توجد إشعارات", "No Notifications Yet"),
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = t(
                                "ستظهر هنا رسائل الإدارة وتنبيهات انتهاء الاشتراك وحالة الحماية.",
                                "Admin announcements, subscription expiry reminders, and protection alerts will appear here."
                            ),
                            color = Muted,
                            fontSize = 12.5.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    items(notifications, key = { it.id }) { record ->
                        val (badgeLabel, badgeBg, badgeText) = when (record.type) {
                            NotificationType.ADMIN_MESSAGE -> Triple(
                                t("رسالة الإدارة", "Admin"),
                                Gold.copy(alpha = 0.20f),
                                GoldSoft
                            )
                            NotificationType.SUBSCRIPTION -> Triple(
                                t("الاشتراك", "Subscription"),
                                Danger.copy(alpha = 0.20f),
                                Color(0xFFFF8A95)
                            )
                            NotificationType.SYSTEM -> Triple(
                                t("النظام", "System"),
                                Color(0xFF27313A),
                                Muted
                            )
                        }

                        CompositionLocalProvider(
                            LocalLayoutDirection provides
                                if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
                        ) {
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("notification_card_${record.id}"),
                                colors = CardDefaults.cardColors(containerColor = CardDark),
                                border = BorderStroke(
                                    1.dp,
                                    if (!record.isRead || record.type == NotificationType.ADMIN_MESSAGE)
                                        Gold.copy(alpha = 0.45f)
                                    else Color(0xFF28323A)
                                ),
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 6.dp),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = badgeLabel,
                                                color = badgeText,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier
                                                    .background(badgeBg, RoundedCornerShape(8.dp))
                                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                            if (record.timestampMs > 0L) {
                                                Text(
                                                    text = dateFormat.format(Date(record.timestampMs)),
                                                    color = Muted,
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        if (record.title.isNotBlank()) {
                                            Text(
                                                text = record.title,
                                                color = Color.White,
                                                fontSize = 14.5.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        if (record.message.isNotBlank()) {
                                            Text(
                                                text = record.message,
                                                color = Color.White.copy(alpha = 0.85f),
                                                fontSize = 13.sp,
                                                lineHeight = 18.sp
                                            )
                                        }
                                    }

                                    IconButton(
                                        onClick = { onDelete(record.id) },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("delete_notification_${record.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = t("حذف الإشعار", "Delete notification"),
                                            tint = Muted
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}


