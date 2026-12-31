package app.larmu.feature.account

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.larmu.core.data.account.SignInRequest
import app.larmu.core.data.account.SignInResult
import app.larmu.core.designsystem.R as DesignR

/**
 * 계정 (R3-1): signed out, Google sign-in (or, without Google Play services, why not: local alarms keep ringing) with the
 * terms it agrees to; signed in, the account and whether this device receives its alarms. A session ended elsewhere says why
 * until acknowledged (`app.ended.*`).
 */
@Composable
internal fun AccountScreen(onBack: () -> Unit, viewModel: AccountViewModel = hiltViewModel()) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    val context = LocalContext.current
    val language = LocalConfiguration.current.locales.get(0)?.language
    AccountScreen(
        ui = ui,
        onBack = onBack,
        onGoogle = { activity?.let { viewModel.signIn(SignInRequest.Google(it)) } },
        onDev = { subject -> viewModel.signIn(SignInRequest.Dev(subject)) },
        onLink = { url ->
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: ActivityNotFoundException) {
                // No browser: nothing to open.
            }
        },
        language = language,
        onNoticeShown = viewModel::consume,
        onEndedSeen = viewModel::acknowledgeEnded,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AccountScreen(
    ui: AccountUi,
    onBack: () -> Unit,
    onGoogle: () -> Unit,
    onDev: (String) -> Unit,
    onLink: (String) -> Unit,
    language: String?,
    onNoticeShown: (SignInResult) -> Unit,
    onEndedSeen: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val notice = ui.notice
    val text = notice?.let { noticeText(it) }?.let { stringResource(it) }
    LaunchedEffect(notice) {
        if (notice == null) return@LaunchedEffect
        if (text != null) snackbar.showSnackbar(text)
        onNoticeShown(notice) // after the snackbar: leaving meanwhile shows it again
    }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(DesignR.string.app_acct_title)) },
                navigationIcon = { TextButton(onClick = onBack) { Text(stringResource(DesignR.string.common_close)) } },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ui.ended?.let { Ended(it, onEndedSeen) }
            val session = ui.session
            if (session != null) {
                Text(stringResource(DesignR.string.app_desk_signedInAs, session.displayName), style = MaterialTheme.typography.titleMedium)
                session.maskedEmail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (!session.receiving) {
                    Text(stringResource(DesignR.string.app_login_notReceiving), style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                SignedOut(ui, onGoogle, onDev, onLink, language)
            }
        }
    }
}

@Composable
private fun SignedOut(ui: AccountUi, onGoogle: () -> Unit, onDev: (String) -> Unit, onLink: (String) -> Unit, language: String?) {
    if (ui.google) {
        Button(onClick = onGoogle, enabled = !ui.busy, modifier = Modifier.fillMaxWidth().testTag("google")) {
            Text(stringResource(DesignR.string.app_desk_google))
        }
    } else {
        Text(stringResource(DesignR.string.app_login_noGoogle), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("noGoogle"))
    }
    if (ui.dev) DevSignIn(ui.busy, onDev)
    if (ui.google || ui.dev) {
        Text(stringResource(DesignR.string.app_legal_agree), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { onLink(policyUrl("terms", language)) }) { Text(stringResource(DesignR.string.app_legal_terms)) }
            TextButton(onClick = { onLink(policyUrl("privacy", language)) }) { Text(stringResource(DesignR.string.set_policy)) }
        }
    }
}

/**
 * A debug build's sign-in for a dev-insecure server (-PlarmuDevAuth=true): never in a release build, so its two labels are not
 * contract strings.
 */
@Composable
private fun DevSignIn(busy: Boolean, onDev: (String) -> Unit) {
    var subject by rememberSaveable { mutableStateOf("") }
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = subject,
                onValueChange = { subject = it.trim().take(64) },
                singleLine = true,
                label = { Text("dev subject") },
                modifier = Modifier.fillMaxWidth().testTag("devSubject"),
            )
            OutlinedButton(onClick = { onDev(subject) }, enabled = !busy && subject.isNotEmpty(), modifier = Modifier.testTag("devSignIn")) {
                Text("dev sign-in")
            }
        }
    }
}

@Composable
private fun Ended(reason: String, onSeen: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium, modifier = Modifier.testTag("ended")) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(DesignR.string.app_ended_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(endedText(reason)), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(DesignR.string.app_ended_tail), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onSeen) { Text(stringResource(DesignR.string.common_ok)) }
        }
    }
}

/** The snackbar for a sign-in's outcome; none when the person closed the picker. */
@StringRes
internal fun noticeText(result: SignInResult): Int? = when (result) {
    is SignInResult.Done -> if (result.receiving) DesignR.string.login_done else DesignR.string.app_login_notReceiving
    SignInResult.Cancelled -> null
    SignInResult.Unavailable -> DesignR.string.app_login_noGoogle
    SignInResult.NoConnection -> DesignR.string.offline_login
    SignInResult.DeletionPending -> DesignR.string.app_ended_accountDeleted
    is SignInResult.Failed -> DesignR.string.app_login_failed
}

/** Why a session ended (the server's `SessionRevokeReason`). */
@StringRes
internal fun endedText(reason: String): Int = when (reason) {
    "SIGNED_OUT" -> DesignR.string.app_ended_signedOut
    "REMOTE_SIGN_OUT" -> DesignR.string.app_ended_remote
    "REPLACED_BY_NEW_WEB_SESSION" -> DesignR.string.app_ended_replaced
    "DEVICE_REMOVED" -> DesignR.string.app_ended_deviceRemoved
    "ACCOUNT_DELETED" -> DesignR.string.app_ended_accountDeleted
    else -> DesignR.string.app_ended_unknown
}

/** The site's policy page: Korean for ko, English for every other language (the web's `policyBase`). */
internal fun policyUrl(page: String, language: String?): String = "https://larmu.app" + (if (language == "ko") "" else "/en") + "/$page/"
