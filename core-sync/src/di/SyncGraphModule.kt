package io.github.ptitjes.lava.core.di

import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.ActAsProvider
import us.tractat.kuilt.session.ActAs

@ContributesTo(CoreScope::class)
@BindingContainer
public object SyncGraphModule {
    @SingleIn(CoreScope::class)
    @Provides
    public fun provideActAsProvider(identityStore: IdentityStore): ActAsProvider = ActAsProvider {
        val persona = identityStore.getActivePersona()
        if (persona != null) {
            val personaStore = identityStore.getPersonaStore()
            if (personaStore.graph(persona.id) != null) {
                ActAs.Persona(persona, personaStore)
            } else {
                ActAs.Device
            }
        } else {
            ActAs.Device
        }
    }
}
