package com.voxentra.app

import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager.Authenticators
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.voxentra.core.model.AppSettings
import com.voxentra.core.storage.SettingsRepository
import com.voxentra.core.ui.VoxentraTheme
import com.voxentra.feature.assistant.AssistantScreen
import com.voxentra.feature.diagnostics.DiagnosticsScreen
import com.voxentra.feature.review.ReviewScreen
import com.voxentra.feature.settings.AccessibilityDisclosureScreen
import com.voxentra.feature.settings.HistoryScreen
import com.voxentra.feature.settings.OnboardingScreen
import com.voxentra.feature.settings.SettingsScreen
import com.voxentra.provider.mock.MockProviderActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.map
import javax.inject.Inject

object Routes {
    const val HOME = "home"
    const val REVIEW = "review"
    const val SETTINGS = "settings"
    const val HISTORY = "history"
    const val ONBOARDING = "onboarding"
    const val DISCLOSURE = "disclosure"
    const val DIAGNOSTICS = "diagnostics"
}

@OptIn(ExperimentalMaterial3Api::class)
@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject lateinit var settingsRepo: SettingsRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val settingsFlow = remember { settingsRepo.settings.map<AppSettings, AppSettings?> { it } }
            val settings by settingsFlow.collectAsStateWithLifecycle(null)
            val s = settings ?: return@setContent // wait for first DataStore read (avoids onboarding flash)
            VoxentraTheme(s.themeMode) {
                val nav = rememberNavController()
                NavHost(nav, startDestination = if (s.onboardingDone) Routes.HOME else Routes.ONBOARDING) {
                    composable(Routes.ONBOARDING) {
                        OnboardingScreen(onDone = {
                            nav.navigate(Routes.HOME) { popUpTo(Routes.ONBOARDING) { inclusive = true } }
                        })
                    }
                    composable(Routes.HOME) {
                        AssistantScreen(
                            onOpenReview = { if (nav.currentDestination?.route == Routes.HOME) nav.navigate(Routes.REVIEW) },
                            onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                            onOpenHistory = { nav.navigate(Routes.HISTORY) },
                            onOpenAccessibility = { nav.navigate(Routes.DISCLOSURE) },
                        )
                    }
                    composable(Routes.REVIEW) { ReviewScreen(onClose = { nav.popBackStack(Routes.HOME, inclusive = false) }) }
                    composable(Routes.SETTINGS) {
                        SettingsScreen(
                            onBack = { nav.popBackStack() },
                            onDiagnostics = { nav.navigate(Routes.DIAGNOSTICS) },
                            onSimulator = { startActivity(MockProviderActivity.intent(this@MainActivity)) },
                            onOnboarding = { nav.navigate(Routes.ONBOARDING) { popUpTo(Routes.HOME) { inclusive = true } } },
                            onDisclosure = { nav.navigate(Routes.DISCLOSURE) },
                        )
                    }
                    composable(Routes.HISTORY) { HistoryScreen(onBack = { nav.popBackStack() }) }
                    composable(Routes.DISCLOSURE) { AccessibilityDisclosureScreen(onBack = { nav.popBackStack() }) }
                    composable(Routes.DIAGNOSTICS) {
                        Scaffold(
                            topBar = {
                                TopAppBar(
                                    title = { Text(stringResource(R.string.diagnostics_title)) },
                                    navigationIcon = {
                                        IconButton(onClick = { nav.popBackStack() }) {
                                            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                                        }
                                    },
                                )
                            },
                        ) { pad -> DiagnosticsScreen(onBiometricTest = ::biometricTest, modifier = Modifier.padding(pad)) }
                    }
                }
            }
        }
    }

    /** Diagnostics-only BiometricPrompt availability check (no payment meaning). */
    private fun biometricTest(report: (String) -> Unit) {
        val authenticators = if (Build.VERSION.SDK_INT >= 30) {
            Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL
        } else {
            Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL
        }
        val prompt = BiometricPrompt(
            this, ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) =
                    report("success (type=${result.authenticationType})")
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) =
                    report("error $errorCode: $errString")
                override fun onAuthenticationFailed() = report("attempt not recognised")
            },
        )
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Voxentra diagnostics")
                .setSubtitle("Device unlock test. This is not your M-PESA PIN.")
                .setAllowedAuthenticators(authenticators)
                .build(),
        )
    }
}
