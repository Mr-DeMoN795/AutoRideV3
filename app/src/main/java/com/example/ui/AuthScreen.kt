package com.example.ui

import android.app.Activity
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.service.FirebaseManager
import com.example.service.AuthBannerMessage
import com.example.service.DeviceCheck
import com.example.service.DeviceManager
import com.example.service.DeviceSecurity
import com.example.service.DeviceEligibility
import com.example.service.DeviceAssociationOutcome
import com.example.service.EmailValidator
import com.example.service.PhoneHelper
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuthScreen(
    appLanguage: String,
    onLanguageChanged: (String) -> Unit,
    onAuthSuccess: () -> Unit,
    modifier: Modifier = Modifier,
    // The loading page is the main decision point for device state. These
    // parameters carry that resolved result into AuthScreen so it does NOT run
    // a second competing startup/device-check system.
    startupDeviceEligibility: DeviceEligibility? = null,
    startupDeviceCheckUnknown: Boolean = false,
    startupDeviceCheckDone: Boolean = false
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE) }

    // Screen State
    var isSignUpMode by rememberSaveable { mutableStateOf(false) }
    var isLoading by rememberSaveable { mutableStateOf(false) }
    var showCreateAccount by rememberSaveable { mutableStateOf(false) }
    var isDeviceCheckLoading by rememberSaveable { mutableStateOf(!startupDeviceCheckDone) }
    // True when the device-usage probe could not verify ownership (auth/Firestore/
    // network failure). Create Account stays hidden and the failure must NOT be
    // presented as a confirmed "already registered" verdict.
    var deviceCheckUnknown by rememberSaveable { mutableStateOf(startupDeviceCheckUnknown) }
    // The REAL device-eligibility result for account creation. Only a confirmed
    // allowed association sets this to true before the Auth account is created.
    var deviceEligibilityConfirmed by rememberSaveable { mutableStateOf(false) }

    var verificationRetry by remember { mutableStateOf(0) }
    DisposableEffect(Unit) {
        onDispose { DeviceCheck.cancelEligibilityCheck() }
    }
    LaunchedEffect(verificationRetry) {
        // If the loading page already resolved the device state, use it directly
        // as the single source of truth. Only fall back to an independent probe
        // when the loading page could not provide a verdict (defensive net).
        if (verificationRetry == 0 && startupDeviceCheckDone && startupDeviceEligibility != null) {
            val eligibility = startupDeviceEligibility
            showCreateAccount = DeviceSecurity.canOfferAccountCreation(eligibility)
            deviceCheckUnknown = (eligibility == DeviceEligibility.UNKNOWN)
            if (eligibility != DeviceEligibility.CONFIRMED_UNUSED) {
                isSignUpMode = false
            }
            isDeviceCheckLoading = false
            return@LaunchedEffect
        }
        val startTime = System.currentTimeMillis()
        DeviceCheck.checkIfDeviceUsed(context) { eligibility ->
            scope.launch {
                val elapsed = System.currentTimeMillis() - startTime
                if (elapsed < 1200) {
                    delay(1200 - elapsed)
                }
                // FAIL CLOSED: only a positively CONFIRMED_UNUSED device may create
                // an account. CONFIRMED_USED and UNKNOWN (error/offline) both hide
                // "Create Account"; UNKNOWN additionally surfaces the message below.
                showCreateAccount = DeviceSecurity.canOfferAccountCreation(eligibility)
                deviceCheckUnknown = (eligibility == DeviceEligibility.UNKNOWN)
                if (eligibility != DeviceEligibility.CONFIRMED_UNUSED) {
                    isSignUpMode = false
                }
                isDeviceCheckLoading = false
            }
        }
    }

    // Inputs State
    var emailInput by rememberSaveable { mutableStateOf("") }
    var confirmEmailInput by rememberSaveable { mutableStateOf("") }
    var phoneInput by rememberSaveable { mutableStateOf("") }
    var passwordInput by rememberSaveable { mutableStateOf("") }
    var passwordConfirmInput by rememberSaveable { mutableStateOf("") }
    var isPasswordVisible by rememberSaveable { mutableStateOf(false) }
    var selectedCountryCode by rememberSaveable { mutableStateOf("") } // No default - user must pick

    // Reset Password States
    var showResetPasswordDialog by rememberSaveable { mutableStateOf(false) }
    var resetEmailInput by rememberSaveable { mutableStateOf("") }

    // Final email confirmation dialog (reduces accidental mistyped emails since
    // email verification is no longer required).
    var showEmailConfirmationDialog by rememberSaveable { mutableStateOf(false) }
    var pendingEmail by rememberSaveable { mutableStateOf("") }
    var pendingPhone by rememberSaveable { mutableStateOf("") }
    var pendingPassword by rememberSaveable { mutableStateOf("") }

    // Translation helper
    fun t(ar: String, en: String): String = if (appLanguage == "ar") ar else en

    val primaryColor = Color(0xFF8B6E45) // Luxury Gold matching current theme
    val darkCardColor = Color(0xFF141419)
    val inputBgColor = Color(0xFF1B1B22)
    val dividerColor = Color(0xFF2E2E38)

    // Countries with codes
    val countries = listOf(
        Pair("🇸🇦 السعودية", "+966"),
        Pair("🇯🇴 الأردن", "+962")
    )

    // Active full phone number calculation
    val normalizedPhoneNumber = PhoneHelper.normalizeSupportedPhone(phoneInput, selectedCountryCode)

    if (isDeviceCheckLoading) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color(0xFF17191A))
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(32.dp)
            ) {
                // App Logo Accent
                Box(
                    modifier = Modifier
                        .size(90.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Brush.linearGradient(listOf(primaryColor, Color(0xFFFFD54F)))),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = Color.Black,
                        modifier = Modifier.size(45.dp)
                    )
                }

                Spacer(modifier = Modifier.height(24.dp))

                Text(
                    text = t("أوتو رايد", "Auto Ride"),
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = t("تطبيق تاكسي كليكر الذكي لجدولة وتفعيل النقرات", "Smart taxi clicker and scheduler app"),
                    fontSize = 13.sp,
                    color = Color.Gray,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(40.dp))

                CircularProgressIndicator(
                    color = primaryColor,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(36.dp)
                )
            }
        }
    } else {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color(0xFF17191A))
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 480.dp)
        ) {
            // Language Selector Button
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    OutlinedButton(
                        onClick = {
                            val newLang = if (appLanguage == "ar") "en" else "ar"
                            onLanguageChanged(newLang)
                        },
                        border = BorderStroke(1.dp, primaryColor.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(20.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = primaryColor),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Text(
                            text = if (appLanguage == "ar") "EN" else "AR",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // App Logo Accent
            Spacer(modifier = Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .size(80.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Brush.linearGradient(listOf(primaryColor, Color(0xFFFFD54F)))),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    tint = Color.Black,
                    modifier = Modifier.size(40.dp)
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            // App Name / Header text
            Text(
                text = t("أوتو رايد", "Auto Ride"),
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(bottom = 24.dp)
            )

            // UNKNOWN device-eligibility banner: new-account eligibility could not
            // be confirmed. Account creation stays blocked and this is NOT presented
            // as a confirmed "already registered" verdict, nor as a red network/server
            // error — UNKNOWN does not necessarily mean the internet is unavailable.
            // Only a NEUTRAL, informational message is shown (login remains available).
            if (deviceCheckUnknown) {
                Spacer(modifier = Modifier.height(8.dp))
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (AuthBannerMessage.unknownEligibilityIsError()) {
                            Color(0xFF3E2723).copy(alpha = 0.6f)
                        } else {
                            darkCardColor.copy(alpha = 0.9f)
                        }
                    ),
                    border = BorderStroke(
                        1.dp,
                        if (AuthBannerMessage.unknownEligibilityIsError()) {
                            Color(0xFFFF8A80).copy(alpha = 0.5f)
                        } else {
                            primaryColor.copy(alpha = 0.5f)
                        }
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (AuthBannerMessage.unknownEligibilityIsError()) {
                                Icons.Default.Warning
                            } else {
                                Icons.Default.Info
                            },
                            contentDescription = null,
                            tint = if (AuthBannerMessage.unknownEligibilityIsError()) {
                                Color(0xFFFF8A80)
                            } else {
                                primaryColor
                            },
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = AuthBannerMessage.unknownEligibilityMessage(ar = appLanguage == "ar"),
                            color = Color.White,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
            if (deviceCheckUnknown) {
                TextButton(onClick = {
                    showCreateAccount = false
                    isSignUpMode = false
                    isDeviceCheckLoading = true
                    verificationRetry++
                }) {
                    Text(context.getString(R.string.device_verification_retry))
                }
            }

            // Outer card for Login / Register Form
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("auth_card"),
                colors = CardDefaults.cardColors(containerColor = darkCardColor),
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(1.dp, dividerColor)
            ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // TAB SEPARATOR (Login vs Create Account)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF070709), RoundedCornerShape(12.dp))
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (!isSignUpMode) primaryColor else Color.Transparent)
                                .clickable { isSignUpMode = false }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = t("تسجيل الدخول", "Login"),
                                color = if (!isSignUpMode) Color.Black else Color.Gray,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                        }
                        if (showCreateAccount) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isSignUpMode) primaryColor else Color.Transparent)
                                    .clickable { isSignUpMode = true }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = t("إنشاء حساب", "Create Account"),
                                    color = if (isSignUpMode) Color.Black else Color.Gray,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp
                                )
                            }
                        }
                    }

                    if (!showCreateAccount && !deviceCheckUnknown) {
                        val trialDays = prefs.getLong("trial_remaining_days", -1L)
                        if (trialDays >= 0) {
                            Spacer(modifier = Modifier.height(16.dp))
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = if (trialDays > 0) primaryColor.copy(alpha = 0.15f) else Color(0xFFFF8A80).copy(alpha = 0.15f)
                                ),
                                border = BorderStroke(
                                    1.dp,
                                    if (trialDays > 0) primaryColor.copy(alpha = 0.4f) else Color(0xFFFF8A80).copy(alpha = 0.4f)
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (trialDays > 0) Icons.Default.Star else Icons.Default.Warning,
                                        contentDescription = null,
                                        tint = if (trialDays > 0) primaryColor else Color(0xFFFF8A80),
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (trialDays > 0) {
                                            t(
                                                "هذا الجهاز مسجل مسبقاً. الأيام المتبقية للتجربة المجانية: $trialDays يوم.",
                                                "This device is already registered. Remaining trial days: $trialDays."
                                            )
                                        } else {
                                            t(
                                                "انتهت الفترة التجريبية المجانية (3 أيام) لهذا الجهاز. يرجى تسجيل الدخول والاشتراك للمتابعة.",
                                                "The 3-day free trial has expired for this device. Please sign in to subscribe and continue."
                                            )
                                        },
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))

                    // EMAIL INPUT
                    Text(
                        text = t("البريد الإلكتروني", "Email Address"),
                        color = Color.LightGray,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Start
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = emailInput,
                        onValueChange = { emailInput = com.example.service.EmailValidator.sanitizeEmail(it) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("email_input"),
                        shape = RoundedCornerShape(12.dp),
                        placeholder = { Text(t("مثال: user@example.com", "Ex: user@example.com"), color = Color.DarkGray) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Email,
                                contentDescription = null,
                                tint = Color.Gray
                            )
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = primaryColor,
                            unfocusedBorderColor = dividerColor,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedContainerColor = inputBgColor,
                            unfocusedContainerColor = inputBgColor
                        )
                    )

                    // CONFIRM EMAIL INPUT (Only for Create Account mode)
                    if (isSignUpMode) {
                        Spacer(modifier = Modifier.height(18.dp))

                        Text(
                            text = t("تأكيد البريد الإلكتروني", "Confirm Email Address"),
                            color = Color.LightGray,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Start
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        OutlinedTextField(
                            value = confirmEmailInput,
                            onValueChange = { confirmEmailInput = EmailValidator.sanitizeEmail(it) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("confirm_email_input"),
                            shape = RoundedCornerShape(12.dp),
                            placeholder = { Text(t("أعد إدخال البريد الإلكتروني", "Re-enter Email"), color = Color.DarkGray) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Email,
                                    contentDescription = null,
                                    tint = Color.Gray
                                )
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = primaryColor,
                                unfocusedBorderColor = dividerColor,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedContainerColor = inputBgColor,
                                unfocusedContainerColor = inputBgColor
                            )
                        )
                    }

                    // PHONE NUMBER INPUT (Only for Create Account mode)
                    if (isSignUpMode) {
                        Spacer(modifier = Modifier.height(18.dp))

                        Text(
                            text = t("اختر الدولة ورقم الهاتف", "Select Country & Phone Number"),
                            color = Color.LightGray,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Start
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        // Country selection buttons
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // Jordan Button
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selectedCountryCode == "+962") primaryColor else inputBgColor)
                                    .border(
                                        1.dp,
                                        if (selectedCountryCode == "+962") primaryColor else dividerColor,
                                        RoundedCornerShape(12.dp)
                                    )
                                    .clickable { selectedCountryCode = "+962" },
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = "🇯🇴",
                                        fontSize = 18.sp
                                    )
                                    Text(
                                        text = t("الأردن", "Jordan"),
                                        color = if (selectedCountryCode == "+962") Color.Black else Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            // Saudi Arabia Button
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selectedCountryCode == "+966") primaryColor else inputBgColor)
                                    .border(
                                        1.dp,
                                        if (selectedCountryCode == "+966") primaryColor else dividerColor,
                                        RoundedCornerShape(12.dp)
                                    )
                                    .clickable { selectedCountryCode = "+966" },
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = "🇸🇦",
                                        fontSize = 18.sp
                                    )
                                    Text(
                                        text = t("السعودية", "Saudi"),
                                        color = if (selectedCountryCode == "+966") Color.Black else Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // Phone input field (only visible after country is selected)
                        if (selectedCountryCode.isNotEmpty()) {
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                OutlinedTextField(
                                    value = phoneInput,
                                    onValueChange = {
                                        if (it.all { char -> char.isDigit() }) {
                                            phoneInput = it
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("phone_input"),
                                    shape = RoundedCornerShape(12.dp),
                                    placeholder = { Text(t("مثال: 501234567", "Ex: 501234567"), color = Color.DarkGray) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                    prefix = {
                                        Text(
                                            text = "$selectedCountryCode ",
                                            color = primaryColor,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Phone,
                                            contentDescription = null,
                                            tint = Color.Gray
                                        )
                                    },
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = primaryColor,
                                        unfocusedBorderColor = dividerColor,
                                        focusedTextColor = Color.White,
                                        unfocusedTextColor = Color.White,
                                        focusedContainerColor = inputBgColor,
                                        unfocusedContainerColor = inputBgColor
                                    )
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    // PASSWORD INPUT
                    Text(
                        text = t("كلمة المرور", "Password"),
                        color = Color.LightGray,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Start
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("password_input"),
                        shape = RoundedCornerShape(12.dp),
                        placeholder = { Text(t("أدخل كلمة المرور", "Enter Password"), color = Color.DarkGray) },
                        singleLine = true,
                        visualTransformation = if (isPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = Color.Gray
                            )
                        },
                        trailingIcon = {
                            IconButton(onClick = { isPasswordVisible = !isPasswordVisible }) {
                                Icon(
                                    imageVector = if (isPasswordVisible) Icons.Default.CheckCircle else Icons.Default.Star,
                                    contentDescription = t("إظهار كلمة المرور", "Show password"),
                                    tint = Color.Gray
                                )
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = primaryColor,
                            unfocusedBorderColor = dividerColor,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedContainerColor = inputBgColor,
                            unfocusedContainerColor = inputBgColor
                        )
                    )

                    if (!isSignUpMode) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(
                                onClick = {
                                    resetEmailInput = emailInput.trim()
                                    showResetPasswordDialog = true
                                },
                                contentPadding = PaddingValues(0.dp)
                            ) {
                                Text(
                                    text = t("نسيت كلمة المرور؟", "Forgot Password?"),
                                    color = primaryColor,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    // Password confirmation field in Signup mode
                    if (isSignUpMode) {
                        Spacer(modifier = Modifier.height(18.dp))

                        Text(
                            text = t("تأكيد كلمة المرور", "Confirm Password"),
                            color = Color.LightGray,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Start
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        OutlinedTextField(
                            value = passwordConfirmInput,
                            onValueChange = { passwordConfirmInput = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("confirm_password_input"),
                            shape = RoundedCornerShape(12.dp),
                            placeholder = { Text(t("أعد إدخال كلمة المرور", "Re-enter Password"), color = Color.DarkGray) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = Color.Gray
                                )
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = primaryColor,
                                unfocusedBorderColor = dividerColor,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedContainerColor = inputBgColor,
                                unfocusedContainerColor = inputBgColor
                            )
                        )

                        Spacer(modifier = Modifier.height(16.dp))
                        Card(
                            colors = CardDefaults.cardColors(containerColor = primaryColor.copy(alpha = 0.15f)),
                            border = BorderStroke(1.dp, primaryColor.copy(alpha = 0.4f)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Star,
                                    contentDescription = null,
                                    tint = primaryColor,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = t(
                                        "هدية تسجيل جديدة: احصل على تجربة مجانية كاملة الميزات.",
                                        "New Registration Offer: Get an fully featured free trial"
                                    ),
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(30.dp))

                    // SUBMIT ACTION BUTTON
                    Button(
                        onClick = {
                            if (emailInput.isBlank() || passwordInput.isBlank()) {
                                Toast.makeText(context, t("يرجى ملء جميع الحقول المطلوبة", "Please fill in all fields"), Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            if (isSignUpMode && selectedCountryCode.isEmpty()) {
                                Toast.makeText(context, t("يرجى اختيار الدولة (الأردن أو السعودية)", "Please select a country (Jordan or Saudi Arabia)"), Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            if (isSignUpMode && phoneInput.isBlank()) {
                                Toast.makeText(context, t("يرجى إدخال رقم الهاتف", "Please enter phone number"), Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            if (isSignUpMode && normalizedPhoneNumber == null) {
                                Toast.makeText(context, context.getString(R.string.invalid_phone_number), Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            if (isSignUpMode && passwordInput != passwordConfirmInput) {
                                Toast.makeText(context, t("كلمات المرور غير متطابقة", "Passwords do not match"), Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            if (passwordInput.length < 6) {
                                Toast.makeText(context, t("يجب أن تكون كلمة المرور 6 خانات على الأقل", "Password must be at least 6 characters"), Toast.LENGTH_SHORT).show()
                                return@Button
                            }

                            isLoading = true
                            if (isSignUpMode) {
                                val validatedPhone = normalizedPhoneNumber ?: return@Button
                                // Normalize emails for the confirmation comparison (case-insensitive, trimmed).
                                val enteredEmail = EmailValidator.sanitizeEmail(emailInput)
                                val enteredConfirm = EmailValidator.sanitizeEmail(confirmEmailInput)
                                if (enteredConfirm.isEmpty()) {
                                    isLoading = false
                                    Toast.makeText(context, t("يرجى تأكيد البريد الإلكتروني", "Please confirm your email address"), Toast.LENGTH_SHORT).show()
                                    return@Button
                                }
                                if (!enteredEmail.equals(enteredConfirm, ignoreCase = true)) {
                                    isLoading = false
                                    Toast.makeText(context, t("البريد الإلكتروني وتأكيده غير متطابقين", "The email and confirmation email do not match"), Toast.LENGTH_LONG).show()
                                    return@Button
                                }
                                scope.launch {
                                    val emailValidation = EmailValidator.validateEmail(enteredEmail)
                                    if (!emailValidation.isValid) {
                                        isLoading = false
                                        Toast.makeText(context, emailValidation.errorMessage, Toast.LENGTH_LONG).show()
                                        return@launch
                                    }

                                    // Device must be eligible for its one-time account before creation.
                                    // Only a confirmed ALLOWED association may proceed to account
                                    // creation. BLOCKED_USED (bound to another account) and
                                    // BLOCKED_UNKNOWN (unverifiable) both stop signup.
                                    DeviceManager.checkDeviceAssociation(context, enteredEmail) { outcome, existingEmail ->
                                        when (outcome) {
                                            DeviceAssociationOutcome.ALLOWED -> {
                                                isLoading = false
                                                deviceEligibilityConfirmed = true
                                                // Show the final email confirmation dialog before creating anything.
                                                pendingEmail = enteredEmail
                                                pendingPhone = validatedPhone
                                                pendingPassword = passwordInput
                                                showEmailConfirmationDialog = true
                                            }
                                            DeviceAssociationOutcome.BLOCKED_USED -> {
                                                isLoading = false
                                                deviceEligibilityConfirmed = false
                                                val errMsg = if (existingEmail.isNullOrBlank()) {
                                                    t(
                                                        "عذراً، يُسمح بحساب واحد فقط لكل جهاز! هذا الجهاز مسجل بالفعل.",
                                                        "This device is already registered to an account. Only one account is allowed per device."
                                                    )
                                                } else {
                                                    t(
                                                        "عذراً، يُسمح بحساب واحد فقط لكل جهاز! هذا الجهاز مسجل بالفعل بالحساب: $existingEmail",
                                                        "This device is already linked to: $existingEmail"
                                                    )
                                                }
                                                Toast.makeText(context, errMsg, Toast.LENGTH_LONG).show()
                                            }
                                            DeviceAssociationOutcome.BLOCKED_UNKNOWN -> {
                                                isLoading = false
                                                deviceEligibilityConfirmed = false
                                                // UNKNOWN still blocks account creation, but it must NOT
                                                // look like a confirmed "already registered" verdict.
                                                Toast.makeText(
                                                    context,
                                                    t(
                                                        "تعذر التحقق من هذا الجهاز الآن. تحقق من اتصالك بالإنترنت وحاول مرة أخرى.",
                                                        "Unable to verify this device right now. Check your internet connection and try again."
                                                    ),
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        }
                                    }
                                }
                            } else {
                                // LOGIN path (not account creation).
                                //
                                // Pre-login we do NOT compare the temporary anonymous
                                // UID against registered_devices/{deviceId}.associated_uid:
                                // the anonymous UID is NOT the identity of the account the
                                // user intends to log into. A REGISTERED device must be
                                // allowed to proceed to LOGIN so the real owner can get in.
                                //
                                // The REAL ownership validation happens POST-login inside
                                // loginWithEmailAndPassword(): the freshly-authenticated
                                // UID is compared against the authoritative binding and a
                                // mismatched account is blocked + signed out before it can
                                // reach the Dashboard.
                                FirebaseManager.loginWithEmailAndPassword(
                                    context = context,
                                    email = emailInput.trim(),
                                    password = passwordInput,
                                    onSuccess = {
                                        isLoading = false
                                        Toast.makeText(context, t("تم تسجيل الدخول بنجاح", "Logged in successfully"), Toast.LENGTH_SHORT).show()
                                        onAuthSuccess()
                                    },
                                    onFailure = { error ->
                                        isLoading = false
                                        if (error == "APPROVAL_DISABLED" || error.startsWith("APPROVAL_DISABLED")) {
                                            Toast.makeText(
                                                context,
                                                t("تم تعطيل حسابك.", "Your account has been disabled."),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        } else if (error == "DEVICE_OWNERSHIP_MISMATCH" || error.startsWith("DEVICE_OWNERSHIP_MISMATCH")) {
                                            // A different account authenticated on this
                                            // registered device. Blocked + signed out.
                                            Toast.makeText(
                                                context,
                                                t(
                                                    "هذا الحساب ليس مالك هذا الجهاز. تم تسجيل خروجك.",
                                                    "This account is not the owner of this device. You have been signed out."
                                                ),
                                                Toast.LENGTH_LONG
                                            ).show()
                                        } else if (error == "DEVICE_OWNERSHIP_UNVERIFIED" || error.startsWith("DEVICE_OWNERSHIP_UNVERIFIED")) {
                                            // Ownership could NOT be verified (read failure / timeout /
                                            // offline). Fail closed, but do NOT claim a confirmed
                                            // "different account" — the real cause is connectivity.
                                            Toast.makeText(
                                                context,
                                                t(
                                                    "تعذر التحقق من ملكية هذا الجهاز الآن. تحقق من اتصالك بالإنترنت وحاول مرة أخرى.",
                                                    "Unable to verify this device's ownership right now. Check your internet connection and try again."
                                                ),
                                                Toast.LENGTH_LONG
                                            ).show()
                                        } else if (error == "AUTH_STATE_LOST" || error.startsWith("AUTH_STATE_LOST")) {
                                            Toast.makeText(
                                                context,
                                                t(
                                                    "تعذر تأكيد جلسة تسجيل الدخول. يرجى المحاولة مرة أخرى.",
                                                    "Could not confirm the sign-in session. Please try again."
                                                ),
                                                Toast.LENGTH_LONG
                                            ).show()
                                        } else {
                                            Toast.makeText(context, error, Toast.LENGTH_LONG).show()
                                        }
                                    }
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("auth_submit_btn"),
                        colors = ButtonDefaults.buttonColors(containerColor = primaryColor),
                        shape = RoundedCornerShape(12.dp),
                        enabled = !isLoading
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(color = Color.Black, modifier = Modifier.size(24.dp))
                        } else {
                            Text(
                                text = if (isSignUpMode) t("إنشاء حساب جديد", "Register Account") else t("تسجيل الدخول", "Sign In"),
                                color = Color.Black,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

        Spacer(modifier = Modifier.height(24.dp))

        Spacer(modifier = Modifier.height(40.dp))
        }
    }
    }
    }

    if (showResetPasswordDialog) {
        AlertDialog(
            onDismissRequest = { showResetPasswordDialog = false },
            title = {
                Text(
                    text = t("إعادة تعيين كلمة المرور", "Reset Password"),
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = t(
                            "أدخل بريدك الإلكتروني المسجل وسنقوم بإرسال رابط لتغيير كلمة المرور الخاصة بك.",
                            "Enter your registered email and we will send you a password reset link."
                        ),
                        color = Color.LightGray,
                        fontSize = 14.sp
                    )
                    OutlinedTextField(
                        value = resetEmailInput,
                        onValueChange = { resetEmailInput = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("reset_email_input"),
                        shape = RoundedCornerShape(12.dp),
                        placeholder = { Text(t("user@example.com", "user@example.com"), color = Color.DarkGray) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = primaryColor,
                            unfocusedBorderColor = dividerColor,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedContainerColor = inputBgColor,
                            unfocusedContainerColor = inputBgColor
                        )
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (resetEmailInput.isBlank()) {
                            Toast.makeText(context, t("يرجى إدخال البريد الإلكتروني", "Please enter your email"), Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        FirebaseManager.sendPasswordResetEmail(
                            email = resetEmailInput.trim(),
                            appLang = appLanguage,
                            onSuccess = {
                                Toast.makeText(
                                    context,
                                    t(
                                        "إذا كان هناك حساب مرتبط بهذا البريد الإلكتروني، فقد تم إرسال رابط إعادة تعيين كلمة المرور.",
                                        "If an account exists for this email, a password reset email has been sent."
                                    ),
                                    Toast.LENGTH_LONG
                                ).show()
                                showResetPasswordDialog = false
                            },
                            onFailure = { error ->
                                if (error == "network_error") {
                                    Toast.makeText(
                                        context,
                                        t("حدثت مشكلة في الشبكة. يرجى المحاولة مرة أخرى.", "There was a network problem. Please try again."),
                                        Toast.LENGTH_LONG
                                    ).show()
                                } else {
                                    Toast.makeText(context, error, Toast.LENGTH_LONG).show()
                                }
                            }
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = primaryColor),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(t("إرسال", "Send"), color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showResetPasswordDialog = false }
                ) {
                    Text(t("إلغاء", "Cancel"), color = Color.Gray)
                }
            },
            containerColor = darkCardColor,
            shape = RoundedCornerShape(16.dp)
        )
    }

    if (showEmailConfirmationDialog) {
        AlertDialog(
            onDismissRequest = { showEmailConfirmationDialog = false },
            title = {
                Text(
                    text = t("تأكيد البريد الإلكتروني", "Confirm Email"),
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = pendingEmail,
                        style = androidx.compose.ui.text.TextStyle(
                            textDirection = androidx.compose.ui.text.style.TextDirection.Ltr
                        ),
                        color = primaryColor,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = t(
                            "سيُستخدم هذا البريد الإلكتروني لاستعادة كلمة المرور. تأكد من صحته.",
                            "This email will be used for password recovery. Make sure it is correct."
                        ),
                        color = Color.LightGray,
                        fontSize = 14.sp
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = !isLoading,
                    onClick = {
                        // Create Account: continue to Firebase Auth account creation.
                        if (isLoading) return@Button
                        isLoading = true
                        showEmailConfirmationDialog = false
                        FirebaseManager.createAccountWithEmailPhoneAndPassword(
                            context = context,
                            email = pendingEmail,
                            phone = pendingPhone,
                            password = pendingPassword,
                            // The REAL device-eligibility result is authoritative, never a
                            // hardcoded true: the Auth account is only created after the
                            // device association check confirmed account creation is allowed.
                            isDeviceEligible = deviceEligibilityConfirmed,
                            onSuccess = {
                                isLoading = false
                                Toast.makeText(
                                    context,
                                    t("تم إنشاء الحساب بنجاح", "Account created successfully"),
                                    Toast.LENGTH_SHORT
                                ).show()
                                onAuthSuccess()
                            },
                            onFailure = { error ->
                                isLoading = false
                                Toast.makeText(context, error, Toast.LENGTH_LONG).show()
                                showEmailConfirmationDialog = false
                            }
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = primaryColor),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(t("إنشاء الحساب", "Create Account"), color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        // Edit: close dialog, return to the form, do NOT create anything.
                        showEmailConfirmationDialog = false
                        pendingEmail = ""
                        pendingPhone = ""
                        pendingPassword = ""
                        deviceEligibilityConfirmed = false
                    }
                ) {
                    Text(t("تعديل", "Edit"), color = Color.Gray)
                }
            },
            containerColor = darkCardColor,
            shape = RoundedCornerShape(16.dp)
        )
    }
}
