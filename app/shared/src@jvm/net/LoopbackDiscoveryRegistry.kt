package io.github.ptitjes.lava.net

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import us.tractat.kuilt.mdns.MDNSAdvertisement

/**
 * In-process loopback discovery registry ensuring that multiple JVM instances within
 * the same host process can discover each other symmetrically even when local multicast
 * is blocked or restricted.
 */
public object LoopbackDiscoveryRegistry {
    private val activeAds = MutableStateFlow<Set<MDNSAdvertisement>>(emptySet())

    public fun register(ad: MDNSAdvertisement) {
        activeAds.update { it + ad }
    }

    public fun unregister(ad: MDNSAdvertisement) {
        activeAds.update { it - ad }
    }

    public fun discoveries(): Flow<MDNSAdvertisement> = flow {
        val seen = mutableSetOf<MDNSAdvertisement>()
        activeAds.collect { set ->
            for (ad in set) {
                if (seen.add(ad)) {
                    emit(ad)
                }
            }
            seen.retainAll(set)
        }
    }

    public fun clear() {
        activeAds.value = emptySet()
    }
}
