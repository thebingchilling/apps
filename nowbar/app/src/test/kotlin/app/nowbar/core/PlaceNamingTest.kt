package app.nowbar.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaceNamingTest {
    private fun full(vararg a: AddressParts, detail: PlaceDetail = PlaceDetail.STREET) =
        PlaceNaming.choose(a.toList(), detail)?.full

    private val cbd = AddressParts("La Trobe Street", null, "Melbourne", "Melbourne City", "Victoria", "Australia")
    private val leeds = AddressParts("Otley Road", "Headingley", "Leeds", "West Yorkshire", "England", "UK")

    @Test fun `street where there is no suburb`() {
        assertEquals("La Trobe St, Melbourne", full(cbd))
        assertEquals("Lygon St, Carlton", full(cbd.copy(street = "Lygon Street", city = "Carlton")))
        assertEquals("Rue de Rivoli, Paris", full(AddressParts("Rue de Rivoli", null, "Paris", null, "Île-de-France")))
        assertEquals("Orchard Rd, Singapore", full(AddressParts("Orchard Road", country = "Singapore")))
    }

    @Test fun `suburb named like the city is no suburb`() {
        assertEquals("La Trobe St, Melbourne", full(cbd.copy(suburb = "Melbourne")))
    }

    @Test fun `suburb wins over street`() {
        assertEquals("Headingley, Leeds", full(leeds))
        assertEquals("神宮前, 渋谷区", full(AddressParts(null, "神宮前", "渋谷区", null, "東京都", "日本")))
    }

    @Test fun `vaguer fixes say less`() {
        assertEquals("Melbourne, Victoria", full(cbd, detail = PlaceDetail.SUBURB))
        assertEquals("Headingley, Leeds", full(leeds, detail = PlaceDetail.SUBURB))
        assertEquals("Leeds, England", full(leeds, detail = PlaceDetail.CITY))
    }

    @Test fun `borrows a missing part only from the same city`() {
        assertEquals("La Trobe St, Melbourne", full(cbd.copy(street = null), cbd))
        assertEquals("Melbourne, Victoria", full(cbd.copy(street = null), cbd.copy(city = "Carlton")))
    }

    @Test fun `falls back when there is little to go on`() {
        assertEquals("Melbourne, Victoria", full(cbd.copy(street = "Unnamed Road")))
        assertEquals("Singapore", full(AddressParts(region = "Singapore", country = "Singapore")))
        assertNull(full())
        assertNull(full(AddressParts()))
    }

    @Test fun `shortens only a trailing street word`() {
        assertEquals("Queen St W", PlaceNaming.shorten("Queen St W"))
        assertEquals("King St West", PlaceNaming.shorten("King Street West"))
        assertEquals("The Avenue", PlaceNaming.shorten("The Avenue"))
        assertEquals("Street", PlaceNaming.shorten("Street"))
        assertEquals("Road Town Quay", PlaceNaming.shorten("Road Town Quay"))
        assertEquals("West", PlaceNaming.shorten("West"))
    }
}
