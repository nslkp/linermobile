package com.tryliner.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tryliner.mobile.LinerAppController
import com.tryliner.mobile.PendingOAuthState
import com.tryliner.mobile.ui.components.*
import com.tryliner.mobile.ui.icons.LinerBrandLogo
import com.tryliner.mobile.ui.icons.LinerIcon
import com.tryliner.mobile.ui.icons.LinerVectorIcon
import com.tryliner.mobile.ui.shaders.DitheredLoginBackdrop
import com.tryliner.mobile.ui.theme.LinerRadii
import com.tryliner.mobile.ui.theme.LinerTheme
import kotlinx.coroutines.delay

private enum class AuthMode { LOGIN, REGISTER, FORGOT }

@Composable
fun LoginScreen(
    controller: LinerAppController,
    onOpenUrl: (String) -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography

    var mode by remember { mutableStateOf(AuthMode.LOGIN) }
    var registerStep by remember { mutableIntStateOf(1) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var resetSentMinutes by remember { mutableStateOf<Int?>(null) }
    var usernameAvailable by remember { mutableStateOf<Boolean?>(null) }
    val pendingOAuth by controller.pendingOAuth.collectAsState()

    // Live debounced username availability check (matches `useUsernameAvailability.ts`)
    LaunchedEffect(username, mode, registerStep) {
        if (mode != AuthMode.REGISTER || registerStep != 2) {
            usernameAvailable = null
            return@LaunchedEffect
        }
        val clean = username.trim().lowercase()
        if (!Regex("^[a-z0-9_]{3,30}$").matches(clean)) {
            usernameAvailable = null
            return@LaunchedEffect
        }
        delay(350L)
        usernameAvailable = controller.checkUsernameAvailable(clean)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        DitheredLoginBackdrop()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Spacer(Modifier.height(12.dp))
            LinerBrandLogo(tint = Color(0xFFDCF4CA), width = 46.dp)
            Spacer(Modifier.height(14.dp))
            BasicText(
                text = "Liner",
                style = typo.heading.copy(color = Color.White, fontSize = 26.sp),
            )
            Spacer(Modifier.height(4.dp))
            BasicText(
                text = when (mode) {
                    AuthMode.LOGIN -> "Sign in to continue listening"
                    AuthMode.REGISTER -> if (registerStep == 1) "Create your Liner account" else "Pick your profile handle"
                    AuthMode.FORGOT -> "Reset your password"
                },
                style = typo.body.copy(color = Color.White.copy(alpha = 0.68f)),
            )

            Spacer(Modifier.height(26.dp))

            // Main frosted auth card
            Column(
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(LinerRadii.Panel))
                    .background(Color(0xE6141418))
                    .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(LinerRadii.Panel))
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (mode != AuthMode.FORGOT) {
                    LinerPillTabs(
                        items = listOf(AuthMode.LOGIN, AuthMode.REGISTER),
                        selected = mode,
                        labelOf = { if (it == AuthMode.LOGIN) "Sign In" else "Sign Up" },
                        onSelect = {
                            mode = it
                            registerStep = 1
                            errorMsg = null
                        },
                    )
                }

                if (mode == AuthMode.LOGIN || (mode == AuthMode.REGISTER && registerStep == 1) || mode == AuthMode.FORGOT) {
                    LinerTextInput(
                        value = email,
                        onValueChange = { email = it; errorMsg = null },
                        placeholder = "Email address",
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    )
                }

                if (mode == AuthMode.LOGIN || (mode == AuthMode.REGISTER && registerStep == 1)) {
                    LinerTextInput(
                        value = password,
                        onValueChange = { password = it; errorMsg = null },
                        placeholder = "Password",
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailing = {
                            LinerIconButton(
                                icon = if (showPassword) LinerIcon.EYE_OFF else LinerIcon.EYE,
                                onClick = { showPassword = !showPassword },
                                size = 28.dp,
                                iconSize = 16.dp,
                            )
                        },
                    )
                }

                if (mode == AuthMode.REGISTER && registerStep == 1) {
                    LinerTextInput(
                        value = confirmPassword,
                        onValueChange = { confirmPassword = it; errorMsg = null },
                        placeholder = "Confirm password",
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                }

                if (mode == AuthMode.REGISTER && registerStep == 2) {
                    LinerTextInput(
                        value = username,
                        onValueChange = { username = it.lowercase().filter { ch -> ch in 'a'..'z' || ch in '0'..'9' || ch == '_' }; errorMsg = null },
                        placeholder = "Username (e.g. alex_music)",
                        isError = usernameAvailable == false,
                    )
                    if (usernameAvailable != null) {
                        BasicText(
                            text = if (usernameAvailable == true) "@$username is available" else "@$username is already taken",
                            style = typo.caption.copy(
                                color = if (usernameAvailable == true) Color(0xFFDCF4CA) else colors.accentPrimary,
                            ),
                        )
                    }
                    LinerTextInput(
                        value = displayName,
                        onValueChange = { displayName = it; errorMsg = null },
                        placeholder = "Display name",
                    )
                }

                if (errorMsg != null) {
                    BasicText(
                        text = errorMsg!!,
                        style = typo.caption.copy(color = colors.accentPrimary, fontWeight = FontWeight.Medium),
                    )
                }

                if (resetSentMinutes != null && mode == AuthMode.FORGOT) {
                    BasicText(
                        text = "Recovery link sent! Check your inbox (valid for $resetSentMinutes min).",
                        style = typo.body.copy(color = Color(0xFFDCF4CA)),
                    )
                }

                Spacer(Modifier.height(4.dp))

                LinerButton(
                    onClick = {
                        when (mode) {
                            AuthMode.LOGIN -> {
                                if (!email.contains("@") || password.isBlank()) {
                                    errorMsg = "Enter a valid email and password."
                                    return@LinerButton
                                }
                                submitting = true
                                errorMsg = null
                                controller.login(email.trim(), password) { err ->
                                    submitting = false
                                    errorMsg = err
                                }
                            }
                            AuthMode.REGISTER -> {
                                if (registerStep == 1) {
                                    val normEmail = email.trim().lowercase()
                                    if (!normEmail.contains("@")) {
                                        errorMsg = "Please enter a valid email address."
                                        return@LinerButton
                                    }
                                    if (password.length < 8) {
                                        errorMsg = "Password must be at least 8 characters."
                                        return@LinerButton
                                    }
                                    if (password != confirmPassword) {
                                        errorMsg = "Passwords do not match."
                                        return@LinerButton
                                    }
                                    val prefix = normEmail.substringBefore('@')
                                    if (username.isBlank()) {
                                        username = prefix.filter { it in 'a'..'z' || it in '0'..'9' || it == '_' }.take(24)
                                    }
                                    if (displayName.isBlank()) displayName = prefix
                                    registerStep = 2
                                } else {
                                    if (!Regex("^[a-z0-9_]{3,30}$").matches(username)) {
                                        errorMsg = "Username must be 3-30 lowercase letters, numbers, or underscores."
                                        return@LinerButton
                                    }
                                    if (displayName.isBlank()) {
                                        errorMsg = "Display name is required."
                                        return@LinerButton
                                    }
                                    submitting = true
                                    errorMsg = null
                                    controller.register(email.trim(), password, username, displayName) { err ->
                                        submitting = false
                                        errorMsg = err
                                    }
                                }
                            }
                            AuthMode.FORGOT -> {
                                if (!email.contains("@")) {
                                    errorMsg = "Enter your account email."
                                    return@LinerButton
                                }
                                submitting = true
                                errorMsg = null
                                controller.requestPasswordReset(email.trim()) { mins, err ->
                                    submitting = false
                                    resetSentMinutes = mins
                                    errorMsg = err
                                }
                            }
                        }
                    },
                    enabled = !submitting,
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                ) {
                    BasicText(
                        text = when {
                            submitting -> "Verifying security check..."
                            mode == AuthMode.LOGIN -> "Sign In"
                            mode == AuthMode.REGISTER && registerStep == 1 -> "Continue"
                            mode == AuthMode.REGISTER -> "Create Account"
                            else -> "Send Recovery Link"
                        },
                        style = typo.title.copy(color = colors.btnPrimaryText),
                    )
                }

                if (mode == AuthMode.LOGIN) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        BasicText(
                            text = "Forgot password?",
                            style = typo.caption.copy(color = Color.White.copy(alpha = 0.65f)),
                            modifier = Modifier.clickable {
                                mode = AuthMode.FORGOT
                                errorMsg = null
                                resetSentMinutes = null
                            },
                        )
                    }
                } else if (mode == AuthMode.FORGOT || (mode == AuthMode.REGISTER && registerStep == 2)) {
                    BasicText(
                        text = "← Back",
                        style = typo.caption.copy(color = Color.White.copy(alpha = 0.7f)),
                        modifier = Modifier.clickable {
                            if (mode == AuthMode.REGISTER && registerStep == 2) registerStep = 1
                            else mode = AuthMode.LOGIN
                            errorMsg = null
                        },
                    )
                }

                if (mode != AuthMode.FORGOT) {
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        LinerButton(
                            onClick = { controller.startOAuthSignIn("discord", onOpenUrl) },
                            variant = LinerButtonVariant.SECONDARY,
                            enabled = pendingOAuth == null,
                            modifier = Modifier.weight(1f).height(42.dp),
                        ) {
                            BasicText("Discord", style = typo.label.copy(color = Color.White))
                        }
                        LinerButton(
                            onClick = { controller.startOAuthSignIn("google", onOpenUrl) },
                            variant = LinerButtonVariant.SECONDARY,
                            enabled = pendingOAuth == null,
                            modifier = Modifier.weight(1f).height(42.dp),
                        ) {
                            BasicText("Google", style = typo.label.copy(color = Color.White))
                        }
                    }

                    (pendingOAuth as? PendingOAuthState.Waiting)?.let { waiting ->
                        val providerLabel = waiting.provider.replaceFirstChar { it.uppercase() }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(LinerRadii.Control))
                                .background(Color.White.copy(alpha = 0.06f))
                                .border(0.75.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(LinerRadii.Control))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            BasicText(
                                text = "Waiting for $providerLabel sign-in...",
                                style = typo.caption.copy(color = Color(0xFFDCF4CA)),
                                modifier = Modifier.weight(1f),
                            )
                            BasicText(
                                text = "Cancel",
                                style = typo.caption.copy(color = Color.White.copy(alpha = 0.72f), fontWeight = FontWeight.SemiBold),
                                modifier = Modifier.clickable { controller.cancelOAuthSignIn() },
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            // Guest / local & catalog browsing option so user can also explore YouTube Music / SoundCloud / Local files right away
            LinerButton(
                onClick = { controller.continueAsGuest() },
                variant = LinerButtonVariant.GHOST,
            ) {
                BasicText(
                    text = "Continue without account (Catalog & Local Files)",
                    style = typo.caption.copy(color = Color.White.copy(alpha = 0.62f)),
                )
            }
        }

        when (val oauth = pendingOAuth) {
            is PendingOAuthState.LinkRequired -> {
                OAuthLinkAccountDialog(
                    state = oauth,
                    onConnect = { pw, takeOver, onErr ->
                        controller.connectOAuthAccount(password = pw, takeOver = takeOver, onError = onErr)
                    },
                    onDismiss = { controller.cancelOAuthSignIn() },
                )
            }
            is PendingOAuthState.EmailRequired -> {
                OAuthEmailSignUpDialog(
                    state = oauth,
                    onSubmit = { submittedEmail, onErr ->
                        controller.finishOAuthSignUp(email = submittedEmail, onError = onErr)
                    },
                    onDismiss = { controller.cancelOAuthSignIn() },
                )
            }
            else -> Unit
        }
    }
}

@Composable
private fun OAuthLinkAccountDialog(
    state: PendingOAuthState.LinkRequired,
    onConnect: (password: String?, takeOver: Boolean, onError: (String?) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val providerLabel = state.provider.replaceFirstChar { it.uppercase() }
    val stuck = !state.hasPassword && !state.canTakeOver

    var takeoverStep by remember(state.attemptId, state.hasPassword) { mutableStateOf(!state.hasPassword) }
    var password by remember(state.attemptId) { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val title = if (takeoverStep && !stuck) "Replace sign-in method" else "Link $providerLabel account"
    val description = when {
        stuck -> "An account with ${state.email} already exists. Sign in with its existing method first, then link $providerLabel in Settings."
        takeoverStep -> "Replace the existing sign-in method on ${state.email} and continue with $providerLabel."
        else -> "An account with ${state.email} already exists. Enter your Liner password to link $providerLabel."
    }

    LinerDialog(
        onDismiss = { if (!busy) onDismiss() },
        title = title,
    ) {
        BasicText(
            text = description,
            style = typo.body.copy(color = colors.textSecondary),
        )
        Spacer(Modifier.height(14.dp))

        if (!takeoverStep && !stuck) {
            LinerTextInput(
                value = password,
                onValueChange = { password = it; errorMsg = null },
                placeholder = "Current Liner password",
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                isError = errorMsg != null,
                trailing = {
                    LinerIconButton(
                        icon = if (showPassword) LinerIcon.EYE_OFF else LinerIcon.EYE,
                        onClick = { showPassword = !showPassword },
                        size = 28.dp,
                        iconSize = 16.dp,
                    )
                },
            )
        }

        if (errorMsg != null) {
            Spacer(Modifier.height(8.dp))
            BasicText(
                text = errorMsg!!,
                style = typo.caption.copy(color = colors.accentPrimary, fontWeight = FontWeight.Medium),
            )
        }

        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            LinerButton(
                onClick = {
                    if (takeoverStep && state.hasPassword) {
                        takeoverStep = false
                        errorMsg = null
                    } else {
                        onDismiss()
                    }
                },
                variant = LinerButtonVariant.SECONDARY,
                enabled = !busy,
                modifier = Modifier.weight(1f),
            ) {
                BasicText(
                    if (takeoverStep && state.hasPassword) "Back" else "Cancel",
                    style = typo.label.copy(color = colors.textPrimary),
                )
            }
            if (!stuck) {
                LinerButton(
                    onClick = {
                        if (takeoverStep) {
                            busy = true
                            errorMsg = null
                            onConnect(null, true) { err ->
                                busy = false
                                errorMsg = err
                            }
                        } else {
                            if (password.isBlank()) {
                                errorMsg = "Enter your Liner password."
                                return@LinerButton
                            }
                            busy = true
                            errorMsg = null
                            onConnect(password, false) { err ->
                                busy = false
                                errorMsg = err
                            }
                        }
                    },
                    variant = if (takeoverStep) LinerButtonVariant.DANGER else LinerButtonVariant.PRIMARY,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) {
                    BasicText(
                        text = when {
                            busy -> "Connecting..."
                            takeoverStep -> "Take Over"
                            else -> "Link $providerLabel"
                        },
                        style = typo.label.copy(
                            color = if (takeoverStep) colors.accentPrimary else colors.btnPrimaryText,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    )
                }
            }
        }

        if (!takeoverStep && !stuck && state.canTakeOver) {
            Spacer(Modifier.height(12.dp))
            BasicText(
                text = "Forgot password? Take over with $providerLabel",
                style = typo.caption.copy(color = colors.textSecondary, fontWeight = FontWeight.Medium),
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .clickable(enabled = !busy) {
                        takeoverStep = true
                        errorMsg = null
                    },
            )
        }
    }
}

@Composable
private fun OAuthEmailSignUpDialog(
    state: PendingOAuthState.EmailRequired,
    onSubmit: (email: String, onError: (String?) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LinerTheme.colors
    val typo = LinerTheme.typography
    val providerLabel = state.provider.replaceFirstChar { it.uppercase() }
    val emailRegex = remember { Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$") }

    var email by remember(state.attemptId) { mutableStateOf(state.emailHint.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LinerDialog(
        onDismiss = { if (!busy) onDismiss() },
        title = "Complete sign up",
    ) {
        BasicText(
            text = "Enter an email address for your new Liner account linked with $providerLabel.",
            style = typo.body.copy(color = colors.textSecondary),
        )
        Spacer(Modifier.height(14.dp))
        LinerTextInput(
            value = email,
            onValueChange = { email = it; errorMsg = null },
            placeholder = "name@example.com",
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            isError = errorMsg != null,
        )
        if (errorMsg != null) {
            Spacer(Modifier.height(8.dp))
            BasicText(
                text = errorMsg!!,
                style = typo.caption.copy(color = colors.accentPrimary, fontWeight = FontWeight.Medium),
            )
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            LinerButton(
                onClick = onDismiss,
                variant = LinerButtonVariant.SECONDARY,
                enabled = !busy,
                modifier = Modifier.weight(1f),
            ) {
                BasicText("Cancel", style = typo.label.copy(color = colors.textPrimary))
            }
            LinerButton(
                onClick = {
                    val trimmed = email.trim()
                    if (!emailRegex.matches(trimmed)) {
                        errorMsg = "Enter a valid email address."
                        return@LinerButton
                    }
                    busy = true
                    errorMsg = null
                    onSubmit(trimmed) { err ->
                        busy = false
                        errorMsg = err
                    }
                },
                enabled = !busy,
                modifier = Modifier.weight(1f),
            ) {
                BasicText(
                    if (busy) "Creating..." else "Continue",
                    style = typo.label.copy(color = colors.btnPrimaryText, fontWeight = FontWeight.SemiBold),
                )
            }
        }
    }
}
