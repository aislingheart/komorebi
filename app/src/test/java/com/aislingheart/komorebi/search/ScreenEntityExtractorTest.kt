package com.aislingheart.komorebi.search

import com.aislingheart.komorebi.assistant.ScreenContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenEntityExtractorTest {

    @Test
    fun extractsStandardOtpCodesNearKeywords() {
        val chips = ScreenEntityExtractor.extractFromText(
            "Your verification code is 482910. It expires in 5 minutes.",
        )
        assertEquals(1, chips.size)
        assertEquals(SmartChipKind.OTP_CODE, chips.first().kind)
        assertEquals("482910", chips.first().value)
        assertEquals("Copy", chips.first().actionLabel)
    }

    @Test
    fun extractsOtpBeforeKeywordAndSplitSixDigitOtp() {
        val beforeKeyword = ScreenEntityExtractor.extractFromText(
            "918273 is your 2FA security code",
        )
        assertEquals(listOf("918273"), beforeKeyword.filter { it.kind == SmartChipKind.OTP_CODE }.map { it.value })

        val splitOtp = ScreenEntityExtractor.extractFromText(
            "One-time passcode: 482-910",
        )
        assertEquals(listOf("482910"), splitOtp.filter { it.kind == SmartChipKind.OTP_CODE }.map { it.value })

        val pinOtp = ScreenEntityExtractor.extractFromText(
            "Your login PIN: 7391",
        )
        assertEquals(listOf("7391"), pinOtp.filter { it.kind == SmartChipKind.OTP_CODE }.map { it.value })
    }

    @Test
    fun rejectsOtpFalsePositivesLikeYearsPricesAndPhoneFragments() {
        val years = ScreenEntityExtractor.extractFromText(
            "Copyright 2026 Acme Inc. Verify your 2025 subscription renewal.",
        )
        assertTrue(
            "Expected no OTP chips for years, got: $years",
            years.none { it.kind == SmartChipKind.OTP_CODE },
        )

        val prices = ScreenEntityExtractor.extractFromText(
            "Verify your order total of $1499 or 2500 USD before checkout.",
        )
        assertTrue(
            "Expected no OTP chips for prices, got: $prices",
            prices.none { it.kind == SmartChipKind.OTP_CODE },
        )

        val phoneWithVerify = ScreenEntityExtractor.extractFromText(
            "Verify your phone number +1 (415) 555-0199",
        )
        assertTrue(
            "Expected no OTP chips from phone fragments, got: $phoneWithVerify",
            phoneWithVerify.none { it.kind == SmartChipKind.OTP_CODE },
        )
        assertEquals(1, phoneWithVerify.count { it.kind == SmartChipKind.PHONE })

        val plainNumbers = ScreenEntityExtractor.extractFromText(
            "Order #482910 shipped from warehouse 12345",
        )
        assertTrue(plainNumbers.none { it.kind == SmartChipKind.OTP_CODE })
    }

    @Test
    fun extractsFullUrlsAndCleanDomainsWithoutDuplicatingEmails() {
        val fullUrl = ScreenEntityExtractor.extractFromText(
            "Check out https://github.com/aislingheart/komorebi.",
        )
        assertEquals(1, fullUrl.size)
        assertEquals(SmartChipKind.URL, fullUrl.first().kind)
        assertEquals("https://github.com/aislingheart/komorebi", fullUrl.first().value)

        val cleanDomain = ScreenEntityExtractor.extractFromText(
            "Visit docs.komorebi.app/guide for setup",
        )
        assertEquals(1, cleanDomain.size)
        assertEquals(SmartChipKind.URL, cleanDomain.first().kind)
        assertEquals("https://docs.komorebi.app/guide", cleanDomain.first().value)

        val emailOnly = ScreenEntityExtractor.extractFromText(
            "Reach out at hello@example.com for help",
        )
        assertEquals(1, emailOnly.size)
        assertEquals(SmartChipKind.EMAIL, emailOnly.first().kind)
        assertEquals("hello@example.com", emailOnly.first().value)
    }

    @Test
    fun extractsStreetAddressesAndRejectsNonAddressPhrases() {
        val simple = ScreenEntityExtractor.extractFromText("Meet me at 142 Maple St")
        assertEquals(1, simple.size)
        assertEquals(SmartChipKind.ADDRESS, simple.first().kind)
        assertEquals("142 Maple St", simple.first().value)

        val london = ScreenEntityExtractor.extractFromText("Visit 221B Baker Street, London")
        assertEquals(1, london.size)
        assertEquals(SmartChipKind.ADDRESS, london.first().kind)
        assertEquals("221B Baker Street, London", london.first().value)

        val fullUs = ScreenEntityExtractor.extractFromText("Office: 350 5th Ave, New York, NY 10118")
        assertEquals(1, fullUs.size)
        assertEquals(SmartChipKind.ADDRESS, fullUs.first().kind)
        assertEquals("350 5th Ave, New York, NY 10118", fullUs.first().value)

        val nonAddress = ScreenEntityExtractor.extractFromText("It is a 10 min drive or 10 Min Drive away")
        assertTrue(nonAddress.none { it.kind == SmartChipKind.ADDRESS })
    }

    @Test
    fun extractsFormattedAndInternationalPhonesWithoutMatchingDates() {
        val usPhone = ScreenEntityExtractor.extractFromText("Call (415) 555-0199 now")
        assertEquals(1, usPhone.size)
        assertEquals(SmartChipKind.PHONE, usPhone.first().kind)
        assertEquals("4155550199", usPhone.first().value)

        val intlPhone = ScreenEntityExtractor.extractFromText("London office: +44 20 7946 0958")
        assertEquals(1, intlPhone.size)
        assertEquals(SmartChipKind.PHONE, intlPhone.first().kind)
        assertEquals("+442079460958", intlPhone.first().value)

        val isoDateOnly = ScreenEntityExtractor.extractFromText("Scheduled date: 2026-12-10")
        assertTrue(isoDateOnly.none { it.kind == SmartChipKind.PHONE })
    }

    @Test
    fun extractsDateTimeExpressions() {
        val weekday = ScreenEntityExtractor.extractFromText("Dinner on Thu 6:30 PM")
        assertEquals(1, weekday.size)
        assertEquals(SmartChipKind.DATE_TIME, weekday.first().kind)
        assertEquals("Thu 6:30 PM", weekday.first().value)

        val relative = ScreenEntityExtractor.extractFromText("Team sync Tomorrow at 3pm")
        assertEquals(1, relative.size)
        assertEquals(SmartChipKind.DATE_TIME, relative.first().kind)
        assertEquals("Tomorrow at 3pm", relative.first().value)

        val iso = ScreenEntityExtractor.extractFromText("Deploy at 2026-12-10 14:00")
        assertEquals(1, iso.size)
        assertEquals(SmartChipKind.DATE_TIME, iso.first().kind)
        assertEquals("2026-12-10 14:00", iso.first().value)

        val isoWithSeconds = ScreenEntityExtractor.extractFromText("Window opens 2026-12-10 14:00:30")
        assertEquals(1, isoWithSeconds.size)
        assertEquals(SmartChipKind.DATE_TIME, isoWithSeconds.first().kind)
    }

    @Test
    fun prioritizesKindsAndCapsAtFourChips() {
        val richText = """
            Email: alice@example.com
            Phone: +1 (415) 555-0199
            Meeting: Thu 6:30 PM
            Location: 142 Maple St
            Link: https://komorebi.app/now
            Verification code: 604912
        """.trimIndent()

        val chips = ScreenEntityExtractor.extractFromText(richText)
        assertEquals(4, chips.size)
        assertEquals(
            listOf(
                SmartChipKind.OTP_CODE,
                SmartChipKind.URL,
                SmartChipKind.ADDRESS,
                SmartChipKind.DATE_TIME,
            ),
            chips.map { it.kind },
        )

        val lowerPriority = ScreenEntityExtractor.extractFromText(
            """
            Email: alice@example.com
            Phone: 415-555-0199
            When: Tomorrow at 3pm
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                SmartChipKind.DATE_TIME,
                SmartChipKind.PHONE,
                SmartChipKind.EMAIL,
            ),
            lowerPriority.map { it.kind },
        )
    }

    @Test
    fun deduplicatesRepeatedEntitiesAndHandlesScreenContext() {
        val duplicates = ScreenEntityExtractor.extractFromText(
            """
            Visit https://example.com and also https://example.com/
            Call (415) 555-0199 or 415-555-0199
            Email TEAM@Example.com or team@example.com
            """.trimIndent(),
        )
        assertEquals(3, duplicates.size)
        assertEquals(
            listOf(SmartChipKind.URL, SmartChipKind.PHONE, SmartChipKind.EMAIL),
            duplicates.map { it.kind },
        )

        assertTrue(ScreenEntityExtractor.extract(null).isEmpty())

        val ctx = ScreenContext(
            packageName = "com.google.android.apps.messaging",
            windowTitle = "Messages",
            text = "Meet at 221B Baker Street",
            selectedText = "Security code: 551829",
            capturedAt = 1_700_000_000_000L,
        )
        val fromCtx = ScreenEntityExtractor.extract(ctx)
        assertEquals(2, fromCtx.size)
        assertEquals(SmartChipKind.OTP_CODE, fromCtx[0].kind)
        assertEquals("551829", fromCtx[0].value)
        assertEquals(SmartChipKind.ADDRESS, fromCtx[1].kind)
        assertFalse(fromCtx[0].id == fromCtx[1].id)
    }

    @Test
    fun hourBucketLabelsMatchTimeOfDayWindows() {
        assertEquals("Morning", ZeroQueryNowProvider.hourBucketLabel(8))
        assertEquals("Midday", ZeroQueryNowProvider.hourBucketLabel(12))
        assertEquals("Afternoon", ZeroQueryNowProvider.hourBucketLabel(15))
        assertEquals("Evening", ZeroQueryNowProvider.hourBucketLabel(20))
        assertEquals("Late Night", ZeroQueryNowProvider.hourBucketLabel(2))
        assertEquals("Late Night", ZeroQueryNowProvider.hourBucketLabel(23))
    }
}
