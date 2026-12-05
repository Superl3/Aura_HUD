package io.github.superl3.aurahud.transport.wire

import java.net.Inet4Address
import java.net.InetAddress

/** Strict numeric IPv4 only. No DNS or arbitrary Internet endpoint in the manual peer hint. */
internal fun parseLocalPeer(value: String): Pair<Inet4Address, Int>? {
    val match = Regex("([0-9]{1,3})\\.([0-9]{1,3})\\.([0-9]{1,3})\\.([0-9]{1,3}):([0-9]{1,5})")
        .matchEntire(value.trim()) ?: return null
    val octets = match.groupValues.subList(1, 5).map { it.toInt() }
    if (octets.any { it !in 0..255 }) return null
    val address = InetAddress.getByAddress(octets.map { it.toByte() }.toByteArray()) as Inet4Address
    val port = match.groupValues[5].toInt()
    return if (privateIpv4(address) && port in 1..65535) address to port else null
}

internal fun privateIpv4(address: InetAddress): Boolean =
    address is Inet4Address && (address.isSiteLocalAddress || address.isLinkLocalAddress) &&
        !address.isLoopbackAddress && !address.isAnyLocalAddress && !address.isMulticastAddress

internal data class LocalIpv4<T>(val address: Inet4Address, val prefixLength: Int, val route: T)

/** No default-route guessing. Prefer an explicitly captured source; otherwise longest unique
 * directly connected prefix. Reject ambiguous source addresses and zero-length routes.
 */
internal fun <T> selectLocalIpv4(candidates: List<LocalIpv4<T>>, peer: Inet4Address,
    source: Inet4Address? = null): LocalIpv4<T>? {
    if (!privateIpv4(peer)) return null
    fun bits(address: Inet4Address): Long =
        address.address.fold(0L) { n, b -> (n shl 8) or (b.toLong() and 255) }
    val matching = candidates.filter {
        privateIpv4(it.address) && it.address != peer && (source == null || source == it.address) &&
            it.prefixLength in 1..32 && ((bits(it.address) xor bits(peer)) ushr (32 - it.prefixLength)) == 0L
    }
    val best = matching.maxOfOrNull { it.prefixLength } ?: return null
    val winners = matching.filter { it.prefixLength == best }.distinct()
    return winners.singleOrNull()
}
