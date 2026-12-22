package io.github.mackdex.browser.engine

import org.junit.Assert.*
import org.junit.Test

class MapCoordsTest {
    private val place = "https://www.google.com/maps/place/Bhopal/@23.2599333,77.412615,12z/data=!3m1!4b1!4m6!3m5!1s0x397c428f8fd68fbd:0x2155716d572d4f8!8m2!3d23.2599333!4d77.4126150!16zL20vMDF3cDRu"

    @Test fun pinBeatsViewport() {
        val c = MapCoords.parse("https://www.google.com/maps/place/X/@22.9000000,79.1000000,17z/data=!4m5!3m4!1s0x1:0x2!8m2!3d22.9482134!4d79.1938421")!!
        assertEquals(Coord.Source.PIN, c.source); assertEquals("22.9482134", c.lat); assertEquals("79.1938421", c.lng)
    }
    @Test fun fullPrecisionIsKeptAsText() {
        val c = MapCoords.parse(place)!!
        assertEquals("23.2599333", c.lat); assertEquals("77.4126150", c.lng)   // trailing zero preserved
    }
    @Test fun lastPinWins() {
        val c = MapCoords.parse("https://www.google.com/maps/@1.0,2.0,10z/data=!3d11.111111!4d22.222222!8m2!3d33.333333!4d44.444444")!!
        assertEquals("33.333333", c.lat)
    }
    @Test fun viewportOnly() {
        val c = MapCoords.parse("https://www.google.com/maps/@12.9715987,77.5945627,15z")!!
        assertEquals(Coord.Source.VIEW, c.source); assertEquals("12.9715987", c.lat)
    }
    @Test fun queryParameters() {
        assertEquals("28.6139", MapCoords.parse("https://maps.google.com/?ll=28.6139,77.2090&z=10")!!.lat)
        assertEquals(Coord.Source.PIN, MapCoords.parse("https://www.google.com/maps?q=28.6139,77.2090")!!.source)
        assertEquals("28.6139", MapCoords.parse("https://www.google.com/maps?q=28.6139%2C77.2090")!!.lat)
        assertEquals(Coord.Source.VIEW, MapCoords.parse("https://example.com/map?center=-33.8688,151.2093")!!.source)
        assertEquals("-33.8688", MapCoords.parse("https://example.com/map?center=-33.8688,151.2093")!!.lat)
        assertEquals("48.8584", MapCoords.parse("https://www.google.com/maps/place/48.8584,2.2945")!!.lat)
    }
    @Test fun openStreetMap() {
        val c = MapCoords.parse("https://www.openstreetmap.org/#map=16/51.5007/-0.1246")!!
        assertEquals("51.5007", c.lat); assertEquals("-0.1246", c.lng); assertEquals(Coord.Source.VIEW, c.source)
        assertEquals(Coord.Source.PIN, MapCoords.parse("https://www.openstreetmap.org/?mlat=51.5007&mlon=-0.1246#map=16/51.5/-0.12")!!.source)
    }
    @Test fun malformedAndOutOfRange() {
        assertNull(MapCoords.parse(null)); assertNull(MapCoords.parse("")); assertNull(MapCoords.parse("https://example.com/"))
        assertNull(MapCoords.parse("https://www.google.com/maps/@abc,def,15z"))
        assertNull(MapCoords.parse("https://www.google.com/maps/@123.0,77.0,15z"))          // latitude > 90
        assertNull(MapCoords.parse("https://www.google.com/maps/@12.0,200.0,15z"))          // longitude > 180
        assertNull(MapCoords.parse("https://www.google.com/maps?q=hotels+near+me"))
        assertNull(MapCoords.parse("a".repeat(9000)))
    }
    @Test fun pageTextProbe() {
        assertEquals("22.9482134", MapCoords.fromText("Plus code 7MW6+X5\n22.9482134, 79.1938421\nCopy")!!.lat)
        assertNull(MapCoords.fromText("Price 12.5, 14.25"))   // too few decimals: not a coordinate
        assertNull(MapCoords.fromText("200.000000, 10.000000"))
    }
    @Test fun formats() {
        val c = Coord("22.9482134", "79.1938421", Coord.Source.PIN)
        assertEquals("22.9482134, 79.1938421", c.decimal)
        assertEquals("{\"lat\":22.9482134,\"lng\":79.1938421}", c.json)
        assertEquals("https://www.google.com/maps?q=22.9482134,79.1938421", c.mapsLink)
        assertEquals("22°56'53.6\"N 79°11'37.8\"E", c.dms)
        assertTrue(Coord("-33.8688", "-70.5", Coord.Source.GPS).dms.let { it.contains("S") && it.contains("W") })
    }
}

class MapCoordsViewTest {
    @Test fun viewIsIndependentOfPin() {
        val u = "https://www.google.com/maps/place/X/@22.9000000,79.1000000,17z/data=!8m2!3d22.9482134!4d79.1938421"
        assertEquals("22.9000000", MapCoords.view(u)!!.lat); assertEquals("22.9482134", MapCoords.pin(u)!!.lat)
        assertNull(MapCoords.pin("https://www.google.com/maps/@1.5,2.5,10z"))
    }
}
