package com.keverd.trustbanking

import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.keverd.sdk.Keverd
import com.keverd.sdk.KeverdError
import com.keverd.sdk.util.LoginIdentifierHash
import com.keverd.sdk.verify.AuthMethod
import com.keverd.sdk.verify.LoginContext
import com.keverd.sdk.verify.LoginResult
import com.keverd.sdk.verify.VerifyLoginOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.Calendar

private val Forest = Color(0xFF073C34)
private val Emerald = Color(0xFF08735F)
private val TealGreen = Color(0xFF149879)
private val MutedGold = Color(0xFFD8B26A)
private val Midnight = Color(0xFF292653)
private val Lavender = Color(0xFFF2F1F6)
private val Ink = Color(0xFF28243F)
private val Muted = Color(0xFF777485)
private val ErrorRed = Color(0xFFB42318)
private val SuccessGreen = Color(0xFF067647)

private enum class Destination { WELCOME, HOME, TRANSFER, CARDS, PROFILE }
private enum class BottomTab { HOME, CARDS, PAYMENTS, PROFILE }

@Stable
private class BankingState(private val scope: CoroutineScope) {
    var destination by mutableStateOf(Destination.WELCOME)
    var authOpen by mutableStateOf(false)
    var evidenceOpen by mutableStateOf(false)
    var email by mutableStateOf("")
    var password by mutableStateOf("")
    var signUp by mutableStateOf(false)
    var consent by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var msg by mutableStateOf("")

    // A token may exist for OTP while the device is not authorized. The check gates the dashboard.
    var token by mutableStateOf<String?>(null)
    var check by mutableStateOf<Check?>(null)
    var account by mutableStateOf<DemoAccount?>(null)

    var otpCode by mutableStateOf("")
    var otpBusy by mutableStateOf(false)
    var otpError by mutableStateOf("")
    var otpNotice by mutableStateOf("")

    var paymentBusy by mutableStateOf(false)
    var paymentError by mutableStateOf("")
    var payment by mutableStateOf<DemoPayment?>(null)

    var balanceVisible by mutableStateOf(false)
    var infoMessage by mutableStateOf("")
    var selectedRecipient by mutableStateOf("Amara")
    var recipientSearch by mutableStateOf("")
    var amountDigits by mutableStateOf("100")
    var cardFrozen by mutableStateOf(false)
    var limitsEnabled by mutableStateOf(true)

    val amountCents: Int get() = demoAmountCents(amountDigits)
    val amountValid: Boolean get() = isDemoAmountValid(amountDigits)
    val authorized: Boolean get() = check?.let { it.trusted && !it.stepUp && !isBlocked(it) } == true
    val needsVerification: Boolean get() = check?.let { requiresVerification(it) } == true

    private fun errorText(e: Exception): String = when (e) {
        is KeverdError -> "Keverd ${e.code}: ${e.message}"
        else -> e.message ?: "Something went wrong"
    }

    private fun run(block: suspend () -> Unit) = scope.launch {
        busy = true
        msg = ""
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            msg = errorText(e)
        } finally {
            busy = false
        }
    }

    private fun runOtp(block: suspend () -> Unit) = scope.launch {
        otpBusy = true
        otpError = ""
        otpNotice = ""
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            otpError = errorText(e)
        } finally {
            otpBusy = false
        }
    }

    private fun runPayment(block: suspend () -> Unit) = scope.launch {
        paymentBusy = true
        paymentError = ""
        payment = null
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            paymentError = errorText(e)
        } finally {
            paymentBusy = false
        }
    }

    // The real SDK event, identifier hash, result, auth method, and consent are shared by every flow.
    private suspend fun collectLoginEvent(): String {
        Keverd.setConsent(true)
        val data = Keverd.verifyLogin(
            VerifyLoginOptions(
                login = LoginContext(
                    identifierHash = LoginIdentifierHash.fromIdentifier(email.trim()),
                    result = LoginResult.SUCCESS,
                    authMethod = AuthMethod.PASSWORD,
                ),
            ),
        )
        return data.eventId
    }

    private suspend fun verifyDevice(jwt: String, kind: String) {
        check = null
        payment = null
        paymentError = ""
        infoMessage = ""
        otpError = ""
        otpNotice = ""
        val eventId = collectLoginEvent()
        check = Api.deviceCheck(jwt, eventId, kind)
        account = if (check?.trusted == true && check?.stepUp == false) Api.demoAccount(jwt) else null
    }

    fun authenticate() {
        run {
            val jwt = Api.auth(signUp, email.trim(), password)
            token = jwt
            password = ""
            otpCode = ""
            verifyDevice(jwt, "login")
            authOpen = false
            destination = Destination.HOME
        }
    }

    fun recheck() {
        val jwt = token ?: return
        run { verifyDevice(jwt, "recheck") }
    }

    fun sendOtp() {
        runOtp {
            Api.sendEmailOtp(email.trim())
            otpNotice = "A verification code was sent to $email."
        }
    }

    fun confirmOtp() {
        val challengeId = check?.challengeId.orEmpty()
        if (challengeId.isBlank()) {
            otpError = "No challenge is available. Re-check this device first."
            return
        }
        runOtp {
            val newJwt = Api.verifyEmailOtp(email.trim(), otpCode.trim())
            val confirmed = Api.confirmDevice(challengeId, newJwt)
            token = newJwt
            check = confirmed
            account = if (confirmed.trusted && !confirmed.stepUp) Api.demoAccount(newJwt) else null
            payment = null
            paymentError = ""
            if (confirmed.trusted && !confirmed.stepUp) {
                otpCode = ""
                otpNotice = "Device verified and trusted."
                infoMessage = "Device verification complete. Demo payments are now available."
            } else {
                otpError = "Email verified, but the backend still requires device verification."
            }
        }
    }

    fun pressAmountKey(key: String) {
        payment = null
        paymentError = ""
        amountDigits = nextAmountDigits(amountDigits, key)
    }

    fun backspaceAmount() {
        payment = null
        paymentError = ""
        amountDigits = backspaceAmountDigits(amountDigits)
    }

    fun sendPayment() {
        if (!authorized) {
            paymentError = "Verify and trust this device before sending."
            return
        }
        if (!amountValid) {
            paymentError = "Enter a demo amount from \$1.00 to \$100.00."
            return
        }
        val cents = amountCents
        runPayment {
            val jwt = token ?: throw IllegalStateException("Sign in again before making a payment.")
            val eventId = collectLoginEvent()
            payment = Api.demoPayment(jwt, eventId, cents, selectedRecipient)
            account = Api.demoAccount(jwt)
        }
    }

    fun openTransfer() {
        destination = Destination.TRANSFER
        evidenceOpen = false
        paymentError = ""
    }

    fun navigate(tab: BottomTab) {
        evidenceOpen = false
        destination = when (tab) {
            BottomTab.HOME -> Destination.HOME
            BottomTab.CARDS -> Destination.CARDS
            BottomTab.PAYMENTS -> Destination.TRANSFER
            BottomTab.PROFILE -> Destination.PROFILE
        }
    }

    fun showUnavailable(action: String) {
        infoMessage = "$action is a visual demo only and is not connected."
    }

    fun signOut() {
        val jwt = token
        token = null
        check = null
        account = null
        destination = Destination.WELCOME
        authOpen = false
        evidenceOpen = false
        email = ""
        password = ""
        signUp = false
        consent = false
        otpCode = ""
        otpBusy = false
        otpError = ""
        otpNotice = ""
        paymentBusy = false
        paymentError = ""
        payment = null
        balanceVisible = false
        infoMessage = ""
        recipientSearch = ""
        selectedRecipient = "Amara"
        amountDigits = "100"
        cardFrozen = false
        limitsEnabled = true
        msg = ""
        Keverd.setConsent(false)
        if (!jwt.isNullOrBlank()) {
            scope.launch {
                try {
                    Api.logout(jwt)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Local sign-out is already complete; server logout is best-effort.
                }
            }
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        Keverd.attachBehavioralMonitoring(this)
        setContent { BankingApp() }
    }
}

private fun isBlocked(c: Check): Boolean =
    c.action.equals("block", true) || c.action.equals("deny", true) || c.status.equals("blocked", true)

private fun requiresVerification(c: Check): Boolean =
    c.stepUp || !c.trusted || isBlocked(c) || c.status == "new_device" || c.status == "verification_required"

private fun customerName(email: String): String {
    val name = email.substringBefore("@").split('.', '_', '-').firstOrNull().orEmpty()
    return name.ifBlank { "Demo Customer" }.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
}

private fun greeting(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
    in 5..11 -> "Good morning"
    in 12..17 -> "Good afternoon"
    else -> "Good evening"
}

private fun formatAmount(cents: Int): String = formatAmount(cents.toLong())
private fun formatAmount(cents: Long): String = "\$${cents / 100}.${(cents % 100).toString().padStart(2, '0')}"
private fun formatTimestamp(value: String): String = value.takeIf { it.isNotBlank() }?.take(19)?.replace('T', ' ') ?: "Unavailable"
private fun shortDevice(value: String): String = if (value.length > 16) "${value.take(16)}…" else value.ifBlank { "Unavailable" }
private fun humanize(value: String): String = value.ifBlank { "unknown" }.replace('_', ' ')

@Composable
private fun BankingApp() {
    val scope = rememberCoroutineScope()
    val state = remember { BankingState(scope) }
    val canGoBack = state.authOpen || state.evidenceOpen ||
        (state.token != null && state.destination != Destination.HOME)
    BackHandler(enabled = canGoBack) {
        when {
            state.evidenceOpen -> state.evidenceOpen = false
            state.authOpen -> state.authOpen = false
            else -> state.destination = Destination.HOME
        }
    }
    val view = androidx.compose.ui.platform.LocalView.current
    val darkCanvas = state.token == null
    SideEffect {
        (view.context as? Activity)?.window?.let { window ->
            window.statusBarColor = Color.Transparent.toArgb()
            window.navigationBarColor = Color.Transparent.toArgb()
            val controller = WindowInsetsControllerCompat(window, view)
            controller.isAppearanceLightStatusBars = !darkCanvas
            controller.isAppearanceLightNavigationBars = !darkCanvas
        }
    }
    MaterialTheme(colorScheme = lightColorScheme(primary = Emerald, secondary = MutedGold, background = Lavender)) {
        when {
            state.token == null && state.authOpen -> AuthScreen(state)
            state.token == null -> WelcomeScreen(state)
            state.check == null -> DeviceGate(state)
            state.evidenceOpen -> EvidenceScreen(state, state.check!!)
            else -> when (state.destination) {
                Destination.TRANSFER -> TransferScreen(state)
                Destination.CARDS -> CardsScreen(state)
                Destination.PROFILE -> ProfileScreen(state)
                Destination.WELCOME, Destination.HOME -> HomeScreen(state)
            }
        }
    }
}

@Composable
private fun KeverdMark(modifier: Modifier = Modifier) {
    Canvas(modifier.semantics { contentDescription = "Keverd shield logo" }) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.045f
        val shield = Path().apply {
            moveTo(w * 0.50f, h * 0.03f)
            lineTo(w * 0.91f, h * 0.18f)
            lineTo(w * 0.85f, h * 0.65f)
            lineTo(w * 0.50f, h * 0.96f)
            lineTo(w * 0.15f, h * 0.65f)
            lineTo(w * 0.09f, h * 0.18f)
            close()
        }
        drawPath(shield, MutedGold, style = Stroke(stroke, cap = StrokeCap.Round))
        drawLine(TealGreen, Offset(w * 0.28f, h * 0.22f), Offset(w * 0.28f, h * 0.66f), stroke * 1.5f, StrokeCap.Round)
        drawLine(TealGreen, Offset(w * 0.28f, h * 0.66f), Offset(w * 0.50f, h * 0.87f), stroke * 1.5f, StrokeCap.Round)
        drawLine(MutedGold, Offset(w * 0.50f, h * 0.18f), Offset(w * 0.50f, h * 0.78f), stroke, StrokeCap.Round)
        drawLine(MutedGold, Offset(w * 0.51f, h * 0.48f), Offset(w * 0.79f, h * 0.19f), stroke, StrokeCap.Round)
        drawLine(MutedGold, Offset(w * 0.51f, h * 0.48f), Offset(w * 0.78f, h * 0.72f), stroke, StrokeCap.Round)
    }
}

@Composable
private fun LogoLockup(onDark: Boolean, compact: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        KeverdMark(Modifier.size(if (compact) 42.dp else 68.dp))
        Column {
            Text("Keverd", color = if (onDark) Color.White else Ink, fontWeight = FontWeight.Bold, fontSize = if (compact) 21.sp else 30.sp)
            Text("Trust Banking", color = if (onDark) Color.White.copy(alpha = 0.85f) else Muted, fontSize = if (compact) 10.sp else 14.sp)
        }
    }
}

@Composable
private fun FingerprintArt() {
    Canvas(
        Modifier.size(82.dp).border(2.dp, MutedGold, CircleShape).background(Midnight, CircleShape).padding(18.dp)
            .semantics { contentDescription = "Fingerprint artwork only; biometric sign-in is not enabled" },
    ) {
        val unit = size.minDimension
        for (index in 0 until 4) {
            val inset = unit * (0.04f + index * 0.105f)
            drawArc(
                color = MutedGold,
                startAngle = 195f + index * 12f,
                sweepAngle = 225f - index * 18f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = Size(unit - inset * 2, unit - inset * 2),
                style = Stroke(width = 2.2f, cap = StrokeCap.Round),
            )
        }
        drawLine(MutedGold, Offset(unit * 0.48f, unit * 0.42f), Offset(unit * 0.44f, unit * 0.88f), 2.2f, StrokeCap.Round)
    }
}

@Composable
private fun EmeraldButton(text: String, enabled: Boolean, loading: Boolean = false, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = Modifier.fillMaxWidth().height(54.dp),
        shape = RoundedCornerShape(28.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Emerald, contentColor = Color.White),
    ) {
        if (loading) CircularProgressIndicator(Modifier.size(21.dp), color = Color.White, strokeWidth = 2.dp)
        else Text(text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
    }
}

@Composable
private fun WhiteCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) { Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content) }
}

@Composable
private fun WelcomeScreen(state: BankingState) {
    Column(
        Modifier.fillMaxSize().background(Forest).statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(34.dp))
        KeverdMark(Modifier.size(104.dp))
        Spacer(Modifier.height(12.dp))
        Text("Keverd", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 38.sp)
        Text("Trust Banking", color = Color.White.copy(alpha = 0.85f), fontSize = 17.sp)
        Spacer(Modifier.height(78.dp))
        Text("Welcome back", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 32.sp)
        Spacer(Modifier.height(82.dp))
        FingerprintArt()
        Spacer(Modifier.height(8.dp))
        Text("Fingerprint illustration only", color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp)
        Spacer(Modifier.height(54.dp))
        EmeraldButton("Sign in", enabled = !state.busy) {
            state.msg = ""
            state.authOpen = true
        }
        if (state.msg.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(state.msg, color = Color(0xFFFECACA), fontSize = 13.sp)
        }
    }
}

@Composable
private fun AuthScreen(state: BankingState) {
    Column(
        Modifier.fillMaxSize().background(Forest).statusBarsPadding().navigationBarsPadding().padding(20.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { state.authOpen = false }, enabled = !state.busy) { Text("←", color = Color.White, fontSize = 28.sp) }
            Text("Secure sign in", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        }
        LogoLockup(onDark = true, compact = true)
        WhiteCard {
            Text(if (state.signUp) "Create your demo account" else "Good to see you", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text("Password sign-in is followed by a real Keverd device check.", color = Muted, fontSize = 13.sp)
            OutlinedTextField(
                state.email, { state.email = it }, label = { Text("Email") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                state.password, { state.password = it }, label = { Text("Password") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(state.consent, { state.consent = it })
                Text("I agree to device verification to keep my account safe.", color = Ink, fontSize = 13.sp)
            }
            EmeraldButton(
                if (state.signUp) "Create account" else "Sign in",
                enabled = state.consent && state.email.isNotBlank() && state.password.isNotBlank() && !state.busy,
                loading = state.busy,
                onClick = state::authenticate,
            )
            TextButton(onClick = { state.signUp = !state.signUp }, enabled = !state.busy, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(if (state.signUp) "Have an account? Sign in" else "New here? Create an account")
            }
            if (state.msg.isNotEmpty()) Text(state.msg, color = ErrorRed, fontSize = 13.sp)
        }
        Text("Your device is checked separately from your password session.", color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
    }
}

@Composable
private fun DeviceGate(state: BankingState) {
    Box(Modifier.fillMaxSize().background(Lavender).statusBarsPadding().navigationBarsPadding().padding(24.dp), contentAlignment = Alignment.Center) {
        WhiteCard(Modifier.widthIn(max = 480.dp)) {
            LogoLockup(onDark = false, compact = true)
            Text(if (state.busy) "Checking this device…" else "Device check incomplete", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text(
                if (state.busy) "Collecting a fresh Keverd event and checking recognition evidence."
                else "A successful device check is required before the banking dashboard opens.",
                color = Muted,
            )
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Emerald)
            if (state.msg.isNotEmpty()) Text(state.msg, color = ErrorRed, fontSize = 13.sp)
            EmeraldButton("Try device check again", enabled = !state.busy, onClick = state::recheck)
            TextButton(onClick = state::signOut, enabled = !state.busy, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Sign out") }
        }
    }
}

@Composable
private fun EyeIcon(hidden: Boolean) {
    Canvas(Modifier.size(23.dp)) {
        val stroke = Stroke(width = 2.2f, cap = StrokeCap.Round)
        drawOval(Color.White, topLeft = Offset(0f, size.height * 0.24f), size = Size(size.width, size.height * 0.52f), style = stroke)
        drawCircle(Color.White, radius = size.minDimension * 0.10f, style = stroke)
        if (hidden) drawLine(Color.White, Offset(1f, size.height - 1f), Offset(size.width - 1f, 1f), 2.4f, StrokeCap.Round)
    }
}

@Composable
private fun BalanceCard(title: String, ending: String, balance: Long, visible: Boolean, onToggle: () -> Unit) {
    Column(Modifier.width(318.dp).clip(RoundedCornerShape(24.dp)).background(Midnight)) {
        Column(Modifier.fillMaxWidth().height(142.dp).padding(20.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (visible) formatAmount(balance) else "\$ ••••••", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                IconButton(onClick = onToggle, modifier = Modifier.semantics { contentDescription = if (visible) "Hide balance" else "Show balance" }) {
                    EyeIcon(hidden = visible)
                }
            }
            Text(title, color = Color.White.copy(alpha = 0.86f), fontSize = 15.sp)
        }
        Box(Modifier.fillMaxWidth().background(MutedGold).padding(horizontal = 20.dp, vertical = 13.dp)) {
            Text("Account ending $ending", color = Ink, fontSize = 14.sp)
        }
    }
}

@Composable
private fun PagerDots() {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(18.dp).height(6.dp).clip(RoundedCornerShape(4.dp)).background(MutedGold))
        Spacer(Modifier.width(6.dp))
        Box(Modifier.size(6.dp).background(Color(0xFFC9C7D0), CircleShape))
        Spacer(Modifier.width(6.dp))
        Box(Modifier.size(6.dp).background(Color(0xFFC9C7D0), CircleShape))
    }
}

@Composable
private fun QuickGlyph(label: String) {
    Canvas(Modifier.size(25.dp)) {
        val w = size.width
        val h = size.height
        val stroke = 2.6f
        when (label) {
            "Send", "Request" -> {
                val forward = label == "Send"
                val start = if (forward) Offset(w * 0.18f, h * 0.5f) else Offset(w * 0.82f, h * 0.5f)
                val end = if (forward) Offset(w * 0.82f, h * 0.5f) else Offset(w * 0.18f, h * 0.5f)
                drawLine(Midnight, start, end, stroke, StrokeCap.Round)
                val x = end.x
                drawLine(Midnight, Offset(x, end.y), Offset(x + if (forward) -w * 0.22f else w * 0.22f, h * 0.28f), stroke, StrokeCap.Round)
                drawLine(Midnight, Offset(x, end.y), Offset(x + if (forward) -w * 0.22f else w * 0.22f, h * 0.72f), stroke, StrokeCap.Round)
            }
            "Top Up" -> {
                drawLine(Midnight, Offset(w * 0.5f, h * 0.15f), Offset(w * 0.5f, h * 0.85f), stroke, StrokeCap.Round)
                drawLine(Midnight, Offset(w * 0.15f, h * 0.5f), Offset(w * 0.85f, h * 0.5f), stroke, StrokeCap.Round)
                drawCircle(Midnight, radius = w * 0.43f, style = Stroke(stroke))
            }
            else -> {
                drawRect(Midnight, topLeft = Offset(w * 0.2f, h * 0.12f), size = Size(w * 0.6f, h * 0.76f), style = Stroke(stroke))
                drawLine(Midnight, Offset(w * 0.34f, h * 0.38f), Offset(w * 0.66f, h * 0.38f), stroke)
                drawLine(Midnight, Offset(w * 0.34f, h * 0.60f), Offset(w * 0.66f, h * 0.60f), stroke)
            }
        }
    }
}

@Composable
private fun QuickAction(label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable(onClick = onClick).padding(vertical = 4.dp)) {
        Surface(shape = CircleShape, color = Color.White, shadowElevation = 3.dp, modifier = Modifier.size(54.dp)) {
            Box(contentAlignment = Alignment.Center) { QuickGlyph(label) }
        }
        Spacer(Modifier.height(7.dp))
        Text(label, color = Ink, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun TrustChip(state: BankingState, c: Check) {
    val pending = requiresVerification(c)
    val blocked = isBlocked(c)
    val background = when {
        blocked -> Color(0xFFFEE4E2)
        pending -> Color(0xFFFFF3D6)
        else -> Color(0xFFE1F4EC)
    }
    val foreground = when {
        blocked -> ErrorRed
        pending -> Color(0xFF8A5A00)
        else -> SuccessGreen
    }
    Surface(Modifier.fillMaxWidth().clickable { state.evidenceOpen = true }, color = background, shape = RoundedCornerShape(16.dp)) {
        Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            KeverdMark(Modifier.size(30.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        pending -> "Device verification needed"
                        c.status == "first_login" -> "First device enrolled"
                        c.status == "returning" -> "Returning device · Trusted"
                        else -> "Trusted device"
                    },
                    color = foreground,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                )
                Text("Tap for recognition evidence", color = foreground.copy(alpha = 0.8f), fontSize = 11.sp)
            }
            Text("View", color = foreground, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
        }
    }
}

@Composable
private fun TransactionRow(name: String, detail: String, amount: String, initial: String, tint: Color) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).background(tint, CircleShape), contentAlignment = Alignment.Center) {
            Text(initial, color = Ink, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, color = Ink, fontWeight = FontWeight.Medium, fontSize = 14.sp)
            Text(detail, color = Muted, fontSize = 11.sp)
        }
        Text(amount, color = if (amount.startsWith("+")) SuccessGreen else Ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
    }
}

@Composable
private fun HomeScreen(state: BankingState) {
    val c = state.check!!
    Column(Modifier.fillMaxSize().background(Lavender)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.fillMaxHeight().widthIn(max = 600.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .statusBarsPadding().padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${greeting()}, ${customerName(state.email)}", color = Ink, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
                        Text("Demo account · ending ${state.account?.accountNumber?.takeLast(4) ?: "…"}", color = Muted, fontSize = 12.sp)
                    }
                    Surface(shape = CircleShape, color = Color.White, modifier = Modifier.size(42.dp).clickable { state.evidenceOpen = true }) {
                        Box(contentAlignment = Alignment.Center) { KeverdMark(Modifier.size(27.dp)) }
                    }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BalanceCard("Available Balance", state.account?.accountNumber?.takeLast(4) ?: "…", state.account?.balanceCents ?: 0L, state.balanceVisible) { state.balanceVisible = !state.balanceVisible }
                }
                PagerDots()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    QuickAction("Send", state::openTransfer)
                    QuickAction("Request") { state.showUnavailable("Request") }
                    QuickAction("Pay Bills") { state.showUnavailable("Pay Bills") }
                    QuickAction("Top Up") { state.showUnavailable("Top Up") }
                }
                TrustChip(state, c)
                if (state.needsVerification) VerificationCard(state)
                if (state.infoMessage.isNotEmpty()) Text(state.infoMessage, color = Emerald, fontSize = 13.sp)
                Text("Recent transactions", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                WhiteCard {
                    Text("Simulated transfers · no real funds", color = Muted, fontSize = 11.sp)
                    val transfers = state.account?.transactions.orEmpty()
                    if (transfers.isEmpty()) {
                        Text("No transfers yet. Your demo account starts with a simulated balance.", color = Muted, fontSize = 13.sp)
                    } else {
                        transfers.forEachIndexed { index, transfer ->
                            if (index > 0) HorizontalDivider(color = Color(0xFFECEAF0))
                            TransactionRow("To ${transfer.recipient}", formatTimestamp(transfer.createdAt), "-${formatAmount(transfer.amountCents)}", transfer.recipient.firstOrNull()?.uppercase() ?: "T", Color(0xFFFFE4E6))
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
        BankBottomNav(BottomTab.HOME, state::navigate)
    }
}

@Composable
private fun VerificationCard(state: BankingState) {
    val c = state.check ?: return
    if (!requiresVerification(c)) return
    WhiteCard {
        Text("Verify this device", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Text("Email OTP creates a new authenticated token. A recheck alone never marks this device trusted.", color = Muted, fontSize = 13.sp)
        EmeraldButton("Send email verification code", enabled = !state.otpBusy && !state.busy && state.email.isNotBlank(), onClick = state::sendOtp)
        OutlinedTextField(
            state.otpCode, { state.otpCode = it }, label = { Text("Email verification code") }, singleLine = true,
            enabled = !state.otpBusy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth(),
        )
        EmeraldButton(
            "Verify code and trust device",
            enabled = !state.otpBusy && !state.busy && state.otpCode.isNotBlank() && !c.challengeId.isNullOrBlank(),
            loading = state.otpBusy,
            onClick = state::confirmOtp,
        )
        if (c.challengeId.isNullOrBlank()) Text("No challenge ID was returned. Re-check this device before entering a code.", color = ErrorRed, fontSize = 12.sp)
        if (state.otpNotice.isNotEmpty()) Text(state.otpNotice, color = SuccessGreen, fontSize = 13.sp)
        if (state.otpError.isNotEmpty()) Text(state.otpError, color = ErrorRed, fontSize = 13.sp)
        TextButton(onClick = state::recheck, enabled = !state.busy && !state.otpBusy) { Text("Re-check device without confirming") }
    }
}

@Composable
private fun SearchGlyph() {
    Canvas(Modifier.size(20.dp)) {
        drawCircle(Muted, radius = size.minDimension * 0.30f, center = Offset(size.width * 0.42f, size.height * 0.42f), style = Stroke(2.2f))
        drawLine(Muted, Offset(size.width * 0.63f, size.height * 0.63f), Offset(size.width * 0.88f, size.height * 0.88f), 2.2f, StrokeCap.Round)
    }
}

@Composable
private fun Avatar(name: String, selected: Boolean, onClick: () -> Unit) {
    val colors = when (name) {
        "Amara" -> listOf(Color(0xFFE0A88F), Color(0xFF6E3B36))
        "Klivia" -> listOf(Color(0xFFD9B6A5), Color(0xFF8B5E56))
        "Narim" -> listOf(Color(0xFF9BA5C8), Color(0xFF41466D))
        else -> listOf(Color(0xFFB8D8D0), Emerald)
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(66.dp).clickable(onClick = onClick)) {
        Box(
            Modifier.size(50.dp).then(if (selected) Modifier.border(3.dp, Emerald, CircleShape) else Modifier).padding(3.dp)
                .background(Brush.linearGradient(colors), CircleShape), contentAlignment = Alignment.Center,
        ) {
            Text(if (name == "Contact") "+" else name.take(1), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        }
        Spacer(Modifier.height(5.dp))
        Text(name, color = Ink, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun AmountKey(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth().height(51.dp)) {
        Text(label, color = Ink, fontSize = if (label == "⌫") 24.sp else 27.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun TransferScreen(state: BankingState) {
    val contacts = listOf("Contact", "Amara", "Klivia", "Narim").filter { it.contains(state.recipientSearch, true) }
    Column(Modifier.fillMaxSize().background(Lavender)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.fillMaxHeight().widthIn(max = 600.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .statusBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { state.destination = Destination.HOME }) { Text("←", color = Ink, fontSize = 28.sp) }
                    Text("Transfer", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text("DEMO", color = Emerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                WhiteCard {
                    Text("Recipient", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        state.recipientSearch, { state.recipientSearch = it }, placeholder = { Text("Search…") }, singleLine = true,
                        leadingIcon = { SearchGlyph() }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
                    )
                    Text("Recent", color = Ink, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        contacts.forEach { name -> Avatar(name, state.selectedRecipient == name) { state.selectedRecipient = name } }
                    }
                    Text("Sending to ${state.selectedRecipient} · demo recipient only", color = Muted, fontSize = 12.sp)
                }
                WhiteCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Amount", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text(formatAmount(state.amountCents), color = if (state.amountValid) Midnight else Muted, fontSize = 28.sp, fontWeight = FontWeight.Medium)
                    }
                    Text("Allowed demo amount: \$1.00–\$100.00", color = Muted, fontSize = 11.sp)
                    listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9")).forEach { row ->
                        Row(Modifier.fillMaxWidth()) { row.forEach { key -> Box(Modifier.weight(1f)) { AmountKey(key) { state.pressAmountKey(key) } } } }
                    }
                    Row(Modifier.fillMaxWidth()) {
                        Spacer(Modifier.weight(1f))
                        Box(Modifier.weight(1f)) { AmountKey("0") { state.pressAmountKey("0") } }
                        Box(Modifier.weight(1f)) { AmountKey("⌫", state::backspaceAmount) }
                    }
                }
                TrustChip(state, state.check!!)
                if (state.needsVerification) VerificationCard(state)
                if (!state.amountValid) Text("Enter between 100 and 10000 cents to enable Send money.", color = ErrorRed, fontSize = 12.sp)
                Text("Simulation only. No real money is moved. Send collects a fresh Keverd event.", color = Muted, fontSize = 12.sp)
                state.payment?.let { p ->
                    Surface(color = Color(0xFFD1FAE5), shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(if (p.ok) "Demo payment approved" else "Payment response received", color = SuccessGreen, fontWeight = FontWeight.Bold)
                            Text("Reference: ${p.reference.ifBlank { "Unavailable" }}", color = SuccessGreen)
                            Text("${formatAmount(p.amountCents)} · ${formatTimestamp(p.createdAt)}", color = SuccessGreen, fontSize = 12.sp)
                        }
                    }
                }
                if (state.paymentError.isNotEmpty()) Text(state.paymentError, color = ErrorRed, fontSize = 13.sp)
                Spacer(Modifier.height(4.dp))
            }
        }
        Surface(color = Lavender, shadowElevation = 8.dp) {
            Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp)) {
                EmeraldButton(
                    "Send money · ${formatAmount(state.amountCents)}",
                    enabled = state.authorized && state.amountValid && state.selectedRecipient.isNotBlank() && !state.busy && !state.otpBusy,
                    loading = state.paymentBusy,
                    onClick = state::sendPayment,
                )
            }
        }
    }
}

@Composable
private fun ChipArt() {
    Box(Modifier.width(49.dp).height(36.dp).clip(RoundedCornerShape(7.dp)).background(MutedGold)) {
        Canvas(Modifier.fillMaxSize().padding(5.dp)) {
            drawLine(Color(0xFF8F7649), Offset(size.width * 0.33f, 0f), Offset(size.width * 0.33f, size.height), 1.5f)
            drawLine(Color(0xFF8F7649), Offset(size.width * 0.67f, 0f), Offset(size.width * 0.67f, size.height), 1.5f)
            drawLine(Color(0xFF8F7649), Offset(0f, size.height * 0.5f), Offset(size.width, size.height * 0.5f), 1.5f)
        }
    }
}

@Composable
private fun DebitCard(email: String) {
    Box(
        Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(Forest, Emerald, TealGreen))).padding(20.dp),
    ) {
        Box(Modifier.size(190.dp).align(Alignment.CenterEnd).background(Color.White.copy(alpha = 0.05f), CircleShape))
        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LogoLockup(onDark = true, compact = true)
                Spacer(Modifier.weight(1f))
                Text("Debit", color = Color.White, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(17.dp))
            ChipArt()
            Spacer(Modifier.height(12.dp))
            Text("•••• ••••  ××××  ××××", color = Color.White, fontSize = 17.sp, letterSpacing = 2.sp)
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(customerName(email), color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Box(Modifier.size(30.dp).background(Midnight.copy(alpha = 0.65f), CircleShape))
                Box(Modifier.offset(x = (-10).dp).size(30.dp).background(Color.White.copy(alpha = 0.65f), CircleShape))
            }
        }
    }
}

@Composable
private fun CardsScreen(state: BankingState) {
    Column(Modifier.fillMaxSize().background(Lavender)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.fillMaxHeight().widthIn(max = 600.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .statusBarsPadding().padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text("Cards", color = Ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.CenterHorizontally))
                DebitCard(state.email)
                PagerDots()
                WhiteCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Freeze card", color = Ink, fontWeight = FontWeight.Medium)
                            Text("Local demo setting", color = Muted, fontSize = 11.sp)
                        }
                        Switch(
                            state.cardFrozen, { state.cardFrozen = it },
                            colors = SwitchDefaults.colors(checkedTrackColor = Midnight, checkedThumbColor = Color.White),
                        )
                    }
                    HorizontalDivider(color = Color(0xFFECEAF0))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Set transaction limits", color = Ink, fontWeight = FontWeight.Medium)
                            Text("Local demo setting", color = Muted, fontSize = 11.sp)
                        }
                        Switch(
                            state.limitsEnabled, { state.limitsEnabled = it },
                            colors = SwitchDefaults.colors(checkedTrackColor = MutedGold, checkedThumbColor = Color.White),
                        )
                    }
                }
                WhiteCard {
                    Row(Modifier.fillMaxWidth()) {
                        Text("Monthly spending", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text("DEMO", color = Muted, fontSize = 10.sp)
                    }
                    val bars = listOf(58, 82, 112, 66, 94, 78, 105, 48)
                    val days = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun", "Avg")
                    Row(Modifier.fillMaxWidth().height(150.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                        bars.forEachIndexed { index, height ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom, modifier = Modifier.weight(1f)) {
                                Box(Modifier.width(16.dp).height(height.dp).clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp)).background(Emerald))
                                Spacer(Modifier.height(7.dp))
                                Text(days[index], color = Muted, fontSize = 9.sp, maxLines = 1)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
        BankBottomNav(BottomTab.CARDS, state::navigate)
    }
}

@Composable
private fun NavGlyph(tab: BottomTab, color: Color) {
    Canvas(Modifier.size(23.dp)) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = 2.2f, cap = StrokeCap.Round)
        when (tab) {
            BottomTab.HOME -> {
                val path = Path().apply {
                    moveTo(w * 0.12f, h * 0.48f); lineTo(w * 0.5f, h * 0.12f); lineTo(w * 0.88f, h * 0.48f)
                    lineTo(w * 0.78f, h * 0.48f); lineTo(w * 0.78f, h * 0.88f); lineTo(w * 0.22f, h * 0.88f); lineTo(w * 0.22f, h * 0.48f); close()
                }
                drawPath(path, color, style = stroke)
            }
            BottomTab.CARDS -> {
                drawRoundRect(color, topLeft = Offset(w * 0.10f, h * 0.22f), size = Size(w * 0.80f, h * 0.60f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(5f, 5f), style = stroke)
                drawLine(color, Offset(w * 0.13f, h * 0.43f), Offset(w * 0.87f, h * 0.43f), 2.2f)
            }
            BottomTab.PAYMENTS -> {
                drawLine(color, Offset(w * 0.15f, h * 0.34f), Offset(w * 0.84f, h * 0.34f), 2.2f, StrokeCap.Round)
                drawLine(color, Offset(w * 0.84f, h * 0.34f), Offset(w * 0.66f, h * 0.17f), 2.2f, StrokeCap.Round)
                drawLine(color, Offset(w * 0.85f, h * 0.68f), Offset(w * 0.16f, h * 0.68f), 2.2f, StrokeCap.Round)
                drawLine(color, Offset(w * 0.16f, h * 0.68f), Offset(w * 0.34f, h * 0.85f), 2.2f, StrokeCap.Round)
            }
            BottomTab.PROFILE -> {
                drawCircle(color, radius = w * 0.16f, center = Offset(w * 0.5f, h * 0.28f), style = stroke)
                drawArc(color, 180f, 180f, false, topLeft = Offset(w * 0.18f, h * 0.52f), size = Size(w * 0.64f, h * 0.48f), style = stroke)
            }
        }
    }
}

@Composable
private fun BankBottomNav(selected: BottomTab, onSelect: (BottomTab) -> Unit) {
    Surface(color = Color.White, shadowElevation = 10.dp) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceAround) {
            BottomTab.entries.forEach { tab ->
                val active = tab == selected
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable { onSelect(tab) }.padding(vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    NavGlyph(tab, if (active) MutedGold else Midnight)
                    Text(tab.name.lowercase().replaceFirstChar { it.uppercase() }, color = if (active) MutedGold else Midnight, fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun ProfileScreen(state: BankingState) {
    val c = state.check!!
    Column(Modifier.fillMaxSize().background(Lavender)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.fillMaxHeight().widthIn(max = 600.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .statusBarsPadding().padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text("Profile", color = Ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.CenterHorizontally))
                WhiteCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(58.dp).background(Forest, CircleShape), contentAlignment = Alignment.Center) {
                            Text(customerName(state.email).take(1), color = MutedGold, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text(customerName(state.email), color = Ink, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                            Text(state.email, color = Muted, fontSize = 12.sp)
                            Text("Demo account · ending 4821", color = Muted, fontSize = 11.sp)
                        }
                    }
                }
                TrustChip(state, c)
                WhiteCard {
                    Text("Account & security", color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth().clickable { state.evidenceOpen = true }.padding(vertical = 8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("Device recognition & activity", color = Ink)
                            Text("Evidence, technical details, OTP and recheck", color = Muted, fontSize = 11.sp)
                        }
                        Text("›", color = Emerald, fontSize = 26.sp)
                    }
                    HorizontalDivider(color = Color(0xFFECEAF0))
                    TextButton(onClick = state::recheck, enabled = !state.busy && !state.otpBusy, modifier = Modifier.fillMaxWidth()) { Text("Re-check this device") }
                }
                if (state.needsVerification) VerificationCard(state)
                Button(
                    onClick = state::signOut,
                    enabled = !state.busy && !state.otpBusy && !state.paymentBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFEE4E2), contentColor = ErrorRed),
                    modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(26.dp),
                ) { Text("Sign out", fontWeight = FontWeight.SemiBold) }
                Text("Sign-out clears local app state; it does not erase server-side device recognition.", color = Muted, fontSize = 11.sp)
                Spacer(Modifier.height(4.dp))
            }
        }
        BankBottomNav(BottomTab.PROFILE, state::navigate)
    }
}

@Composable
private fun EvidenceScreen(state: BankingState, c: Check) {
    Column(
        Modifier.fillMaxSize().background(Lavender).statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { state.evidenceOpen = false }) { Text("←", color = Ink, fontSize = 28.sp) }
                    Text("Device recognition", color = Ink, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                }
                TrustChip(state, c)
                WhiteCard {
                    Text("Recognition evidence", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    Text("Network: ${c.ip.ifBlank { "Unavailable" }}${c.country?.let { " · $it" } ?: ""}", color = Ink, fontSize = 13.sp)
                    Text("Keverd sightings: ${c.keverdTimesSeen} · Account logins: ${c.logins}", color = Ink, fontSize = 13.sp)
                    Text("First seen: ${formatTimestamp(c.firstSeen)}", color = Muted, fontSize = 12.sp)
                    Text("Last seen: ${formatTimestamp(c.lastSeen)}", color = Muted, fontSize = 12.sp)
                    EmeraldButton("Re-check this device", enabled = !state.busy && !state.otpBusy, onClick = state::recheck)
                }
                if (state.needsVerification) VerificationCard(state)
                WhiteCard {
                    Text("Technical details", color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text("Device ID", color = Muted, fontSize = 11.sp)
                    Text(c.deviceId.ifBlank { "Unavailable" }, color = Ink, fontSize = 12.sp)
                    Text("Status: ${c.status} · Action: ${c.action.ifBlank { "n/a" }}", color = Ink, fontSize = 12.sp)
                    Text("Risk score: ${c.riskScore ?: "n/a"} · Trust score: ${c.trustScore ?: "n/a"}", color = Ink, fontSize = 12.sp)
                    if (c.reasons.isNotEmpty()) Text("Reasons: ${c.reasons.joinToString(", ")}", color = Muted, fontSize = 12.sp)
                }
                if (c.history.isNotEmpty()) WhiteCard {
                    Text("Recent device activity", color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    c.history.forEachIndexed { index, row ->
                        if (index > 0) HorizontalDivider(color = Color(0xFFECEAF0))
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(formatTimestamp(row.createdAt), color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text("${humanize(row.status)}${if (row.kind.isNotBlank()) " · ${humanize(row.kind)}" else ""}", color = Ink, fontSize = 12.sp)
                            Text("Action: ${row.action.ifBlank { "n/a" }} · IP: ${row.ip.ifBlank { "Unavailable" }}", color = Muted, fontSize = 11.sp)
                            Text("Device: ${shortDevice(row.deviceId)}", color = Muted, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}
