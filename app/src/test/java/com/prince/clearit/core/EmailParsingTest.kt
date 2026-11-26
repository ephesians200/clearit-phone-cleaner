package com.prince.clearit.core

import com.prince.clearit.core.email.EmailParsing
import com.prince.clearit.core.email.EmailParsing.MessageMeta
import com.prince.clearit.domain.model.UnsubscribeMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailParsingTest {

    // ---- From ----

    @Test fun `plain quoted and bare senders parse`() {
        assertEquals(EmailParsing.From("Acme Deals", "deals@acme.com"), EmailParsing.parseFrom("\"Acme Deals\" <Deals@Acme.com>"))
        assertEquals(EmailParsing.From("Bob", "bob@x.org"), EmailParsing.parseFrom("Bob <bob@x.org>"))
        assertEquals(EmailParsing.From("", "news@site.io"), EmailParsing.parseFrom("news@site.io"))
    }

    @Test fun `encoded names are decoded`() {
        assertEquals("Café Nero", EmailParsing.parseFrom("=?UTF-8?B?Q2Fmw6kgTmVybw==?= <hi@nero.com>")?.name)
        assertEquals("Café", EmailParsing.parseFrom("=?UTF-8?Q?Caf=C3=A9?= <hi@nero.com>")?.name)
        // whitespace between two encoded words is dropped, not shown
        assertEquals("ab", EmailParsing.decodeWords("=?UTF-8?Q?a?= =?UTF-8?Q?b?="))
        // an unknown charset leaves the text alone instead of crashing
        assertEquals("=?bogus-cs?Q?x?=", EmailParsing.decodeWords("=?bogus-cs?Q?x?="))
    }

    @Test fun `addresses that could carry search operators are rejected`() {
        assertNull(EmailParsing.parseFrom("evil@x.com OR from:boss@y.com"))
        assertNull(EmailParsing.parseFrom("\"x\" <a@b.com OR in:inbox>"))
        assertNull(EmailParsing.parseFrom("a b@c.com"))
        assertNull(EmailParsing.parseFrom("a@b.com)"))
        assertNull(EmailParsing.parseFrom("\"q\"@b.com"))
        assertNull(EmailParsing.parseFrom("-a@b.com"))
        assertNull(EmailParsing.parseFrom("a@localhost"))
        assertNull(EmailParsing.parseFrom(null))
        assertFalse(EmailParsing.isValidAddress("a@b.com from:c@d.com"))
        assertTrue(EmailParsing.isValidAddress("first.last+tag@mail.example.co.uk"))
    }

    @Test fun `names cannot reorder text or carry control characters`() {
        val n = EmailParsing.parseFrom("\"A\u202EB\u0007C\" <a@b.com>")!!.name
        assertEquals("ABC", n)
    }

    // ---- List-Unsubscribe ----

    @Test fun `one-click needs https and the post header`() {
        val h = "<mailto:u@x.com?subject=unsub>, <https://x.com/u?id=1>"
        val oc = EmailParsing.parseUnsubscribe(h, "List-Unsubscribe=One-Click")!!
        assertEquals(UnsubscribeMethod.ONE_CLICK, oc.method)
        assertEquals("https://x.com/u?id=1", oc.oneClickUrl)
        // no post header: not one-click, https page preferred over mailto
        val web = EmailParsing.parseUnsubscribe(h, null)!!
        assertEquals(UnsubscribeMethod.WEB, web.method)
        assertNull(web.oneClickUrl)
        assertNotNull(web.mailto)
        // post header but only a plain-http link: never one-click
        val http = EmailParsing.parseUnsubscribe("<http://x.com/u>", "List-Unsubscribe=One-Click")!!
        assertEquals(UnsubscribeMethod.WEB, http.method)
        assertNull(http.oneClickUrl)
    }

    @Test fun `mailto only and missing headers`() {
        assertEquals(UnsubscribeMethod.MAILTO, EmailParsing.parseUnsubscribe("<mailto:leave@x.com>", null)!!.method)
        assertNull(EmailParsing.parseUnsubscribe(null, null))
        assertNull(EmailParsing.parseUnsubscribe("", null))
        assertNull(EmailParsing.parseUnsubscribe("no brackets here https://x.com", null))
    }

    @Test fun `dangerous or private links are ignored`() {
        listOf(
            "<javascript:alert(1)>", "<intent://x#Intent;end>", "<file:///etc/passwd>", "<ftp://x.com/u>",
            "<https://localhost/u>", "<https://127.0.0.1/u>", "<https://10.0.0.5/u>", "<https://192.168.1.1/u>",
            "<https://[::1]/u>", "<https://user:pw@evil.com/u>", "<https://intranet/u>", "<https://printer.local/u>",
        ).forEach { assertNull(it, EmailParsing.parseUnsubscribe(it, "List-Unsubscribe=One-Click")) }
        // a bad link does not stop a good one next to it
        val i = EmailParsing.parseUnsubscribe("<https://127.0.0.1/x>, <https://good.com/x>", null)!!
        assertEquals("https://good.com/x", i.webUrl)
    }

    @Test fun `mailto keeps recipient subject and body only`() {
        val t = EmailParsing.parseMailto("mailto:Unsub+7@x.com?cc=spy@evil.com&bcc=spy2@evil.com&subject=Please%20stop&body=remove%20me")!!
        assertEquals("unsub+7@x.com", t.address)
        assertEquals("Please stop", t.subject)
        assertEquals("remove me", t.body)
        assertNull(EmailParsing.parseMailto("mailto:not an address"))
        assertNull(EmailParsing.parseMailto("mailto:a@b.com OR in:inbox"))
        assertNull(EmailParsing.parseMailto("https://x.com"))
        // malformed escapes never crash
        assertEquals("100%", EmailParsing.parseMailto("mailto:a@b.com?subject=100%")!!.subject)
    }

    // ---- grouping ----

    private fun msg(from: String, t: Long, unsub: String? = null, post: String? = null, subject: String = "s") =
        MessageMeta(from, subject, unsub, post, t)

    @Test fun `groups by sender, newest first, most emails first`() {
        val list = EmailParsing.groupSenders(
            listOf(
                msg("A <a@x.com>", 100, unsub = "<mailto:old@x.com>", subject = "old"),
                msg("A News <a@x.com>", 300, unsub = "<https://x.com/new>", subject = "newest"),
                msg("A <a@x.com>", 200),
                msg("B <b@y.com>", 400),
                msg("garbage without address", 500),
            ),
            ignoreAddress = null,
        )
        assertEquals(listOf("a@x.com", "b@y.com"), list.map { it.address })
        val a = list[0]
        assertEquals(3, a.count)
        assertEquals("A News", a.name)        // from the newest message
        assertEquals("newest", a.sampleSubject)
        assertEquals(300L, a.latestMs)
        assertEquals("https://x.com/new", a.unsubscribe?.webUrl) // newest message that has one
        assertNull(list[1].unsubscribe)
    }

    @Test fun `the user's own address is never offered`() {
        val list = EmailParsing.groupSenders(listOf(msg("Me <Me@Gmail.com>", 1), msg("Shop <s@shop.com>", 2)), ignoreAddress = "me@gmail.com")
        assertEquals(listOf("s@shop.com"), list.map { it.address })
    }
}
