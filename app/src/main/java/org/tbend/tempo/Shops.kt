package org.tbend.tempo

import android.content.Context
import java.lang.ref.SoftReference
import java.text.Normalizer
import kotlin.math.cos
import kotlin.math.hypot

/** [where]: its street and town, as far as the map knows. */
data class Shop(val kind: String, val name: String, val latitude: Double, val longitude: Double, val where: String = "") {
    /** The name as [Shops.term] writes it. */
    val term: String = Shops.term(name)
    val spot: String get() = "$latitude,$longitude"
    /** "Coop, Bahnhofbrücke 1, Zürich" */
    val label: String get() = if (where.isEmpty()) name else "$name, $where"
}

/**
 * The shops of Switzerland (assets/shops.tsv, © OpenStreetMap contributors, by tools/fetch_shops.py), for reminders like
 * "when I'm at a Coop" (user, 29 Dec 2026: "quando sono alla coop o così"). They are on the phone, so nobody is asked
 * what is near the user.
 */
object Shops {
    /** The kinds of shop, as in the file, with the words for one of them. */
    val KINDS = linkedMapOf("supermarket" to "a supermarket", "pharmacy" to "a pharmacy", "drugstore" to "a drugstore", "diy" to "a DIY shop",
        "convenience" to "a convenience shop", "department store" to "a department store", "electronics" to "an electronics shop",
        "post office" to "a post office", "bakery" to "a bakery", "sports" to "a sports shop", "furniture" to "a furniture shop",
        "garden" to "a garden centre", "pet shop" to "a pet shop", "stationery" to "a stationery shop")

    private var kept = SoftReference<List<Shop>>(null)

    fun all(context: Context): List<Shop> = synchronized(this) {
        kept.get() ?: context.assets.open("shops.tsv").bufferedReader().useLines { it.mapNotNull(::parse).toList() }.also { kept = SoftReference(it) }
    }

    fun parse(line: String): Shop? {
        val parts = line.split('\t')
        if (parts.size < 4) return null
        return Shop(parts[0], parts[1], parts[2].toDoubleOrNull() ?: return null, parts[3].toDoubleOrNull() ?: return null, parts.getOrElse(4) { "" })
    }

    private val GAPS = Regex("[,;\\s]+")
    private val MARKS = Regex("\\p{M}+")
    fun term(text: String): String = Normalizer.normalize(text.replace(GAPS, " "), Normalizer.Form.NFKD).replace(MARKS, "").lowercase().trim()

    /**
     * The shops [term] means: a kind, or a chain. A chain is what most shops of just that name are, and those of that kind
     * whose name goes on: "coop" is Coop and Coop City's supermarkets, not Coop Pronto or Coop Bau+Hobby.
     */
    fun matching(all: List<Shop>, term: String): List<Shop> {
        if (term in KINDS) return all.filter { it.kind == term }
        val named = all.filter { it.term == term || it.term.startsWith("$term ") || it.term.startsWith("$term-") }
        val exact = named.filter { it.term == term }
        val kind = exact.groupingBy(Shop::kind).eachCount().maxByOrNull { it.value }?.key
        return named.filter { kind == null || it.kind == kind }
    }

    fun matching(all: List<Shop>, terms: Collection<String>): List<Shop> = terms.flatMap { matching(all, it) }.distinct()

    /** "Coop or Migros", "a supermarket" */
    fun name(all: List<Shop>, terms: List<String>): String = terms.joinToString(" or ") { term ->
        KINDS[term] ?: matching(all, term).filter { it.term == term }.groupingBy(Shop::name).eachCount().maxByOrNull { it.value }?.key ?: term
    }

    /** With a position too vague for the circle of [metres] around a shop ([accuracy]): the nearest of [shops], when the
     *  best guess is within it. A precise one is for the circle itself, which knows better. */
    fun roughlyAt(shops: List<Shop>, latitude: Double, longitude: Double, accuracy: Float, metres: Float): Shop? =
        if (accuracy < metres / 2) null
        else shops.minByOrNull { distance(latitude, longitude, it) }?.takeIf { distance(latitude, longitude, it) <= metres }

    /** Metres, over distances within a country. */
    fun distance(latitude: Double, longitude: Double, other: Shop): Double =
        hypot((other.latitude - latitude) * 111_320, (other.longitude - longitude) * 111_320 * cos(Math.toRadians(latitude)))
}
