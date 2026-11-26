package com.prince.clearit.domain

import com.prince.clearit.domain.model.ContactSummary
import com.prince.clearit.domain.model.MatchReason
import com.prince.clearit.domain.usecase.ContactDuplicateFinder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactDuplicateFinderTest {
    private fun c(id: Long, name: String, phones: List<String> = emptyList(), emails: List<String> = emptyList(), photo: String? = null) =
        ContactSummary(id, "k$id", name, phones, emails, photo)

    @Test fun `same number written in different formats is one group`() {
        val groups = ContactDuplicateFinder.find(
            listOf(
                c(1, "Kofi Mensah", listOf("024 123 4567")),
                c(2, "Kofi M", listOf("+233 24 123 4567")),
                c(3, "Ama", listOf("0200000001")),
            ),
        )
        assertEquals(1, groups.size)
        assertEquals(setOf(1L, 2L), groups[0].contacts.map { it.id }.toSet())
        assertTrue(MatchReason.SAME_NUMBER in groups[0].reasons)
        assertTrue(groups[0].isConfident)
    }

    @Test fun `numbers that only end alike are not duplicates`() {
        val groups = ContactDuplicateFinder.find(
            listOf(c(1, "A", listOf("+1 212 555 1234")), c(2, "B", listOf("+1 312 555 1234"))),
        )
        assertTrue(groups.isEmpty())
    }

    @Test fun `same email ignoring case groups contacts`() {
        val groups = ContactDuplicateFinder.find(
            listOf(c(1, "Ann", emails = listOf("Ann@Example.com")), c(2, "Anna", emails = listOf("ann@example.com"))),
        )
        assertEquals(1, groups.size)
        assertEquals(setOf(MatchReason.SAME_EMAIL), groups[0].reasons)
    }

    @Test fun `name match ignores case accents punctuation and order but is only possible`() {
        val groups = ContactDuplicateFinder.find(
            listOf(c(1, "José Álvarez", listOf("0201111111")), c(2, "alvarez, jose", listOf("0202222222"))),
        )
        assertEquals(1, groups.size)
        assertEquals(setOf(MatchReason.SAME_NAME), groups[0].reasons)
        assertFalse(groups[0].isConfident)
    }

    @Test fun `groups chain through different reasons`() {
        val groups = ContactDuplicateFinder.find(
            listOf(
                c(1, "Esi", listOf("0244000111")),
                c(2, "Esi Boateng", listOf("0244000111"), listOf("esi@x.com")),
                c(3, "E. B.", emails = listOf("esi@x.com")),
            ),
        )
        assertEquals(1, groups.size)
        assertEquals(3, groups[0].contacts.size)
        assertEquals(setOf(MatchReason.SAME_NUMBER, MatchReason.SAME_EMAIL), groups[0].reasons)
    }

    @Test fun `the most complete contact is suggested to keep, oldest wins ties`() {
        val a = c(5, "Yaw", listOf("0244111222"))
        val b = c(2, "Yaw", listOf("0244111222"), listOf("y@x.com"), photo = "content://p")
        val d = c(1, "Yaw", listOf("0244111222"))
        val g = ContactDuplicateFinder.find(listOf(a, b, d)).single()
        assertEquals(2L, g.suggestedKeepId)
        assertEquals(setOf(1L, 5L), g.extras.map { it.id }.toSet())
        val tie = ContactDuplicateFinder.find(listOf(a, d)).single()
        assertEquals(1L, tie.suggestedKeepId)
    }

    @Test fun `placeholder numbers shared by many contacts and repeated digits are ignored`() {
        val many = (1L..30L).map { c(it, "Person $it", listOf("0302000000")) }
        assertTrue(ContactDuplicateFinder.find(many).isEmpty())
        val zeros = listOf(c(1, "A", listOf("0000000")), c(2, "B", listOf("0000000")))
        assertTrue(ContactDuplicateFinder.find(zeros).isEmpty())
    }

    @Test fun `contacts shown by number instead of a name are not matched by name`() {
        val g = ContactDuplicateFinder.find(listOf(c(1, "", listOf("0244123456")), c(2, "0244123456", listOf("0200123456"))))
        assertTrue(g.isEmpty())
    }

    @Test fun `short numbers must match exactly and extensions are ignored`() {
        val g = ContactDuplicateFinder.find(
            listOf(c(1, "Desk", listOf("0302123456 x12")), c(2, "Front", listOf("0302123456"))),
        )
        assertEquals(1, g.size)
        assertTrue(ContactDuplicateFinder.find(listOf(c(1, "X", listOf("1234567")), c(2, "Y", listOf("9991234567")))).isEmpty())
    }

    @Test fun `confident groups come first and fewer than two contacts yields nothing`() {
        val groups = ContactDuplicateFinder.find(
            listOf(
                c(1, "Same Name", listOf("0201000001")), c(2, "Same Name", listOf("0201000002")),
                c(3, "Phone Twin", listOf("0245555555")), c(4, "Other", listOf("0245555555")),
            ),
        )
        assertEquals(2, groups.size)
        assertTrue(groups[0].isConfident)
        assertFalse(groups[1].isConfident)
        assertTrue(ContactDuplicateFinder.find(listOf(c(1, "Solo"))).isEmpty())
    }
}
