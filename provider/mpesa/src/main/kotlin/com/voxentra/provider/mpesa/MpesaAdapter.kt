package com.voxentra.provider.mpesa

import com.voxentra.core.interaction.AdapterResult
import com.voxentra.core.interaction.ExternalWindowSignal
import com.voxentra.core.interaction.FailureReason
import com.voxentra.core.interaction.ProviderAdapter
import com.voxentra.core.interaction.ProviderScreen
import com.voxentra.core.interaction.ScreenContext
import com.voxentra.core.model.CapabilityEvidence
import com.voxentra.core.model.CapabilityLevel
import com.voxentra.core.model.EvidenceSource
import com.voxentra.core.model.GuidanceTopic
import com.voxentra.core.model.PaymentType
import com.voxentra.core.model.ProviderCapabilities
import com.voxentra.core.model.Reply
import com.voxentra.core.model.ResolvedRecipient
import com.voxentra.core.model.TransactionDraft
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Which M-PESA consumer interface the user uses. */
enum class MpesaInterface(val id: String) { APP("mpesa-app"), SIM_TOOLKIT("mpesa-stk") }

/** Facts used to decide whether an installed package is the genuine provider (anti-spoofing). */
data class PackageTrust(
    val installer: String?,
    val debuggable: Boolean,
    /** SHA-256 of the signing certificate(s), hex, comma-separated if several. */
    val signingSha256: String?,
)

/** Platform operations the adapter needs; implemented with PackageManager in the app (testable fake here). */
interface PackageOps {
    fun isInstalled(pkg: String): Boolean
    fun hasLauncher(pkg: String): Boolean
    fun launch(pkg: String): AdapterResult
    fun trust(pkg: String): PackageTrust?
}

/**
 * Package validation policy. No provider certificate digest is published to us, so none is
 * hard-coded; instead the owner may pin the digest seen during device verification (TOFU).
 */
object PackageValidator {
    val TRUSTED_INSTALLERS = setOf("com.android.vending", "com.huawei.appmarket", "com.sec.android.app.samsungapps")

    enum class Verdict { TRUSTED_PINNED, TRUSTED_STORE, SYSTEM_COMPONENT, UNTRUSTED_DEBUGGABLE, UNTRUSTED_PIN_MISMATCH, UNTRUSTED_SOURCE, UNKNOWN }

    fun evaluate(t: PackageTrust?, pinnedSha256: String?, isSystemPackage: Boolean): Verdict = when {
        t == null -> Verdict.UNKNOWN
        t.debuggable -> Verdict.UNTRUSTED_DEBUGGABLE
        pinnedSha256 != null && t.signingSha256 != null -> if (t.signingSha256.equals(pinnedSha256, true)) Verdict.TRUSTED_PINNED else Verdict.UNTRUSTED_PIN_MISMATCH
        isSystemPackage -> Verdict.SYSTEM_COMPONENT
        t.installer in TRUSTED_INSTALLERS -> Verdict.TRUSTED_STORE
        else -> Verdict.UNTRUSTED_SOURCE
    }

    fun allowsLaunch(v: Verdict) = v in setOf(Verdict.TRUSTED_PINNED, Verdict.TRUSTED_STORE, Verdict.SYSTEM_COMPONENT)
}

/**
 * Safaricom M-PESA adapter (live mode). Evidence-based capabilities (docs/PROVIDER_CAPABILITIES.md):
 *  - GUIDED_HANDOFF: always (speaking/showing manual steps needs no provider permission).
 *  - SUPPORTED_LAUNCH: only if a candidate package is installed and exposes a launcher intent
 *    (documented Android mechanism). Package names remain UNVERIFIED until checked on a device.
 *  - PERMITTED_ASSISTED_NAVIGATION / PERMITTED_FIELD_PREPARATION: **never granted** — no provider
 *    permission or documentation exists. navigate()/prepare() therefore return NotPermitted and
 *    never touch the provider UI, regardless of what accessibility could technically see.
 * There is no deep link or payment API: none is documented, so none is invented.
 */
class MpesaAdapter(
    val variant: MpesaInterface,
    private val ops: PackageOps,
    externalSignal: StateFlow<ExternalWindowSignal>,
    scope: CoroutineScope,
    /** Owner-pinned signing digest from device verification, if any. */
    private val pinnedSha256: () -> String? = { null },
    private val candidates: List<String> = when (variant) {
        MpesaInterface.APP -> APP_PACKAGES
        MpesaInterface.SIM_TOOLKIT -> STK_PACKAGES
    },
) : ProviderAdapter {

    override val id = variant.id
    override val isSimulation = false
    override val packageNames: Set<String> = candidates.toSet()

    /** First installed candidate package, if any. */
    val installedPackage: String? get() = candidates.firstOrNull(ops::isInstalled)

    override fun capabilities(): ProviderCapabilities {
        val grants = mutableMapOf(
            CapabilityLevel.GUIDED_HANDOFF to CapabilityEvidence(
                EvidenceSource.PLATFORM_DOCUMENTATION, "Spoken/on-screen manual steps; the user operates the provider app", "2026-12-15",
            ),
        )
        val pkg = installedPackage
        if (pkg != null && ops.hasLauncher(pkg) && PackageValidator.allowsLaunch(verdict(pkg))) {
            grants[CapabilityLevel.SUPPORTED_LAUNCH] = CapabilityEvidence(
                EvidenceSource.PLATFORM_DOCUMENTATION,
                "PackageManager#getLaunchIntentForPackage($pkg) — https://developer.android.com/training/package-visibility",
                "2026-12-15",
            )
        }
        return ProviderCapabilities(id, grants)
    }

    /** STK is a platform component (system app, no store installer); the M-PESA app must come from a trusted store or match the pin. */
    fun verdict(pkg: String): PackageValidator.Verdict =
        PackageValidator.evaluate(ops.trust(pkg), pinnedSha256(), isSystemPackage = variant == MpesaInterface.SIM_TOOLKIT && ops.trust(pkg)?.installer == null)

    override val screen: StateFlow<ScreenContext> = externalSignal.map { sig ->
        val inFront = sig.packageName != null && sig.packageName in packageNames
        ScreenContext(
            providerId = id,
            screen = when {
                !inFront -> ProviderScreen.NOT_VISIBLE
                sig.sensitive -> ProviderScreen.SENSITIVE_AUTHORIZATION
                // We deliberately do not classify M-PESA screens: no automation is permitted.
                else -> ProviderScreen.UNKNOWN
            },
            foregroundPackage = sig.packageName,
            revision = sig.atMillis,
            observable = false,
        )
    }.stateIn(scope, SharingStarted.Eagerly, ScreenContext(id, ProviderScreen.NOT_VISIBLE, null, 0, false))

    override suspend fun launch(): AdapterResult {
        val pkg = installedPackage ?: return AdapterResult.Failed(FailureReason.NOT_INSTALLED)
        if (!PackageValidator.allowsLaunch(verdict(pkg))) return AdapterResult.Failed(FailureReason.WRONG_PACKAGE)
        if (!capabilities().allows(CapabilityLevel.SUPPORTED_LAUNCH)) {
            return AdapterResult.NotPermitted(CapabilityLevel.SUPPORTED_LAUNCH, guidance(GuidanceTopic.INSTALL_PROVIDER, null))
        }
        return ops.launch(pkg)
    }

    override suspend fun navigate(type: PaymentType): AdapterResult =
        AdapterResult.NotPermitted(CapabilityLevel.PERMITTED_ASSISTED_NAVIGATION, guidance(type.topic(), null))

    override suspend fun prepare(draft: TransactionDraft): AdapterResult =
        AdapterResult.NotPermitted(CapabilityLevel.PERMITTED_FIELD_PREPARATION, guidance(draft.type.topic(), draft))

    override fun guidance(topic: GuidanceTopic, draft: TransactionDraft?): List<Reply> =
        MpesaGuidance.steps(variant, topic, draft)

    override fun safeStop() = Unit // the adapter never acts inside M-PESA, so there is nothing to abort

    companion object {
        /** UNVERIFIED candidates (see docs/PROVIDER_CAPABILITIES.md §3); must match <queries>. */
        val APP_PACKAGES = listOf("com.safaricom.mpesa.lifestyle")
        val STK_PACKAGES = listOf("com.android.stk", "com.sec.android.app.stk", "com.android.stk2")
    }
}

internal fun PaymentType.topic(): GuidanceTopic = when (this) {
    PaymentType.SEND_MONEY -> GuidanceTopic.SEND_MONEY
    PaymentType.BUY_GOODS -> GuidanceTopic.BUY_GOODS
    PaymentType.PAYBILL -> GuidanceTopic.PAYBILL
    PaymentType.AIRTIME -> GuidanceTopic.AIRTIME
}

/**
 * Manual guidance. Menu labels are described generically ("the Send Money option") because exact
 * labels vary by app version and have not been verified; only masked identifiers are spoken.
 */
object MpesaGuidance {
    private fun where(v: MpesaInterface) = when (v) {
        MpesaInterface.APP -> "In the M-PESA app" to "Ndani ya programu ya M-PESA"
        MpesaInterface.SIM_TOOLKIT -> "In SIM Toolkit, open M-PESA, then" to "Ndani ya SIM Toolkit, fungua M-PESA, kisha"
    }

    private fun target(d: TransactionDraft?): Pair<String, String> = when (val r = d?.recipient) {
        is ResolvedRecipient.Phone -> "the number ending ${r.phone.lastThree} (${r.phone.masked()})" to "namba inayoishia ${r.phone.lastThree} (${r.phone.masked()})"
        ResolvedRecipient.OwnNumber -> "your own number" to "namba yako mwenyewe"
        null -> "the recipient" to "mpokeaji"
    }

    private val finalStep = Reply(
        "Check the name and amount M-PESA shows. If they are right, enter your PIN in M-PESA yourself. Voxentra stops listening now and will not see your PIN.",
        "Kagua jina na kiasi ambacho M-PESA inaonyesha. Kama ni sahihi, weka PIN yako ndani ya M-PESA wewe mwenyewe. Voxentra inaacha kusikiliza sasa na haitaona PIN yako.",
    )

    fun steps(v: MpesaInterface, topic: GuidanceTopic, d: TransactionDraft?): List<Reply> {
        val (wEn, wSw) = where(v)
        val amt = d?.amount?.display()
        return when (topic) {
            GuidanceTopic.SEND_MONEY -> {
                val (tEn, tSw) = target(d)
                listOfNotNull(
                    Reply("$wEn, choose the Send Money option.", "$wSw, chagua Tuma Pesa."),
                    Reply("Enter or pick $tEn.", "Weka au chagua $tSw."),
                    amt?.let { Reply("Enter the amount $it.", "Weka kiasi $it.") },
                    finalStep,
                )
            }
            GuidanceTopic.BUY_GOODS -> listOfNotNull(
                Reply("$wEn, choose Lipa na M-PESA, then Buy Goods (till).", "$wSw, chagua Lipa na M-PESA, kisha Buy Goods (till)."),
                d?.till?.let { Reply("Enter till number ${it.toCharArray().joinToString(" ")}.", "Weka till namba ${it.toCharArray().joinToString(" ")}.") },
                amt?.let { Reply("Enter the amount $it.", "Weka kiasi $it.") },
                finalStep,
            )
            GuidanceTopic.PAYBILL -> listOfNotNull(
                Reply("$wEn, choose Lipa na M-PESA, then Pay Bill.", "$wSw, chagua Lipa na M-PESA, kisha Pay Bill."),
                d?.businessNumber?.let { Reply("Enter business number ${it.toCharArray().joinToString(" ")}.", "Weka namba ya biashara ${it.toCharArray().joinToString(" ")}.") },
                d?.accountRef?.let { Reply("Enter account $it.", "Weka akaunti $it.") },
                amt?.let { Reply("Enter the amount $it.", "Weka kiasi $it.") },
                finalStep,
            )
            GuidanceTopic.AIRTIME -> {
                val (tEn, tSw) = target(d)
                listOfNotNull(
                    Reply("$wEn, choose the Buy Airtime option.", "$wSw, chagua Nunua Airtime."),
                    Reply("Choose $tEn.", "Chagua $tSw."),
                    amt?.let { Reply("Enter the amount $it.", "Weka kiasi $it.") },
                    finalStep,
                )
            }
            GuidanceTopic.BALANCE -> listOf(
                Reply("$wEn, open your account or balance option and enter your PIN in M-PESA.", "$wSw, fungua akaunti au salio na uweke PIN ndani ya M-PESA."),
            )
            GuidanceTopic.HISTORY -> listOf(
                Reply("$wEn, open the statement option to see official transactions.", "$wSw, fungua sehemu ya taarifa kuona miamala rasmi."),
            )
            GuidanceTopic.INSTALL_PROVIDER -> listOf(
                Reply(
                    "I can't find a supported M-PESA interface to open on this phone. Open M-PESA or SIM Toolkit yourself, and I'll guide you.",
                    "Sijapata M-PESA inayoweza kufunguliwa kwenye simu hii. Fungua M-PESA au SIM Toolkit wewe mwenyewe, nami nitakuongoza.",
                ),
            )
            GuidanceTopic.ENABLE_ACCESSIBILITY -> listOf(
                Reply("Accessibility assistance is optional and is not used for M-PESA.", "Usaidizi wa ufikivu ni hiari na hautumiki kwa M-PESA."),
            )
        }
    }
}
