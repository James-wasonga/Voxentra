package com.voxentra.feature.diagnostics

/**
 * Candidate provider packages to probe. Package names are UNVERIFIED until confirmed on the
 * owner's device (see docs/PROVIDER_CAPABILITIES.md). They must also be declared in <queries>.
 */
data class ProviderCandidate(val packageName: String, val label: String)

val PROVIDER_CANDIDATES = listOf(
    ProviderCandidate("com.safaricom.mpesa.lifestyle", "M-PESA app (candidate)"),
    ProviderCandidate("com.safaricom.mysafaricom", "My Safaricom app (candidate)"),
    ProviderCandidate("com.android.stk", "SIM Toolkit (AOSP)"),
    ProviderCandidate("com.android.stk2", "SIM Toolkit SIM 2 (some devices)"),
    ProviderCandidate("com.sec.android.app.stk", "SIM Toolkit (Samsung, candidate)"),
)
