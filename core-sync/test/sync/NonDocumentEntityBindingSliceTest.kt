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
    testSuite("TreeEntityBinding slicing and convergence") {
        test("returns incremental slice with valid prior watermark, falls back to full state when empty") {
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

            // 1. Empty watermark falls back to full state (returns null)
            val emptySlice = bindingA.encodeSliceSince(CausalWatermark())
            assertNull(emptySlice, "Empty watermark must return null to trigger full state fallback")

            // 2. Prior watermark returns an incremental slice
            val priorWm = treeSummaryA.watermark
            treeA.createFolder(rootId, "Folder 2")
            val validSlice = bindingA.encodeSliceSince(priorWm)
            assertNotNull(validSlice, "Non-empty prior watermark within bounds must return slice bytes")

            treeA.close()
            docA.close()
        }

        test("convergence: slice merge produces identical tree state to full state merge") {
            val rootId = RootId("root-tree-conv")

            val storeA = InMemoryDurableStore()
            val treeA = LavaTreeStore(storeA, peerId = ReplicaId("peer-tree-a"))
            val docA = LavaDocumentStore(storeA)
            val providerA = UserSyncEntityProvider(documentStore = docA, treeStore = treeA)

            val storeB = InMemoryDurableStore()
            val treeB = LavaTreeStore(storeB, peerId = ReplicaId("peer-tree-b"))
            val docB = LavaDocumentStore(storeB)
            val providerB = UserSyncEntityProvider(documentStore = docB, treeStore = treeB)

            val storeC = InMemoryDurableStore()
            val treeC = LavaTreeStore(storeC, peerId = ReplicaId("peer-tree-c"))
            val docC = LavaDocumentStore(storeC)
            val providerC = UserSyncEntityProvider(documentStore = docC, treeStore = treeC)

            // Initial state on A
            treeA.createRoot("Personal", rootId = rootId)
            val folder1 = treeA.createFolder(rootId, "Folder 1")
            providerA.refreshSummaries()

            // B syncs initial state via full state
            val bindingA1 = assertNotNull(providerA.openBinding(UserSyncKey.Root.Tree(rootId)))
            val fullInitial = bindingA1.encodeFullState()
            val bindingB1 = assertNotNull(providerB.openBinding(UserSyncKey.Root.Tree(rootId)))
            bindingB1.decodeAndMerge(fullInitial)
            providerB.refreshSummaries()
            val wmB = assertNotNull(providerB.listSummaries()[UserSyncKey.Root.Tree(rootId)]).watermark

            // A adds more mutations
            treeA.createFolder(rootId, "Folder 2", parentFolderId = folder1.nodeId)
            treeA.renameRoot(rootId, "Personal Renamed")
            providerA.refreshSummaries()

            // A produces slice for B since wmB
            val bindingA2 = assertNotNull(providerA.openBinding(UserSyncKey.Root.Tree(rootId)))
            val sliceForB = assertNotNull(bindingA2.encodeSliceSince(wmB))

            // B decodes and merges slice
            val bindingB2 = assertNotNull(providerB.openBinding(UserSyncKey.Root.Tree(rootId)))
            val outcomeB = bindingB2.decodeAndMerge(sliceForB)
            assertTrue(outcomeB.changed)

            // C starts empty and merges full state from A
            val fullFinal = bindingA2.encodeFullState()
            val bindingC = assertNotNull(providerC.openBinding(UserSyncKey.Root.Tree(rootId)))
            bindingC.decodeAndMerge(fullFinal)

            // B and C must converge to identical tree nodes
            val nodesA = treeA.observeTree(rootId).first()
            val nodesB = treeB.observeTree(rootId).first()
            val nodesC = treeC.observeTree(rootId).first()

            assertEquals(nodesA.map { it.name }, nodesB.map { it.name })
            assertEquals(nodesA.map { it.name }, nodesC.map { it.name })
            assertEquals(nodesB.map { it.nodeId }, nodesC.map { it.nodeId })

            treeA.close()
            treeB.close()
            treeC.close()
            docA.close()
            docB.close()
            docC.close()
        }
    }

    testSuite("LwwMapEntityBinding (Catalog, Devices, Contacts) slicing and convergence") {
        test("populates CausalWatermark and stateRoot in UserSyncEntityProvider summaries") {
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
            assertEquals(catSummary.watermark.stateRoot(), catSummary.stateRoot)

            val devSummary = assertNotNull(summaries[UserSyncKey.Devices])
            assertEquals(devSummary.watermark.stateRoot(), devSummary.stateRoot)

            treeA.close()
            docA.close()
            idA.close()
        }

        test("convergence: slice merge on LWWMap produces identical state to full state merge") {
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

            val storeC = InMemoryDurableStore()
            val idC = LavaIdentityStore(storeC)
            val devC = LavaDeviceRegistryStore(storeC, idC)
            val providerC =
                UserSyncEntityProvider(
                    documentStore = LavaDocumentStore(storeC),
                    treeStore = LavaTreeStore(storeC),
                    deviceRegistryStore = devC,
                )

            devA.enrollDevice(EnrolledDevice(deviceId = "dev-1", deviceName = "Laptop"))
            providerA.refreshSummaries()

            val bindingA1 = assertNotNull(providerA.openBinding(UserSyncKey.Devices))

            // Empty watermark fallback check
            assertNull(bindingA1.encodeSliceSince(CausalWatermark()))

            // A adds another device
            devA.enrollDevice(EnrolledDevice(deviceId = "dev-2", deviceName = "Phone"))
            providerA.refreshSummaries()

            // Non-empty prior watermark receives slice
            val priorWatermark = CausalWatermark(delivered = VersionVector(mapOf(ReplicaId("peer-1") to 1L)))
            val bindingA2 = assertNotNull(providerA.openBinding(UserSyncKey.Devices))
            val sliceForB = assertNotNull(bindingA2.encodeSliceSince(priorWatermark))

            val bindingB2 = assertNotNull(providerB.openBinding(UserSyncKey.Devices))
            bindingB2.decodeAndMerge(sliceForB)

            // C merges full state
            val bindingC = assertNotNull(providerC.openBinding(UserSyncKey.Devices))
            bindingC.decodeAndMerge(bindingA2.encodeFullState())

            assertEquals(devA.devices.value.get("dev-1"), devB.devices.value.get("dev-1"))
            assertEquals(devA.devices.value.get("dev-2"), devB.devices.value.get("dev-2"))
            assertEquals(devA.devices.value.get("dev-1"), devC.devices.value.get("dev-1"))
            assertEquals(devA.devices.value.get("dev-2"), devC.devices.value.get("dev-2"))

            idA.close()
            idB.close()
            idC.close()
        }
    }

    testSuite("PolicyEntityBinding slicing and convergence") {
        test("populates CausalWatermark and stateRoot in RootSyncEntityProvider summaries") {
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
            assertEquals(policySummary.watermark.stateRoot(), policySummary.stateRoot)

            val binding = assertNotNull(provider.openBinding(RootSyncKey.Policy))
            assertNull(binding.encodeSliceSince(CausalWatermark()))

            val priorWm = CausalWatermark(delivered = VersionVector(mapOf(ReplicaId("peer-1") to 1L)))
            val slice = binding.encodeSliceSince(priorWm)
            assertNotNull(slice)

            accessStore.close()
            idStore.close()
            treeStore.close()
            docStore.close()
        }

        test("convergence: slice merge on PolicyEntityBinding produces identical policy to full state merge") {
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

            val storeC = InMemoryDurableStore()
            val (accessC, provC, idC) = createPeer(storeC)

            accessA.grantAccess(rootId, "user-alice", AccessRole.Owner)
            accessA.grantAccess(rootId, "user-bob", AccessRole.Viewer)
            provA.refreshSummaries()

            val bindA2 = assertNotNull(provA.openBinding(RootSyncKey.Policy))
            val priorWm = CausalWatermark(delivered = VersionVector(mapOf(ReplicaId("peer-1") to 1L)))
            val sliceForB = assertNotNull(bindA2.encodeSliceSince(priorWm))

            val bindB2 = assertNotNull(provB.openBinding(RootSyncKey.Policy))
            val outcomeB = bindB2.decodeAndMerge(sliceForB)
            assertTrue(outcomeB.changed)

            // C merges full state
            val bindC = assertNotNull(provC.openBinding(RootSyncKey.Policy))
            bindC.decodeAndMerge(bindA2.encodeFullState())

            val polA = assertNotNull(accessA.getAccessPolicy(rootId))
            val polB = assertNotNull(accessB.getAccessPolicy(rootId))
            val polC = assertNotNull(accessC.getAccessPolicy(rootId))

            assertEquals(polA.members.entries, polB.members.entries)
            assertEquals(polA.members.entries, polC.members.entries)

            accessA.close()
            accessB.close()
            accessC.close()
            idA.close()
            idB.close()
            idC.close()
        }
    }

    testSuite("SettingsEntityBinding slicing and convergence") {
        test("populates CausalWatermark and stateRoot in UserSyncEntityProvider for Settings") {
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
            assertEquals(settingsSummary.watermark.stateRoot(), settingsSummary.stateRoot)

            val binding = assertNotNull(provider.openBinding(UserSyncKey.Settings))
            assertNull(binding.encodeSliceSince(CausalWatermark()))

            val priorWm = CausalWatermark(delivered = VersionVector(mapOf(ReplicaId("peer-1") to 1L)))
            val slicePayload = binding.encodeSliceSince(priorWm)
            assertNotNull(slicePayload)

            settings.close()
            id.close()
        }

        test("convergence: slice merge on SettingsEntityBinding produces identical settings state to full state merge") {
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

            val storeC = InMemoryDurableStore()
            val idC = LavaIdentityStore(storeC)
            val settingsC = LavaSettingsStore(storeC, idC)
            val provC =
                UserSyncEntityProvider(
                    documentStore = LavaDocumentStore(storeC),
                    treeStore = LavaTreeStore(storeC),
                    settingsStore = settingsC,
                )

            val sliceA = settingsA.slice(TestEditorSettingsKey)
            sliceA.update { it.copy(tabSize = 2, wordWrap = false) }
            provA.refreshSummaries()

            val bindA = assertNotNull(provA.openBinding(UserSyncKey.Settings))
            val priorWm = CausalWatermark(delivered = VersionVector(mapOf(ReplicaId("peer-1") to 1L)))
            val sliceForB = assertNotNull(bindA.encodeSliceSince(priorWm))

            val bindB = assertNotNull(provB.openBinding(UserSyncKey.Settings))
            val outcomeB = bindB.decodeAndMerge(sliceForB)
            assertTrue(outcomeB.changed)

            // C merges full state from A
            val bindC = assertNotNull(provC.openBinding(UserSyncKey.Settings))
            bindC.decodeAndMerge(bindA.encodeFullState())

            val sliceB = settingsB.slice(TestEditorSettingsKey)
            val sliceC = settingsC.slice(TestEditorSettingsKey)

            assertEquals(2, sliceB.state.first { it.tabSize == 2 }.tabSize)
            assertEquals(false, sliceB.state.value.wordWrap)
            assertEquals(sliceB.state.value, sliceC.state.first { it.tabSize == 2 })

            settingsA.close()
            settingsB.close()
            settingsC.close()
            idA.close()
            idB.close()
            idC.close()
        }
    }
}
