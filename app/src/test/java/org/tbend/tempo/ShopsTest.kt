package org.tbend.tempo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.DayOfWeek
import java.time.LocalTime

class ShopsTest {
    private val all = File("src/main/assets/shops.tsv").readLines().mapNotNull(Shops::parse)

    @Test fun aChainIsItsMainKindOfShop() {
        val coop = Shops.matching(all, "coop")
        assertTrue(coop.size > 800)
        assertEquals(setOf("supermarket"), coop.map(Shop::kind).toSet())
        assertTrue(Shops.matching(all, "coop pronto").all { it.kind == "convenience" })
        assertTrue(Shops.matching(all, "aldi").any { it.name == "Aldi Suisse" })
        assertEquals(emptyList<Shop>(), Shops.matching(all, "nowhere at all"))
    }

    @Test fun aKindIsAllOfThem() {
        val some = Shops.matching(all, listOf("supermarket", "coop"))
        assertEquals(Shops.matching(all, "supermarket").size, some.size)
        assertTrue(Shops.KINDS.keys.all { Shops.matching(all, it).size > 100 })
    }

    @Test fun namesAndDistances() {
        assertEquals("Coop or a pharmacy", Shops.name(all, listOf("coop", "pharmacy")))
        assertEquals("migros", Shops.term(" Migros; "))
        assertEquals(111.3, Shops.distance(47.0, 8.0, Shop("", "", 47.001, 8.0)), 0.1)
        assertNull(Shops.parse("supermarket\tCoop"))
    }

    @Test fun theReminderKeepsThem() {
        val t = Trigger(TriggerKind.SHOP, "Coop or Migros", "coop,migros", Trigger.SHOPPING_DAYS, LocalTime.of(7, 0), LocalTime.of(22, 0), every = true)
        assertEquals(t, Trigger.of("Note\n" + t.line()))
        assertEquals(listOf("coop", "migros"), t.terms)
        assertEquals("When I’m at Coop or Migros · Mon–Sat · 07:00–22:00", t.label)
        assertEquals("Mon–Fri", t.copy(days = Trigger.WORKDAYS).daysLabel)
        assertTrue(DayOfWeek.SUNDAY !in t.days && t.watchesPlaces && !t.isPlace)
    }

    /** In a station square: two Migros and a Coop around, a position good to 100 m, and nothing rang. */
    @Test fun aVaguePositionInTheStationIsAtItsShops() {
        val shops = Shops.matching(all, "supermarket")
        assertEquals("Coop", Shops.roughlyAt(shops, 47.3777906, 8.5393968, 100f, 100f)?.name)
        assertEquals("Migros", Shops.roughlyAt(Shops.matching(all, "migros"), 47.3777906, 8.5393968, 100f, 100f)?.name)
        assertNull("The circle itself decides", Shops.roughlyAt(shops, 47.3777906, 8.5393968, 10f, 100f))
        assertNull("Elsewhere", Shops.roughlyAt(shops, 47.3900, 8.5150, 100f, 100f))
    }
}
