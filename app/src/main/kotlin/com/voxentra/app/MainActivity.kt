package com.voxentra.app

import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager.Authenticators
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.voxentra.feature.diagnostics.DiagnosticsScreen
import dagger.hilt.android.AndroidEntryPoint
import com.voxentra.provider.mock.MockProviderActivity

/** Phase-1 feasibility shell: diagnostics + simulator. Replaced by the full app in later phases. */
@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val scheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = scheme) {
                var showDiag by rememberSaveable { mutableStateOf(false) }
                Scaffold { pad ->
                    if (showDiag) {
                        DiagnosticsScreen(onBiometricTest = ::biometricTest, modifier = Modifier.padding(pad))
                    } else {
                        Column(
                            Modifier.fillMaxSize().padding(pad).padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Text("Voxentra — feasibility build", style = MaterialTheme.typography.headlineSmall)
                            Button(onClick = { showDiag = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                                Text("Run device diagnostics")
                            }
                            OutlinedButton(
                                onClick = { startActivity(MockProviderActivity.intent(this@MainActivity)) },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                            ) { Text("Open payment simulator (no real money)") }
                        }
                    }
                }
            }
        }
    }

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
                    report("succeeded (type ${result.authenticationType})")
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) =
                    report("error $errorCode: $errString")
                override fun onAuthenticationFailed() = report("attempt not recognised")
            },
        )
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Voxentra test")
                .setSubtitle("Unlocks Voxentra only. This is not your M-PESA PIN.")
                .setAllowedAuthenticators(authenticators)
                .build(),
        )
    }
}
