package io.github.ptitjes.lava.core.sync

import io.github.ptitjes.lava.core.access.AccessPolicyStore
import io.github.ptitjes.lava.core.access.DelegatedScopeLevel
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.settings.SettingsStore
import io.github.ptitjes.lava.core.settings.UserProfileSettings
import us.tractat.kuilt.session.Member

internal object SyncAttributionSupport {
    suspend fun resolvePersonaDisplayName(
        personaId: String,
        identityStore: IdentityStore?,
        contactStore: ContactStore?,
        settingsStore: SettingsStore?,
        roster: List<Member> = emptyList(),
    ): String {
        val contactName =
            contactStore?.contacts?.value?.get(personaId)?.displayName?.takeIf {
                it.isNotBlank()
            }
        if (contactName != null) return contactName

        val localPersonaId =
            runSuspendCatching { identityStore?.getActivePersona()?.id?.value }.getOrNull()
                ?: identityStore?.identityState?.value?.userId
        if (personaId == localPersonaId) {
            val profileName = runSuspendCatching {
                settingsStore?.slice(UserProfileSettings.Key)?.state?.value?.displayName
            }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
            return profileName ?: "You"
        }

        val rosterName =
            roster
                .firstOrNull { it.persona?.value == personaId }
                ?.identity
                ?.displayName
                ?.takeIf { it.isNotBlank() }
        return rosterName ?: personaId
    }

    suspend fun resolveVerifiedDelegationDisplay(
        rootId: RootId,
        personaId: String,
        requiredLevel: DelegatedScopeLevel,
        accessPolicyStore: AccessPolicyStore?,
        identityStore: IdentityStore?,
        contactStore: ContactStore?,
        settingsStore: SettingsStore?,
        roster: List<Member> = emptyList(),
    ): VerifiedDelegationDisplay? {
        val attribution =
            runSuspendCatching {
                accessPolicyStore?.resolveVerifiedDelegation(
                    rootId = rootId,
                    personaId = personaId,
                    requiredLevel = requiredLevel,
                )
            }
                .getOrNull() ?: return null
        val issuerName =
            resolvePersonaDisplayName(
                personaId = attribution.issuerPersonaId,
                identityStore = identityStore,
                contactStore = contactStore,
                settingsStore = settingsStore,
                roster = roster,
            )
        return VerifiedDelegationDisplay(
            issuerPersonaId = attribution.issuerPersonaId,
            issuerDisplayName = issuerName,
        )
    }
}
