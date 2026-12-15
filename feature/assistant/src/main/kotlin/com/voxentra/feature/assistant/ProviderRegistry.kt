package com.voxentra.feature.assistant

import android.content.Context
import com.voxentra.core.interaction.ExternalScreenObserver
import com.voxentra.core.interaction.ProviderAdapter
import com.voxentra.core.interaction.automation.AccessibilityUiDriver
import com.voxentra.core.model.LiveInterface
import com.voxentra.core.model.OperatingMode
import com.voxentra.provider.mock.MockProviderAdapter
import com.voxentra.provider.mpesa.AndroidPackageOps
import com.voxentra.provider.mpesa.MpesaAdapter
import com.voxentra.provider.mpesa.MpesaInterface
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import javax.inject.Inject
import javax.inject.Singleton

/** All provider adapters. Mock and live are separate adapters and never mixed in one session. */
@Singleton
class ProviderRegistry @Inject constructor(@ApplicationContext context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ops = AndroidPackageOps(context)

    val mock: MockProviderAdapter = MockProviderAdapter.create(context, scope)
    /** Mirrors the user's accessibility-disclosure consent (set by the coordinator from settings). */
    @Volatile var assistConsent: Boolean = false
    @Volatile var liveInterface: LiveInterface = LiveInterface.AUTO

    val mpesaApp = MpesaAdapter(MpesaInterface.APP, ops, ExternalScreenObserver.signal, scope)
    val mpesaStk = MpesaAdapter(
        MpesaInterface.SIM_TOOLKIT, ops, ExternalScreenObserver.signal, scope,
        driver = AccessibilityUiDriver, assistConsent = { assistConsent },
    )

    val all: List<ProviderAdapter> get() = listOf(mock, mpesaApp, mpesaStk)

    /**
     * Live mode: the user's choice, or AUTO = SIM Toolkit when Voxentra can fill it in (fastest:
     * the user only enters the PIN), else the M-PESA app when installed, else SIM Toolkit.
     */
    fun active(mode: OperatingMode): ProviderAdapter = when (mode) {
        OperatingMode.MOCK -> mock
        OperatingMode.LIVE_HANDOFF -> when (liveInterface) {
            LiveInterface.SIM_TOOLKIT -> mpesaStk
            LiveInterface.MPESA_APP -> mpesaApp
            LiveInterface.AUTO -> when {
                mpesaStk.canAssist() -> mpesaStk
                mpesaApp.installedPackage != null -> mpesaApp
                mpesaStk.installedPackage != null -> mpesaStk
                else -> mpesaApp
            }
        }
    }
}
