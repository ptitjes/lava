package io.github.ptitjes.lava.core.sync

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.access.LavaAccessPolicyStore
import io.github.ptitjes.lava.core.access.LavaInviteService
import io.github.ptitjes.lava.core.access.LavaKeyManagementService
import io.github.ptitjes.lava.core.document.LavaDocumentStore
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.sync.CausalWatermark
import io.github.ptitjes.lava.core.identity.EnrolledDevice
import io.github.ptitjes.lava.core.identity.LavaDeviceRegistryStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.settings.LavaSettingsStore
import io.github.ptitjes.lava.core.settings.SettingsKey
import io.github.ptitjes.lava.core.settings.SettingsScopePolicy
import io.github.ptitjes.lava.core.tree.LavaTreeStore
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.store.InMemoryDurableStore

@Serializable
private data class TestEditorSettings(
    val tabSize: Int = 4,
    val wordWrap: Boolean = true,
)

private val TestEditorSettingsKey =
    SettingsKey(
        name = "editor",
        serializer = TestEditorSettings.serializer(),
        defaultValue = TestEditorSettings(),
        scopePolicy = SettingsScopePolicy.User,
    )

val NonDocumentEntityBindingSliceTest by testSuite {
    testSuite("TreeEntityBinding full-state fallback and convergence") {
        test("returns null from encodeSliceSince so KeyedQuilter truthfully sends full state") {
            val storeA = InMemoryDurableStore()
            val treeA = LavaTreeStore(storeA, peerId = ReplicaId("peer-tree-a"))
            val docA = LavaDocumentStore(storeA)
            val providerA = UserSyncEntityProvider(documentStore = docA, treeStore = treeA)

            val rootId = RootId("root-tree-1")
            treeA.createRoot("Personal Root", rootId = rootId)
            treeA.createFolder(rootId, "Folder 1")

            providerA.refreshSummaries()
            val summariesA = providerA.listSummaries()
            val treeSummaryA = assertNotNull(summariesA[UserSyncKey.Root.Tree(rootId)])
            assertTrue(treeSummaryA.watermark.delivered.entries.isNotEmpty())
            assertNotEquals(0L, treeSummaryA.stateRoot)
            assertEquals(treeSummaryA.watermark.stateRoot(), treeSummaryA.stateRoot)

            val bindingA = assertNotNull(providerA.openBinding(UserSyncKey.Root.Tree(rootId)))

            // TreeState wraps MovableTree (private log) + LWWMap (no causal dots), so slicing returns null
            assertNull(bindingA.encodeSliceSince(CausalWatermark()))
            assertNull(bindingA.encodeSliceSince(treeSummaryA.watermark))

            treeA.close()
            docA.close()
        }

        test("convergence: encodeFullState merge produces identical tree state across peers") {
            val rootId = RootId("root-tree-conv")

            val storeA = InMemoryDurableStore()
            val treeA = LavaTreeStore(storeA, peerId = ReplicaId("peer-tree-a"))
            val docA = LavaDocumentStore(storeA)
            val providerA = UserSyncEntityProvider(documentStore = docA, treeStore = treeA)

            val storeB = InMemoryDurableStore()
            val treeB = LavaTreeStore(storeB, peerId = ReplicaId("peer-tree-b"))
            val docB = LavaDocumentStore(storeB)
            val providerB = UserSyncEntityProvider(documentStore = docB, treeStore = treeB)

            treeA.createRoot("Personal", rootId = rootId)
            val folder1 = treeA.createFolder(rootId, "Folder 1")
            treeA.createFolder(rootId, "Folder 2", parentFolderId = folder1.nodeId)
            treeA.renameRoot(rootId, "Personal Renamed")
            providerA.refreshSummaries()

            val bindingA = assertNotNull(providerA.openBinding(UserSyncKey.Root.Tree(rootId)))
            val fullBytes = bindingA.encodeFullState()
            val bindingB = assertNotNull(providerB.openBinding(UserSyncKey.Root.Tree(rootId)))
            val outcomeB = bindingB.decodeAndMerge(fullBytes)
            assertTrue(outcomeB.changed)

            val nodesA = treeA.observeTree(rootId).first()
            val nodesB = treeB.observeTree(rootId).first()

            assertEquals(nodesA.map { it.name }, nodesB.map { it.name })
            assertEquals(nodesA.map { it.nodeId }, nodesB.map { it.nodeId })
            assertEquals(bindingA.summary(), bindingB.summary())

            treeA.close()
            treeB.close()
            docA.close()
            docB.close()
        }
    }

    testSuite("LwwMapEntityBinding (Catalog, Devices, Contacts) hashing and fallback") {
        test("populates canonical 64-bit compactDigest and matches between summary and refreshSummaries") {
            val storeA = InMemoryDurableStore()
            val idA = LavaIdentityStore(storeA)
            val treeA = LavaTreeStore(storeA, peerId = ReplicaId("peer-lww-a"))
            val docA = LavaDocumentStore(storeA)
            val devA = LavaDeviceRegistryStore(storeA, idA)
            val providerA =
                UserSyncEntityProvider(
                    documentStore = docA,
                    treeStore = treeA,
                    deviceRegistryStore = devA,
                )

            treeA.createRoot("Personal Root 1")
            devA.enrollDevice(EnrolledDevice(deviceId = "dev-1", deviceName = "Device 1"))

            providerA.refreshSummaries()
            val summaries = providerA.listSummaries()

            val catSummary = assertNotNull(summaries[UserSyncKey.Catalog])
            assertNotEquals(0L, catSummary.watermark.compactDigest)
            assertEquals(catSummary.watermark.stateRoot(), catSummary.stateRoot)

            val devSummary = assertNotNull(summaries[UserSyncKey.Devices])
            assertNotEquals(0L, devSummary.watermark.compactDigest)
            assertEquals(devSummary.watermark.stateRoot(), devSummary.stateRoot)

            val devBinding = assertNotNull(providerA.openBinding(UserSyncKey.Devices))
            devBinding.encodeFullState()
            assertEquals(devSummary, devBinding.summary())
            assertNull(devBinding.encodeSliceSince(CausalWatermark()))
            assertNull(
                devBinding.encodeSliceSince(
                    CausalWatermark(delivered = VersionVector(mapOf(ReplicaId("peer-1") to 1L))),
                ),
            )

            treeA.close()
            docA.close()
            idA.close()
        }

        test("convergence: canonical compactDigest matches across peers after merge") {
            val storeA = InMemoryDurableStore()
            val idA = LavaIdentityStore(storeA)
            val devA = LavaDeviceRegistryStore(storeA, idA)
            val providerA =
                UserSyncEntityProvider(
                    documentStore = LavaDocumentStore(storeA),
                    treeStore = LavaTreeStore(storeA),
                    deviceRegistryStore = devA,
                )

            val storeB = InMemoryDurableStore()
            val idB = LavaIdentityStore(storeB)
            val devB = LavaDeviceRegistryStore(storeB, idB)
            val providerB =
                UserSyncEntityProvider(
                    documentStore = LavaDocumentStore(storeB),
                    treeStore = LavaTreeStore(storeB),
                    deviceRegistryStore = devB,
                )

            devA.enrollDevice(EnrolledDevice(deviceId = "dev-1", deviceName = "Laptop"))
            devA.enrollDevice(EnrolledDevice(deviceId = "dev-2", deviceName = "Phone"))
            providerA.refreshSummaries()

            val bindingA = assertNotNull(providerA.openBinding(UserSyncKey.Devices))
            val fullBytes = bindingA.encodeFullState()

            val bindingB = assertNotNull(providerB.openBinding(UserSyncKey.Devices))
            val outcomeB = bindingB.decodeAndMerge(fullBytes)
            assertTrue(outcomeB.changed)

            // Merge B back to A so both peers hold the union (including each peer's auto-enrolled local device)
            val backBytes = bindingB.encodeFullState()
            bindingA.decodeAndMerge(backBytes)

            providerA.refreshSummaries()
            providerB.refreshSummaries()

            assertEquals(devA.devices.value.get("dev-1"), devB.devices.value.get("dev-1"))
            assertEquals(devA.devices.value.get("dev-2"), devB.devices.value.get("dev-2"))
            assertEquals(devA.devices.value, devB.devices.value)
            assertEquals(bindingA.summary(), providerA.listSummaries()[UserSyncKey.Devices])
            assertEquals(bindingB.summary(), providerB.listSummaries()[UserSyncKey.Devices])
            assertEquals(
                providerA.listSummaries()[UserSyncKey.Devices],
                providerB.listSummaries()[UserSyncKey.Devices],
            )

            idA.close()
            idB.close()
        }
    }

    testSuite("PolicyEntityBinding canonical hashing and fallback") {
        test("populates canonical 64-bit compactDigest and returns null from encodeSliceSince") {
            val rootId = RootId("root-policy-1")
            val store = InMemoryDurableStore()
            val idStore = LavaIdentityStore(store)
            val keyMgmt = LavaKeyManagementService(store, idStore)
            val accessStore =
                LavaAccessPolicyStore(
                    store = store,
                    keyManagementService = keyMgmt,
                    inviteService = LavaInviteService(),
                    identityStore = idStore,
                    revocationList = RevocationList.inMemory(),
                )
            val treeStore = LavaTreeStore(store)
            val docStore = LavaDocumentStore(store)

            val provider =
                RootSyncEntityProvider(
                    rootId = rootId,
                    documentStore = docStore,
                    treeStore = treeStore,
                    accessPolicyStore = accessStore,
                    keyManagementService = keyMgmt,
                    identityStore = idStore,
                )

            accessStore.grantAccess(rootId, "user-alice", AccessRole.Owner)
            accessStore.grantAccess(rootId, "user-bob", AccessRole.Editor)

            provider.refreshSummaries()
            val summaries = provider.listSummaries()
            val policySummary = assertNotNull(summaries[RootSyncKey.Policy])
            assertNotEquals(0L, policySummary.watermark.compactDigest)
            assertEquals(policySummary.watermark.stateRoot(), policySummary.stateRoot)

            val binding = assertNotNull(provider.openBinding(RootSyncKey.Policy))
            binding.encodeFullState()
            assertEquals(policySummary, binding.summary())
            assertNull(binding.encodeSliceSince(CausalWatermark()))
            assertNull(
                binding.encodeSliceSince(
                    CausalWatermark(delivered = VersionVector(mapOf(ReplicaId("peer-1") to 1L))),
                ),
            )

            accessStore.close()
            idStore.close()
            treeStore.close()
            docStore.close()
        }

        test("convergence: canonical compactDigest matches across peers after merge") {
            val rootId = RootId("root-policy-conv")

            fun createPeer(store: InMemoryDurableStore): Triple<LavaAccessPolicyStore, RootSyncEntityProvider, LavaIdentityStore> {
                val id = LavaIdentityStore(store)
                val keyMgmt = LavaKeyManagementService(store, id)
                val access =
                    LavaAccessPolicyStore(
                        store = store,
                        keyManagementService = keyMgmt,
                        inviteService = LavaInviteService(),
                        identityStore = id,
                        revocationList = RevocationList.inMemory(),
                    )
                val tree = LavaTreeStore(store)
                val doc = LavaDocumentStore(store)
                val prov =
                    RootSyncEntityProvider(
                        rootId = rootId,
                        documentStore = doc,
                        treeStore = tree,
                        accessPolicyStore = access,
                        keyManagementService = keyMgmt,
                        identityStore = id,
                    )
                return Triple(access, prov, id)
            }

            val storeA = InMemoryDurableStore()
            val (accessA, provA, idA) = createPeer(storeA)

            val storeB = InMemoryDurableStore()
            val (accessB, provB, idB) = createPeer(storeB)

            accessA.grantAccess(rootId, "user-alice", AccessRole.Owner)
            accessA.grantAccess(rootId, "user-bob", AccessRole.Viewer)
            provA.refreshSummaries()

            val bindA = assertNotNull(provA.openBinding(RootSyncKey.Policy))
            val fullBytes = bindA.encodeFullState()

            val bindB = assertNotNull(provB.openBinding(RootSyncKey.Policy))
            val outcomeB = bindB.decodeAndMerge(fullBytes)
            assertTrue(outcomeB.changed)
            provB.refreshSummaries()

            // A third peer C merging the exact same verified policy from B must compute the identical canonical compactDigest
            val storeC = InMemoryDurableStore()
            val (_, provC, idC) = createPeer(storeC)
            val bindC = assertNotNull(provC.openBinding(RootSyncKey.Policy))
            bindC.decodeAndMerge(bindB.encodeFullState())
            provC.refreshSummaries()

            val polA = assertNotNull(accessA.getAccessPolicy(rootId))
            val polB = assertNotNull(accessB.getAccessPolicy(rootId))

            assertEquals(polA.members.entries, polB.members.entries)
            assertEquals(bindA.summary(), provA.listSummaries()[RootSyncKey.Policy])
            assertEquals(bindB.summary(), provB.listSummaries()[RootSyncKey.Policy])
            assertEquals(bindB.summary(), bindC.summary())
            assertEquals(
                provB.listSummaries()[RootSyncKey.Policy],
                provC.listSummaries()[RootSyncKey.Policy],
            )

            accessA.close()
            accessB.close()
            idA.close()
            idB.close()
            idC.close()
        }
    }

    testSuite("SettingsEntityBinding canonical hashing and fallback") {
        test("populates canonical 64-bit compactDigest and returns null from encodeSliceSince") {
            val store = InMemoryDurableStore()
            val id = LavaIdentityStore(store)
            val settings = LavaSettingsStore(store, id)
            val provider =
                UserSyncEntityProvider(
                    documentStore = LavaDocumentStore(store),
                    treeStore = LavaTreeStore(store),
                    settingsStore = settings,
                )

            val slice = settings.slice(TestEditorSettingsKey)
            slice.update { it.copy(tabSize = 2, wordWrap = false) }

            provider.refreshSummaries()
            val summaries = provider.listSummaries()
            val settingsSummary = assertNotNull(summaries[UserSyncKey.Settings])
            assertNotEquals(0L, settingsSummary.watermark.compactDigest)
            assertEquals(settingsSummary.watermark.stateRoot(), settingsSummary.stateRoot)

            val binding = assertNotNull(provider.openBinding(UserSyncKey.Settings))
            binding.encodeFullState()
            assertEquals(settingsSummary, binding.summary())
            assertNull(binding.encodeSliceSince(CausalWatermark()))
            assertNull(
                binding.encodeSliceSince(
                    CausalWatermark(delivered = VersionVector(mapOf(ReplicaId("peer-1") to 1L))),
                ),
            )

            settings.close()
            id.close()
        }

        test("convergence: encodeFullState merge produces identical settings state and compactDigest") {
            val storeA = InMemoryDurableStore()
            val idA = LavaIdentityStore(storeA)
            val settingsA = LavaSettingsStore(storeA, idA)
            val provA =
                UserSyncEntityProvider(
                    documentStore = LavaDocumentStore(storeA),
                    treeStore = LavaTreeStore(storeA),
                    settingsStore = settingsA,
                )

            val storeB = InMemoryDurableStore()
            val idB = LavaIdentityStore(storeB)
            val settingsB = LavaSettingsStore(storeB, idB)
            val provB =
                UserSyncEntityProvider(
                    documentStore = LavaDocumentStore(storeB),
                    treeStore = LavaTreeStore(storeB),
                    settingsStore = settingsB,
                )

            val sliceA = settingsA.slice(TestEditorSettingsKey)
            sliceA.update { it.copy(tabSize = 2, wordWrap = false) }
            provA.refreshSummaries()

            val bindA = assertNotNull(provA.openBinding(UserSyncKey.Settings))
            val fullBytes = bindA.encodeFullState()

            val bindB = assertNotNull(provB.openBinding(UserSyncKey.Settings))
            val outcomeB = bindB.decodeAndMerge(fullBytes)
            assertTrue(outcomeB.changed)
            val noopOutcome = bindB.decodeAndMerge(fullBytes)
            assertEquals(false, noopOutcome.changed)
            provB.refreshSummaries()

            val sliceB = settingsB.slice(TestEditorSettingsKey)
            assertEquals(2, sliceB.state.first { it.tabSize == 2 }.tabSize)
            assertEquals(false, sliceB.state.value.wordWrap)
            assertEquals(bindA.summary(), bindB.summary())
            assertEquals(
                provA.listSummaries()[UserSyncKey.Settings],
                provB.listSummaries()[UserSyncKey.Settings],
            )

            settingsA.close()
            settingsB.close()
            idA.close()
            idB.close()
        }
    }
}
