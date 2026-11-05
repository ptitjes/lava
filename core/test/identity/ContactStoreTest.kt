package io.github.ptitjes.lava.core.identity

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.ContactCardState
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.storage.StoreKey
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val ContactStoreTest by testSuite {

    testSuite("Contact addition and retrieval") {
        test("adds contact card and queries it back") {
            val store = InMemoryDurableStore()
            val idStore = LavaIdentityStore(store)
            val contactStore = LavaContactStore(store, idStore)

            val aliceKeys = UserIdentity.generate()
            val card = aliceKeys.toContactCard("Alice Wonderland", rendezvousHint = "ws://localhost:8080")

            contactStore.addContact(card)

            val retrieved = contactStore.getContact(aliceKeys.userId)
            assertNotNull(retrieved)
            assertEquals("Alice Wonderland", retrieved.displayName)
            assertEquals(aliceKeys.userId, retrieved.userId)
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

            val alice = UserIdentity.generate()
            contactStore1.addContact(alice.toContactCard("Alice"))
            val savedBytes = store.read(StoreKey("identity/contacts.json"))
            assertNotNull(savedBytes)

            contactStore1.close()
            idStore1.close()

            val idStore2 = LavaIdentityStore(store)
            val contactStore2 = LavaContactStore(store, idStore2)
            contactStore2.loadContacts()

            val restored = contactStore2.getContact(alice.userId)
            assertNotNull(restored)
            assertEquals("Alice", restored.displayName)
            assertEquals(1, contactStore2.trustedContacts.value.size)

            contactStore2.close()
            idStore2.close()
        }
    }

    testSuite("Contact removal") {
        test("removes existing contact and returns true") {
            val store = InMemoryDurableStore()
            val idStore = LavaIdentityStore(store)
            val contactStore = LavaContactStore(store, idStore)

            val user = UserIdentity.generate()
            contactStore.addContact(user.toContactCard("Charlie"))
            assertEquals(1, contactStore.trustedContacts.value.size)

            val removed = contactStore.removeContact(user.userId)
            assertTrue(removed)
            assertNull(contactStore.getContact(user.userId))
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

            val userA = UserIdentity.generate()
            val userB = UserIdentity.generate()

            cs1.addContact(userA.toContactCard("Peer A Contact"))
            cs2.addContact(userB.toContactCard("Peer B Contact"))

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
