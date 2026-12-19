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
import kotlin.time.Duration.Companion.seconds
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
import us.tractat.kuilt.store.DurableStore

/**
 * Storage and reactive management of verified contacts ([ContactCard]s).
 *
 * Models the Peer Keyring as an immutable Quilted [LWWMap] CRDT supporting adding, removing, and
 * causally merging verified contact cards, persisted atomically to [DurableStore].
 */
public interface ContactStore : AutoCloseable {
    override fun close() {}

    /** Reactive stream of the underlying [LWWMap] CRDT state. */
    public val contacts: StateFlow<LWWMap<String, ContactCard>>

    /** Reactive stream of [ContactCardState] items for UI / repository presentation. */
    public val trustedContacts: StateFlow<List<ContactCardState>>

    /** Add or upsert a verified contact card. */
    public suspend fun addContact(contact: ContactCard)

    /** Add or upsert a verified contact card from its state representation. */
    public suspend fun addContact(contact: ContactCardState)

    /** Remove a contact by user ID. Returns true if the contact was removed, false otherwise. */
    public suspend fun removeContact(userId: String): Boolean

    /** Retrieve a contact by user ID. */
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
                ensureContactsLoaded()
            }
        }
    }

    private suspend fun resolveLocalDeviceId(): String {
        cachedLocalDeviceId?.let {
            return it
        }
        val id =
            runCatching {
                val keyPair = identityStore.getLocalDeviceKeyPair()
                keyPair.signingPublicKeyBytes.toHexString().take(16)
            }
                .getOrNull() ?: "local-peer"
        cachedLocalDeviceId = id
        return id
    }

    private suspend fun ensureContactsLoaded() {
        if (!contactsLoaded) {
            loadContacts()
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

    override suspend fun loadContacts(): LWWMap<String, ContactCard> = mutex.withLock {
        withContext(dispatcher) {
            var map = LWWMap.empty<String, ContactCard>()

            try {
                map = store.read(ContactsKey) ?: LWWMap.empty()
            } catch (_: Exception) {
                try {
                    val legacyList = store.read(LegacyContactsKey).orEmpty()
                    val localDeviceId = resolveLocalDeviceId()
                    for (item in legacyList) {
                        val card = item.toCard()
                        val ts = if (item.verifiedAt > 0) item.verifiedAt else 1L
                        lamportClock = maxOf(lamportClock, ts)
                        val patch = map.set(ReplicaId(localDeviceId), ts, item.userId, card)
                        map = map.piece(patch.delta)
                    }
                } catch (_: Exception) {
                    map = LWWMap.empty()
                }
            }

            val restoredClock = runCatching { store.read(ContactsClockKey) }.getOrNull() ?: 0L
            lamportClock = maxOf(lamportClock, restoredClock)

            _contacts.value = map
            contactsLoaded = true
            updateTrustedContactsState(map)
            map
        }
    }

    private fun updateTrustedContactsState(map: LWWMap<String, ContactCard>) {
        _trustedContacts.value = map.entries.values.map { it.toState() }
    }

    private suspend fun saveContactsInternal(map: LWWMap<String, ContactCard>) {
        store.write(ContactsKey, map)
        store.write(ContactsClockKey, lamportClock)
    }

    override suspend fun addContact(contact: ContactCard): Unit = mutex.withLock {
        withContext(dispatcher) {
            ensureContactsLoaded()
            val localDeviceId = resolveLocalDeviceId()
            lamportClock++
            val patch =
                _contacts.value.set(ReplicaId(localDeviceId), lamportClock, contact.userId, contact)
            val updated = _contacts.value.piece(patch.delta)
            _contacts.value = updated
            updateTrustedContactsState(updated)
            saveContactsInternal(updated)
        }
    }

    override suspend fun addContact(contact: ContactCardState) {
        addContact(contact.toCard())
    }

    override suspend fun removeContact(userId: String): Boolean = mutex.withLock {
        withContext(dispatcher) {
            ensureContactsLoaded()
            if (_contacts.value.get(userId) == null) return@withContext false
            val localDeviceId = resolveLocalDeviceId()
            lamportClock++
            val patch = _contacts.value.remove(ReplicaId(localDeviceId), lamportClock, userId)
            val updated = _contacts.value.piece(patch.delta)
            _contacts.value = updated
            updateTrustedContactsState(updated)
            saveContactsInternal(updated)
            true
        }
    }

    override suspend fun getContact(userId: String): ContactCard? {
        ensureContactsLoaded()
        return _contacts.value.get(userId)
    }

    override suspend fun merge(remote: LWWMap<String, ContactCard>): Unit = mutex.withLock {
        withContext(dispatcher) {
            ensureContactsLoaded()
            val merged = _contacts.value.piece(remote)
            _contacts.value = merged
            updateTrustedContactsState(merged)
            saveContactsInternal(merged)
        }
    }

    override fun close() {
        scope.cancel()
    }
}
