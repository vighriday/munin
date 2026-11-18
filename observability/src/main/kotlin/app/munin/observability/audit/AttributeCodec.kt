package app.munin.observability.audit

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Lossless, dependency-free serialization of a flat `Map<String,String>` to one storable
 * string and back. Encodes as `k=v;k=v` with each key and value percent-escaped (UTF-8),
 * so the delimiters `=` and `;` can appear freely inside keys/values without ambiguity.
 * Deterministic (insertion order preserved) so round-trips and exports are stable.
 */
internal object AttributeCodec {
    private const val PAIR = ';'
    private const val KV = '='

    fun encode(attributes: Map<String, String>): String =
        attributes.entries.joinToString(PAIR.toString()) { (k, v) ->
            "${esc(k)}$KV${esc(v)}"
        }

    fun decode(encoded: String): Map<String, String> {
        if (encoded.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in encoded.split(PAIR)) {
            if (pair.isEmpty()) continue
            val i = pair.indexOf(KV)
            if (i < 0) {
                out[unesc(pair)] = ""
            } else {
                out[unesc(pair.substring(0, i))] = unesc(pair.substring(i + 1))
            }
        }
        return out
    }

    private fun esc(s: String): String = URLEncoder.encode(s, Charsets.UTF_8.name())

    private fun unesc(s: String): String = URLDecoder.decode(s, Charsets.UTF_8.name())
}
