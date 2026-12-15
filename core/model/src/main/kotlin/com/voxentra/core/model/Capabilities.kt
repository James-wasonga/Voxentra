package com.voxentra.core.model

/**
 * Capability levels a provider adapter may be granted (spec §5).
 *
 * Capabilities are independent and DEFAULT DENIED: an adapter may only perform an operation
 * whose level appears in its [ProviderCapabilities.granted] set, and every grant must carry
 * documented [CapabilityEvidence]. Accessibility visibility of a screen is never, on its own,
 * evidence of permission to automate it.
 */
enum class CapabilityLevel {
    /** Nothing can be done for this provider on this device. */
    UNSUPPORTED,

    /** Voxentra speaks/shows the manual steps; the user operates the provider app. */
    GUIDED_HANDOFF,

    /** Voxentra may launch the provider's own launcher activity via a documented OS intent. */
    SUPPORTED_LAUNCH,

    /** Voxentra may move between provider screens (e.g. open "Send Money") on user request. */
    PERMITTED_ASSISTED_NAVIGATION,

    /** Voxentra may type non-secret values (recipient, amount) into provider fields. */
    PERMITTED_FIELD_PREPARATION,
}

/** Where a capability grant comes from. Only these sources are accepted. */
enum class EvidenceSource {
    /** A simulated provider fully controlled by Voxentra (mock mode only). */
    SIMULATION,

    /** A documented Android platform API (e.g. PackageManager launch intent). */
    PLATFORM_DOCUMENTATION,

    /** Written permission or official documentation from the provider. */
    PROVIDER_DOCUMENTATION,

    /** A recorded physical-device verification by the owner. Only valid together with another source for automation levels. */
    DEVICE_VERIFICATION,

    /**
     * Explicit instruction from the product owner to assist inside an interface on their own device
     * (recorded in docs/PROVIDER_CAPABILITIES.md with date and scope). Used for the SIM Toolkit agent.
     */
    OWNER_AUTHORIZATION,
}

data class CapabilityEvidence(
    val source: EvidenceSource,
    val reference: String,
    val verifiedOn: String,
)

data class ProviderCapabilities(
    val providerId: String,
    val granted: Map<CapabilityLevel, CapabilityEvidence> = emptyMap(),
) {
    /** Default deny: returns true only if [level] was explicitly granted with evidence. */
    fun allows(level: CapabilityLevel): Boolean =
        level != CapabilityLevel.UNSUPPORTED && granted.containsKey(level)

    /** Highest level granted, or [CapabilityLevel.UNSUPPORTED] if none. */
    val highest: CapabilityLevel
        get() = granted.keys.filter { it != CapabilityLevel.UNSUPPORTED }.maxOrNull() ?: CapabilityLevel.UNSUPPORTED

    companion object {
        fun none(providerId: String) = ProviderCapabilities(providerId)
    }
}
