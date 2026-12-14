package com.voxentra.feature.assistant

import android.content.Context
import com.voxentra.core.interaction.ExternalScreenObserver
import com.voxentra.core.interaction.ProviderAdapter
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
    val mpesaApp = MpesaAdapter(MpesaInterface.APP, ops, ExternalScreenObserver.signal, scope)
    val mpesaStk = MpesaAdapter(MpesaInterface.SIM_TOOLKIT, ops, ExternalScreenObserver.signal, scope)

    val all: List<ProviderAdapter> get() = listOf(mock, mpesaApp, mpesaStk)

    /** Live mode prefers the M-PESA app when installed, else SIM Toolkit, else the app adapter (guidance only). */
    fun active(mode: OperatingMode): ProviderAdapter = when (mode) {
        OperatingMode.MOCK -> mock
        OperatingMode.LIVE_HANDOFF -> when {
            mpesaApp.installedPackage != null -> mpesaApp
            mpesaStk.installedPackage != null -> mpesaStk
            else -> mpesaApp
        }
    }
}
