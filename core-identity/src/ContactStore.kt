package io.github.ptitjes.lava.core.identity

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.foundation.di.CoreLifecycle
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.storage.TypedStoreKey
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.storage.write
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.store.DurableStore

/**
 * Storage and reactive management of verified contacts ([ContactCard]s).
 *
 * Models the Peer Keyring as an immutable Quilted [LWWMap] CRDT supporting adding, removing, and
 * causally merging verified contact cards, persisted atomically to [DurableStore], and pre-seeding
 * [IdentityStore.getPersonaCache] upon import and startup.
 */
public interface ContactStore : AutoCloseable {
    override fun close() {}

    /** Reactive stream of the underlying [LWWMap] CRDT state. */
    public val contacts: StateFlow<LWWMap<String, ContactCard>>

    /** Reactive stream of [ContactCardState] items for UI / repository presentation. */
    public val trustedContacts: StateFlow<List<ContactCardState>>

    /** Verify and add or upsert a [ContactCard], pre-seeding [PersonaCache]. */
    public suspend fun addContact(contact: ContactCard)

    /** Verify and add or upsert a [ContactCardState], pre-seeding [PersonaCache]. */
    public suspend fun addContact(contact: ContactCardState)

    /** Verify and import a [ContactCard], returning failure if tampered or invalid. */
    public suspend fun importContactCard(contact: ContactCard): Result<ContactCard> =
        runSuspendCatching {
            addContact(contact)
            contact
        }

    /** Parse, verify, and import a `lava:user?...` URI or JSON payload into the keyring. */
    public suspend fun importContactCardUri(uriOrText: String): Result<ContactCard> =
        runSuspendCatching {
            val card = ContactCard.parse(uriOrText)
            addContact(card)
            card
        }

    /**
     * Export a contact's public Persona bundle ([Inception] + latest statements) from
     * [PersonaCache] so a collaborator can assist recovery on a replacement device.
     */
    public suspend fun exportContactPublicPersona(personaId: String): InceptionBundle? = null

    /** Remove a contact by Persona ID. Returns true if the contact was removed, false otherwise. */
    public suspend fun removeContact(userId: String): Boolean

    /** Retrieve a contact by Persona ID. */
    public suspend fun getContact(userId: String): ContactCard?

    /** Load contacts from the durable store. */
    public suspend fun loadContacts(): LWWMap<String, ContactCard>

    /** Causally merge a remote [LWWMap] CRDT state into this store and persist atomically. */
    public suspend fun merge(remote: LWWMap<String, ContactCard>)
}

public fun ContactStore(
    store: DurableStore,
    identityStore: IdentityStore,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
): ContactStore = LavaContactStore(store, identityStore, dispatcher)

public fun ContactStore(
    store: DurableStore,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
): ContactStore = LavaContactStore(store, dispatcher)

@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<ContactStore>())
@Inject
public class LavaContactStore(
    private val store: DurableStore,
    private val identityStore: IdentityStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    lifecycle: CoreLifecycle = CoreLifecycle(),
) : ContactStore, AutoCloseable {

    public constructor(
        store: DurableStore,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = store,
        identityStore = LavaIdentityStore(store, dispatcher),
        dispatcher = dispatcher,
    )

    private val scopeJob = SupervisorJob()
    private val scope = CoroutineScope(scopeJob + dispatcher)
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private var lamportClock = 0L

    private val _contacts = MutableStateFlow<LWWMap<String, ContactCard>>(LWWMap.empty())
    override val contacts: StateFlow<LWWMap<String, ContactCard>> = _contacts.asStateFlow()

    private val _trustedContacts = MutableStateFlow<List<ContactCardState>>(emptyList())
    override val trustedContacts: StateFlow<List<ContactCardState>> = _trustedContacts.asStateFlow()

    private var contactsLoaded = false
    private var cachedLocalDeviceId: String? = null

    init {
        lifecycle.registerCloseable {
            withContext(NonCancellable) {
                withTimeoutOrNull(1.seconds) {
                    scopeJob.cancelAndJoin()
                }
            }
            scope.cancel()
        }
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            runSuspendCatching {
                mutex.withLock {
                    ensureContactsLoadedLocked()
                }
            }
        }
    }

    private suspend fun resolveLocalDeviceId(): String {
        cachedLocalDeviceId?.let {
            return it
        }
        val id =
            runSuspendCatching { identityStore.getDeviceIdentity().didKey.value }.getOrNull()
                ?: "local-peer"
        cachedLocalDeviceId = id
        return id
    }

    private suspend fun ensureContactsLoadedLocked() {
        if (!contactsLoaded) {
            loadContactsLocked()
        }
    }

    private object ContactsKey :
        TypedStoreKey<LWWMap<String, ContactCard>>(
            "identity/contacts.json",
            LWWMap.serializer(String.serializer(), ContactCard.serializer()),
        )

    private object ContactsClockKey :
        TypedStoreKey<Long>(
            "identity/contacts_clock.json",
            Long.serializer(),
        )

    private object LegacyContactsKey :
        TypedStoreKey<List<ContactCardState>>(
            "identity/contacts.json",
            ListSerializer(ContactCardState.serializer()),
        )

    override suspend fun loadContacts(): LWWMap<String, ContactCard> =
        withContext(dispatcher) {
            mutex.withLock {
                loadContactsLocked()
            }
        }

    private suspend fun loadContactsLocked(): LWWMap<String, ContactCard> {
        var map = LWWMap.empty<String, ContactCard>()

        try {
            map = store.read(ContactsKey) ?: LWWMap.empty()
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            try {
                val legacyList = store.read(LegacyContactsKey).orEmpty()
                val localDeviceId = resolveLocalDeviceId()
                for (item in legacyList) {
                    val card = item.toCard()
                    val ts = if (item.verifiedAt > 0) item.verifiedAt else 1L
                    lamportClock = maxOf(lamportClock, ts)
                    val patch = map.set(ReplicaId(localDeviceId), ts, item.personaId, card)
                    map = map.piece(patch.delta)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                map = LWWMap.empty()
            }
        }

        val restoredClock = runSuspendCatching { store.read(ContactsClockKey) }.getOrNull() ?: 0L
        lamportClock = maxOf(lamportClock, restoredClock)

        for (card in map.entries.values) {
            preSeedContactPersonaCache(identityStore, card)
        }

        _contacts.value = map
        contactsLoaded = true
        _trustedContacts.value = map.entries.values.map { it.toState() }
        return map
    }

    override suspend fun addContact(contact: ContactCard): Unit =
        withContext(dispatcher) {
            mutex.withLock {
                ensureContactsLoadedLocked()
                require(preSeedContactPersonaCache(identityStore, contact)) {
                    "Invalid or tampered ContactCard for ${contact.personaId}"
                }
                val verifiedContact =
                    if (contact.verifiedAt > 0L) contact
                    else contact.copy(verifiedAt = Clock.System.now().toEpochMilliseconds())
                val localDeviceId = resolveLocalDeviceId()
                lamportClock++
                val patch =
                    _contacts.value.set(
                        ReplicaId(localDeviceId),
                        lamportClock,
                        verifiedContact.personaId,
                        verifiedContact,
                    )
                val updated = _contacts.value.piece(patch.delta)
                _contacts.value = updated
                _trustedContacts.value = updated.entries.values.map { it.toState() }
                store.write(ContactsKey, updated)
                store.write(ContactsClockKey, lamportClock)
            }
        }

    override suspend fun addContact(contact: ContactCardState) {
        addContact(contact.toCard())
    }

    override suspend fun exportContactPublicPersona(personaId: String): InceptionBundle? =
        withContext(dispatcher) {
            val parsedId = PersonaId.parse(personaId) ?: return@withContext null
            val personaCache = identityStore.getPersonaCache()
            val cachedGraph = personaCache.graph(parsedId)
            if (cachedGraph != null) {
                return@withContext InceptionBundle.of(cachedGraph)
            }
            val contact = getContact(personaId) ?: return@withContext null
            if (!preSeedContactPersonaCache(identityStore, contact)) return@withContext null
            val seededGraph = personaCache.graph(parsedId) ?: return@withContext null
            InceptionBundle.of(seededGraph)
        }

    override suspend fun removeContact(userId: String): Boolean =
        withContext(dispatcher) {
            mutex.withLock {
                ensureContactsLoadedLocked()
                if (_contacts.value.get(userId) == null) return@withContext false
                val localDeviceId = resolveLocalDeviceId()
                lamportClock++
                val patch = _contacts.value.remove(ReplicaId(localDeviceId), lamportClock, userId)
                val updated = _contacts.value.piece(patch.delta)
                _contacts.value = updated
                _trustedContacts.value = updated.entries.values.map { it.toState() }
                store.write(ContactsKey, updated)
                store.write(ContactsClockKey, lamportClock)
                true
            }
        }

    override suspend fun getContact(userId: String): ContactCard? =
        withContext(dispatcher) {
            mutex.withLock {
                ensureContactsLoadedLocked()
                _contacts.value.get(userId)
            }
        }

    override suspend fun merge(remote: LWWMap<String, ContactCard>): Unit =
        withContext(dispatcher) {
            mutex.withLock {
                ensureContactsLoadedLocked()
                val merged = _contacts.value.piece(remote)
                for (card in merged.entries.values) {
                    preSeedContactPersonaCache(identityStore, card)
                }
                _contacts.value = merged
                _trustedContacts.value = merged.entries.values.map { it.toState() }
                store.write(ContactsKey, merged)
                store.write(ContactsClockKey, lamportClock)
            }
        }

    override fun close() {
        scope.cancel()
    }
}

private suspend fun preSeedContactPersonaCache(
    identityStore: IdentityStore,
    card: ContactCard,
): Boolean {
    val personaCache = identityStore.getPersonaCache()
    if (!card.verify(personaCache)) return false
    val personaId = card.parsedPersonaId ?: return false
    val inception = card.toInception() ?: return false
    val mergeResult =
        personaCache.merge(
            persona = personaId,
            statements = listOf(inception),
            presenterAdmitted = true,
            now = Clock.System.now().toEpochMilliseconds(),
        )
    return mergeResult != null && mergeResult.refused.isEmpty()
}
