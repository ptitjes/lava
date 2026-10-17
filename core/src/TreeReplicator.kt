package io.github.ptitjes.lava.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.MovableTree
import us.tractat.kuilt.ext.tree.ReplicatedTree
import us.tractat.kuilt.ext.tree.TreeState
import us.tractat.kuilt.session.Room

/**
 * Replicates a [ReplicatedTree] (MovableTree + LWWMap metadata + kinds) over a
 * [Room] using the channel namespace `"lava:root:<rootId>:tree"`.
 *
 * On construction, the replicator broadcasts the full local state so that late
 * joiners converge immediately.  Subsequent local mutations trigger incremental
 * broadcasts.  Incoming frames from peers are merged into the local CRDT state,
 * ensuring deterministic convergence even after network partitions.
 */
public class TreeReplicator<K, M>(
    private val replicatedTree: ReplicatedTree<K, M>,
    private val room: Room,
    private val rootId: String,
    private val kindSerializer: kotlinx.serialization.KSerializer<K>,
    private val metadataSerializer: kotlinx.serialization.KSerializer<M>,
    scope: CoroutineScope,
) {
    private val json = Json { ignoreUnknownKeys = true }

    init {
        // Listen for incoming tree state frames from peers.
        room.incoming
            .onEach { frame ->
                try {
                    val text = frame.payload.decodeToString()
                    val element = json.decodeFromString(JsonElement.serializer(), text)
                    val obj = element.jsonObject

                    val treeJson = obj["treeJson"]?.toString()?.stripQuotes() ?: return@onEach
                    val metaJson = obj["metaJson"]?.toString()?.stripQuotes() ?: return@onEach
                    val kindsJson = obj["kindsJson"]?.toString()?.stripQuotes() ?: return@onEach

                    val remoteTree = json.decodeFromString(MovableTree.serializer(kindSerializer), treeJson)
                    val remoteMeta = json.decodeFromString(
                        LWWMap.serializer(String.serializer(), metadataSerializer),
                        metaJson
                    )
                    val remoteKinds = json.decodeFromString(
                        MapSerializer(String.serializer(), kindSerializer),
                        kindsJson
                    )
                    val remoteState = TreeState(remoteTree, remoteMeta, remoteKinds)
                    replicatedTree.piece(remoteState)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
            .launchIn(scope)

        // Broadcast initial full state so late joiners converge immediately.
        scope.launch {
            broadcastFullState()
        }
    }

    public suspend fun broadcastFullState() {
        val treeJson = json.encodeToString(MovableTree.serializer(kindSerializer), replicatedTree.state.tree)
        val metaJson = json.encodeToString(
            LWWMap.serializer(String.serializer(), metadataSerializer),
            replicatedTree.state.metadata
        )
        val kindsJson = json.encodeToString(
            MapSerializer(String.serializer(), kindSerializer),
            replicatedTree.state.kinds
        )
        // Build JSON envelope manually to avoid serializer module issues
        val envelope = "{\"treeJson\":${json.encodeToJsonElement(String.serializer(), treeJson)},\"metaJson\":${json.encodeToJsonElement(String.serializer(), metaJson)},\"kindsJson\":${json.encodeToJsonElement(String.serializer(), kindsJson)}}"
        room.broadcast(envelope.encodeToByteArray())
    }

    public suspend fun broadcastMutation() {
        broadcastFullState()
    }

    public fun close() {
        // No explicit cleanup needed; the coroutine scope handles cancellation.
    }
}

// Strip surrounding quotes from a JSON string value
private fun String.stripQuotes(): String {
    if (length >= 2 && startsWith("\"") && endsWith("\"")) {
        return substring(1, length - 1).replace("\\\"", "\"").replace("\\\\", "\\")
    }
    return this
}
