package io.github.ptitjes.lava.core.identity

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import us.tractat.kuilt.store.InMemoryDurableStore
import us.tractat.kuilt.store.StoreKey

val ContactStoreTest by testSuite {
    fun testContactCard(
        userId: String,
        displayName: String,
        rendezvousHint: String? = null,
    ): ContactCard =
        ContactCard(
            userId = userId,
            masterPublicKey = userId.encodeToByteArray(),
            displayName = displayName,
            rendezvousHint = rendezvousHint,
        )

    testSuite("Contact addition and retrieval") {
        test("adds contact card and queries it back") {
            val store = InMemoryDurableStore()
            val idStore = LavaIdentityStore(store)
            val contactStore = LavaContactStore(store, idStore)

            val card = testContactCard("alice-persona", "Alice Wonderland", rendezvousHint = "ws://localhost:8080")

            contactStore.addContact(card)

            val retrieved = contactStore.getContact("alice-persona")
            assertNotNull(retrieved)
            assertEquals("Alice Wonderland", retrieved.displayName)
            assertEquals("alice-persona", retrieved.userId)
            assertEquals(1, contactStore.trustedContacts.value.size)
            assertEquals("Alice Wonderland", contactStore.trustedContacts.value.first().displayName)

            contactStore.close()
            idStore.close()
        }

        test("adds contact card from ContactCardState") {
            val store = InMemoryDurableStore()
            val idStore = LavaIdentityStore(store)
            val contactStore = LavaContactStore(store, idStore)

            val state = ContactCardState(
                userId = "user-bob",
                displayName = "Bob",
                masterPublicKeyHex = "0102030405060708090a0b0c0d0e0f10",
                encryptionPublicKeyHex = "1122334455667788",
                rendezvousHint = "ws://bob.local:8080",
                verifiedAt = 123456789L,
            )

            contactStore.addContact(state)

            val retrieved = contactStore.getContact("user-bob")
            assertNotNull(retrieved)
            assertEquals("Bob", retrieved.displayName)
            assertEquals("0102030405060708090a0b0c0d0e0f10", retrieved.masterPublicKeyHex)
            assertEquals("1122334455667788", retrieved.encryptionPublicKeyHex)
            assertEquals(123456789L, retrieved.verifiedAt)

            contactStore.close()
            idStore.close()
        }

        test("persists contact cards to DurableStore across store restart") {
            val store = InMemoryDurableStore()
            val idStore1 = LavaIdentityStore(store)
            val contactStore1 = LavaContactStore(store, idStore1)

            contactStore1.addContact(testContactCard("alice-persona", "Alice"))
            assertNotNull(store.read(StoreKey("identity/contacts.json")))

            contactStore1.close()
            idStore1.close()

            val idStore2 = LavaIdentityStore(store)
            val contactStore2 = LavaContactStore(store, idStore2)
            contactStore2.loadContacts()

            val restored = contactStore2.getContact("alice-persona")
            assertNotNull(restored)
            assertEquals("Alice", restored.displayName)
            assertEquals(1, contactStore2.trustedContacts.value.size)

            contactStore2.close()
            idStore2.close()
        }

        test("persists lamport clock and advances correctly across store restarts") {
            val store = InMemoryDurableStore()
            val idStore1 = LavaIdentityStore(store)
            val contactStore1 = LavaContactStore(store, idStore1)

            contactStore1.addContact(testContactCard("alice-persona", "Alice Initial"))

            contactStore1.close()
            idStore1.close()

            val idStore2 = LavaIdentityStore(store)
            val contactStore2 = LavaContactStore(store, idStore2)
            contactStore2.loadContacts()

            // Update contact post-restart (advancing clock to 2L)
            contactStore2.addContact(testContactCard("alice-persona", "Alice Updated"))

            // A remote peer sends a concurrent update with timestamp 1L
            var remoteMap = us.tractat.kuilt.crdt.LWWMap.empty<String, ContactCard>()
            val staleCard = testContactCard("alice-persona", "Alice Stale Remote")
            val patch =
                remoteMap.set(
                    us.tractat.kuilt.crdt.ReplicaId("peer-remote"),
                    1L,
                    "alice-persona",
                    staleCard,
                )
            remoteMap = remoteMap.piece(patch.delta)

            // Merge: local edit at timestamp 2L must win over stale remote edit at timestamp 1L
            contactStore2.merge(remoteMap)
            val retrieved = contactStore2.getContact("alice-persona")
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

            contactStore.addContact(testContactCard("charlie-persona", "Charlie"))
            assertEquals(1, contactStore.trustedContacts.value.size)

            val removed = contactStore.removeContact("charlie-persona")
            assertTrue(removed)
            assertNull(contactStore.getContact("charlie-persona"))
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

            cs1.addContact(testContactCard("persona-a", "Peer A Contact"))
            cs2.addContact(testContactCard("persona-b", "Peer B Contact"))

            cs1.merge(cs2.contacts.value)
            cs2.merge(cs1.contacts.value)

            assertEquals(cs1.contacts.value.entries.keys, cs2.contacts.value.entries.keys)
            assertEquals(2, cs1.contacts.value.entries.size)
            assertEquals(2, cs2.contacts.value.entries.size)

            cs1.close()
            cs2.close()
            idStore1.close()
            idStore2.close()
        }
    }
}
