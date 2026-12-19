package io.github.ptitjes.lava.core.identity

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.storage.PrefixedDurableStore
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import us.tractat.kuilt.identity.DeviceRank
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.Inception
import us.tractat.kuilt.identity.PersonaSealingKey
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.identity.test.FakeKeyScheme
import us.tractat.kuilt.identity.test.TestOnlyKeyScheme
import us.tractat.kuilt.identity.test.fakeKeyStore
import us.tractat.kuilt.identity.test.fakePersonaCache
import us.tractat.kuilt.identity.test.fakePersonaKeyStore
import us.tractat.kuilt.seal.SealPrivateKey
import us.tractat.kuilt.store.InMemoryDurableStore
import us.tractat.kuilt.store.StoreKey

@OptIn(TestOnlyKeyScheme::class)
val ContactStoreTest by testSuite {
    suspend fun testContactCard(
        seed: Int,
        displayName: String,
        rendezvousHint: String? = null,
    ): ContactCard {
        val personaStore = PersonaStore.open(InMemoryDurableStore(), InMemoryDeviceKeyStore())
        val persona = personaStore.mint(random = Random(seed))
        val graph = checkNotNull(personaStore.graph(persona.id))
        val inception = graph.statements.filterIsInstance<Inception>().first()
        val sealKey = SealPrivateKey.generate()
        val announcement =
            DeviceSealAnnouncement.create(
                deviceKey = persona.key,
                personaId = persona.id,
                sealPublicKey = sealKey.publicKey,
                friendlyName = "$displayName's Device",
            )
        return ContactCard.of(
            personaId = persona.id,
            inception = inception,
            displayName = displayName,
            activeDeviceSealAnnouncements = listOf(announcement),
            rendezvousHint = rendezvousHint,
        )
    }

    testSuite("Contact addition, verification, and PersonaCache pre-seeding") {
        test("adds contact card, queries it back, and pre-seeds PersonaCache") {
            val store = InMemoryDurableStore()
            val idStore = LavaIdentityStore(store)
            val contactStore = LavaContactStore(store, idStore)

            val card = testContactCard(101, "Alice Wonderland", rendezvousHint = "ws://localhost:8080")

            contactStore.addContact(card)

            val retrieved = contactStore.getContact(card.personaId)
            assertNotNull(retrieved)
            assertEquals("Alice Wonderland", retrieved.displayName)
            assertEquals(card.personaId, retrieved.personaId)
            assertEquals(1, contactStore.trustedContacts.value.size)
            assertEquals("Alice Wonderland", contactStore.trustedContacts.value.first().displayName)

            val cachedGraph = idStore.getPersonaCache().graph(card.parsedPersonaId!!)
            assertNotNull(cachedGraph, "Importing ContactCard must pre-seed PersonaCache")
            assertEquals(card.parsedPersonaId, cachedGraph.persona)

            contactStore.close()
            idStore.close()
        }

        test("rejects tampered contact card and forged device seal announcement") {
            val store = InMemoryDurableStore()
            val idStore = LavaIdentityStore(store)
            val contactStore = LavaContactStore(store, idStore)

            val cardAlice = testContactCard(102, "Alice")
            val cardBob = testContactCard(103, "Bob")

            // Mismatched PersonaId
            assertFailsWith<IllegalArgumentException> {
                contactStore.addContact(cardAlice.copy(personaId = cardBob.personaId))
            }

            // Forged announcement
            val forgedResult =
                contactStore.importContactCard(
                    cardAlice.copy(activeDeviceSealAnnouncements = cardBob.activeDeviceSealAnnouncements),
                )
            assertTrue(forgedResult.isFailure)
            assertNull(contactStore.getContact(cardAlice.personaId))
            assertNull(idStore.getPersonaCache().graph(cardAlice.parsedPersonaId!!))

            contactStore.close()
            idStore.close()
        }

        test("adds contact card from ContactCardState and URI") {
            val store = InMemoryDurableStore()
            val idStore = LavaIdentityStore(store)
            val contactStore = LavaContactStore(store, idStore)

            val bobCard = testContactCard(104, "Bob", rendezvousHint = "ws://bob.local:8080")
            val state = bobCard.toState().copy(verifiedAt = 123456789L)

            contactStore.addContact(state)

            val retrieved = contactStore.getContact(bobCard.personaId)
            assertNotNull(retrieved)
            assertEquals("Bob", retrieved.displayName)
            assertEquals(bobCard.compactInceptionHex, retrieved.compactInceptionHex)
            assertEquals(123456789L, retrieved.verifiedAt)

            val carolCard = testContactCard(105, "Carol")
            val imported = contactStore.importContactCardUri(carolCard.toUri())
            assertTrue(imported.isSuccess)
            assertNotNull(contactStore.getContact(carolCard.personaId))

            contactStore.close()
            idStore.close()
        }

        test("persists contact cards to DurableStore across store restart and re-seeds PersonaCache") {
            val store = InMemoryDurableStore()
            val idStore1 = LavaIdentityStore(store)
            val contactStore1 = LavaContactStore(store, idStore1)

            val aliceCard = testContactCard(106, "Alice")
            contactStore1.addContact(aliceCard)
            assertNotNull(store.read(StoreKey("identity/contacts.json")))

            contactStore1.close()
            idStore1.close()

            val idStore2 = LavaIdentityStore(store)
            val contactStore2 = LavaContactStore(store, idStore2)
            contactStore2.loadContacts()

            val restored = contactStore2.getContact(aliceCard.personaId)
            assertNotNull(restored)
            assertEquals("Alice", restored.displayName)
            assertEquals(1, contactStore2.trustedContacts.value.size)
            assertNotNull(idStore2.getPersonaCache().graph(aliceCard.parsedPersonaId!!))

            contactStore2.close()
            idStore2.close()
        }

        test("persists lamport clock and advances correctly across store restarts") {
            val store = InMemoryDurableStore()
            val idStore1 = LavaIdentityStore(store)
            val contactStore1 = LavaContactStore(store, idStore1)

            val aliceInitial = testContactCard(107, "Alice Initial")
            contactStore1.addContact(aliceInitial)

            contactStore1.close()
            idStore1.close()

            val idStore2 = LavaIdentityStore(store)
            val contactStore2 = LavaContactStore(store, idStore2)
            contactStore2.loadContacts()

            // Update contact post-restart (advancing clock to 2L)
            contactStore2.addContact(aliceInitial.copy(displayName = "Alice Updated"))

            // A remote peer sends a concurrent update with timestamp 1L
            var remoteMap = us.tractat.kuilt.crdt.LWWMap.empty<String, ContactCard>()
            val staleCard = aliceInitial.copy(displayName = "Alice Stale Remote")
            val patch =
                remoteMap.set(
                    us.tractat.kuilt.crdt.ReplicaId("peer-remote"),
                    1L,
                    aliceInitial.personaId,
                    staleCard,
                )
            remoteMap = remoteMap.piece(patch.delta)

            // Merge: local edit at timestamp 2L must win over stale remote edit at timestamp 1L
            contactStore2.merge(remoteMap)
            val retrieved = contactStore2.getContact(aliceInitial.personaId)
            assertNotNull(retrieved)
            assertEquals("Alice Updated", retrieved.displayName)

            contactStore2.close()
            idStore2.close()
        }
    }

    testSuite("Contact removal") {
        test("removes existing contact and returns true") {
            val store = InMemoryDurableStore()
            val idStore = LavaIdentityStore(store)
            val contactStore = LavaContactStore(store, idStore)

            val charlie = testContactCard(108, "Charlie")
            contactStore.addContact(charlie)
            assertEquals(1, contactStore.trustedContacts.value.size)

            val removed = contactStore.removeContact(charlie.personaId)
            assertTrue(removed)
            assertNull(contactStore.getContact(charlie.personaId))
            assertTrue(contactStore.trustedContacts.value.isEmpty())

            contactStore.close()
            idStore.close()
        }

        test("removing non-existent contact returns false") {
            val store = InMemoryDurableStore()
            val idStore = LavaIdentityStore(store)
            val contactStore = LavaContactStore(store, idStore)

            val removed = contactStore.removeContact("nonexistent")
            assertFalse(removed)

            contactStore.close()
            idStore.close()
        }
    }

    testSuite("CRDT causal merging") {
        test("merges remote contacts deterministically") {
            val store1 = InMemoryDurableStore()
            val idStore1 = LavaIdentityStore(store1)
            val cs1 = LavaContactStore(store1, idStore1)
            cs1.loadContacts()

            val store2 = InMemoryDurableStore()
            val idStore2 = LavaIdentityStore(store2)
            val cs2 = LavaContactStore(store2, idStore2)
            cs2.loadContacts()

            val cardA = testContactCard(109, "Peer A Contact")
            val cardB = testContactCard(110, "Peer B Contact")
            cs1.addContact(cardA)
            cs2.addContact(cardB)

            cs1.merge(cs2.contacts.value)
            cs2.merge(cs1.contacts.value)

            assertEquals(cs1.contacts.value.entries.keys, cs2.contacts.value.entries.keys)
            assertEquals(2, cs1.contacts.value.entries.size)
            assertEquals(2, cs2.contacts.value.entries.size)
            assertNotNull(idStore1.getPersonaCache().graph(cardB.parsedPersonaId!!))
            assertNotNull(idStore2.getPersonaCache().graph(cardA.parsedPersonaId!!))

            cs1.close()
            cs2.close()
            idStore1.close()
            idStore2.close()
        }
    }

    testSuite("PersonaCache export with kuilt-identity-test fakes") {
        test("exports collaborator public Persona bundle from fakePersonaCache populated by fakePersonaKeyStore") {
            val scheme = FakeKeyScheme(Random(202))
            val store = InMemoryDurableStore()
            val localKeyStore = fakePersonaKeyStore(scheme)
            val personaStore = PersonaStore.open(PrefixedDurableStore(store), localKeyStore)
            val personaCache = fakePersonaCache(bound = 128, scheme = scheme)
            val idStore =
                LavaIdentityStore(
                    store = store,
                    deviceKeyStore = localKeyStore,
                    dispatcher = Dispatchers.Default,
                    providedPersonaStore = personaStore,
                    providedPersonaCache = personaCache,
                )
            val contactStore = LavaContactStore(store, idStore)

            val collabKeyStore = fakeKeyStore(1, scheme)
            val collabPersonaStore = PersonaStore.open(InMemoryDurableStore(), collabKeyStore)
            val collabPersona = collabPersonaStore.mint(random = Random(203))
            val collabSecondKey = fakeKeyStore(2, scheme).newPersonaKey()
            collabPersonaStore.endorse(
                persona = collabPersona.id,
                by = collabPersona.key,
                key = collabSecondKey.id,
                sealingKey = PersonaSealingKey(collabSecondKey.sealingKey.compressedPoint()),
                rank = DeviceRank.Trusted,
            )
            val collabGraph = checkNotNull(collabPersonaStore.graph(collabPersona.id))
            personaCache.merge(
                persona = collabPersona.id,
                statements = collabGraph.statements,
                presenterAdmitted = true,
                now = 1L,
            )

            val exported = contactStore.exportContactPublicPersona(collabPersona.id.value)
            assertNotNull(exported)
            assertEquals(collabPersona.id.value, exported.personaId)
            assertEquals(collabGraph.statements.size, exported.toStatements().size)

            contactStore.close()
            idStore.close()
        }
    }
}
