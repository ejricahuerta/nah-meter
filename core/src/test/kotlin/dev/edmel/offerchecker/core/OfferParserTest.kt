package dev.edmel.offerchecker.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class OfferParserTest {
    private fun read(vararg texts: String): Offer {
        val r = OfferParser.parse(texts.toList())
        assertTrue("expected Read, got $r", r is ReadResult.Read)
        return (r as ReadResult.Read).offer
    }

    @Test fun realOfferCard() {
        val o = read("Delivery", "$6.07", "including estimated tip", "23 min (11.5 km) total", "Accept")
        assertEquals(BigDecimal("6.07"), o.pay)
        assertEquals(23, o.minutes)
        assertEquals(BigDecimal("11.5"), o.km)
        assertFalse(o.stacked)
    }

    @Test fun payWithTipOnSameLineAndMultilineNode() {
        val o = read("$9.40 including estimated tip\n22 min (6.8 km) total")
        assertEquals(BigDecimal("9.40"), o.pay)
        assertEquals(22, o.minutes)
    }

    @Test fun spaceAfterDollarAndWholeDollars() {
        assertEquals(BigDecimal("12"), read("$ 12", "30 min (8 km) total").pay)
    }

    @Test fun largestDollarValueIsPay() {
        assertEquals(BigDecimal("8.25"), read("$1.50", "$8.25", "18 min (4.2 km) total").pay)
    }

    @Test fun ignoresDollarsInsideOtherText() {
        // "$2.00 extra" and street names are not standalone pay amounts.
        assertEquals(BigDecimal("7.10"), read("Includes $2.00 extra", "123 King St W", "$7.10", "20 min (5 km) total").pay)
    }

    @Test fun noTripLineIsNoOffer() {
        assertEquals(ReadResult.NoOffer, OfferParser.parse(listOf("$45.20", "Today's earnings")))
        assertEquals(ReadResult.NoOffer, OfferParser.parse(emptyList()))
    }

    @Test fun missingPayIsUnreadable() {
        assertTrue(OfferParser.parse(listOf("23 min (11.5 km) total")) is ReadResult.Unreadable)
    }

    @Test fun garbledTripLineIsUnreadable() {
        assertTrue(OfferParser.parse(listOf("$6.07", "— min (— km) total")) is ReadResult.Unreadable)
    }

    @Test fun stackedOffer() {
        val o = read("2 orders", "$14.80", "41 min (13.0 km) total")
        assertTrue(o.stacked)
        assertTrue(read("×2", "$14.80", "41 min (13.0 km) total").stacked)
    }

    @Test fun nonBreakingSpacesAndCommaDecimal() {
        val o = read("$ 6.07", "23 min (11,5 km) total")
        assertEquals(BigDecimal("6.07"), o.pay)
        assertEquals(BigDecimal("11.5"), o.km)
    }

    @Test fun tripLineDetection() {
        assertTrue(OfferParser.isTripLine("23 min (11.5 km) total"))
        assertFalse(OfferParser.isTripLine("King St W"))
        assertTrue(OfferParser.containsPay(listOf("x", "$6.07")))
    }

    /** Text from the 2026-10-28 $5.50 offer screenshot. */
    @Test fun exclusiveOfferScreenshot() {
        val r = OfferParser.parse(
            listOf(
                "Delivery", "Exclusive", "$5.50", "including estimated tip", "24 min (10.0 km) total",
                "McDonald's (Steeles & Hilda)", "Yonge St, Toronto", "Accept",
            ),
        )
        val e = Scorer.evaluate(r, Thresholds())!!
        assertEquals(Verdict.RED, e.verdict)
        assertEquals("\$13.75/hr · \$0.55/km", e.ratesText)
        assertEquals("Under \$20/hr target", e.failedRule)
    }

    @Test fun paySplitAcrossTextPieces() {
        assertEquals(BigDecimal("5.50"), read("$", "5.50", "24 min (10.0 km) total").pay)
    }

    /** OCR lines from the 2026-10-28 $5.58 pop-up over another app (1000 px tall screen). */
    @Test fun ocrPopupPicksOnlyTheCard() {
        val lines = listOf(
            OcrLine("$9.99 deals near you", 100, 120), // other app's text, far above the card
            OcrLine("$3.00", 250, 270), // outside the band
            OcrLine("Delivery", 580, 600),
            OcrLine("Exclusive", 580, 600),
            OcrLine("$5.58", 630, 665),
            OcrLine("including estimated tip", 690, 705),
            OcrLine("27 min (13.7 km) total", 750, 765),
            OcrLine("Burger King (1607 Birchmount Road)", 800, 815),
            OcrLine("Accept", 900, 915),
        )
        val card = OfferParser.cardFromOcr(lines, 1000)!!
        assertEquals(
            listOf(
                "Delivery", "Exclusive", "$5.58", "including estimated tip", "27 min (13.7 km) total",
                "Burger King (1607 Birchmount Road)", "Accept",
            ),
            card,
        )
        val e = Scorer.evaluate(OfferParser.parse(card), Thresholds())!!
        assertEquals(Verdict.RED, e.verdict)
        assertEquals("\$12.40/hr · \$0.41/km", e.ratesText)
    }

    @Test fun ocrWithoutTripLineIsNull() {
        assertEquals(null, OfferParser.cardFromOcr(listOf(OcrLine("$5.58", 0, 10)), 1000))
    }

    /** The 2026-10-28 "Package (2)" offer that showed grey: $11.59, 43 min, 13.6 km. */
    @Test fun stackedPackageOffer() {
        val o = read("Package (2)", "$11.59", "including estimated tip", "43 min (13.6 km) total", "5831 THORNHILL", "Match")
        assertEquals(BigDecimal("11.59"), o.pay)
        assertEquals(43, o.minutes)
        assertEquals(BigDecimal("13.6"), o.km)
        assertTrue(o.stacked)
        val e = Scorer.score(o, Thresholds())
        assertEquals(Verdict.RED, e.verdict)
        assertEquals("\$14.80/hr · \$0.85/km", e.ratesText)
    }

    @Test fun textRecognitionSlips() {
        for (trip in listOf(
            "43 min C13.6 km) total", "43min (13.6km)total", "43 min [13.6 km] total",
            ") 43 min (13.6 km) total", "43 min 13.6 km total", "43 min (13,6 km) total",
        )) {
            val o = read("|$11.59", "including estimated tipl", trip)
            assertEquals(trip, BigDecimal("11.59"), o.pay)
            assertEquals(trip, 43, o.minutes)
            assertEquals(trip, BigDecimal("13.6"), o.km)
        }
    }

    @Test fun singleOrderNotStacked() {
        assertFalse(read("Delivery", "Exclusive", "$5.58", "27 min (13.7 km) total").stacked)
    }

    /** Pay as text recognition actually read it on the 2026-10-28 $11.59 offer, and similar slips. */
    @Test fun payTextRecognitionSlips() {
        for ((seen, pay) in listOf(
            "$1l.59" to "11.59", "$1159" to "11.59", "$11,59" to "11.59", "\$I1.59" to "11.59",
            "\$S.50" to "5.50", "$6.O5" to "6.05", "$550" to "5.50",
        )) {
            assertEquals(seen, BigDecimal(pay), read("O Package (2)", seen, "including estimated tip", "O 43 min (13.6 km) total").pay)
        }
        // Whole-dollar amounts without cents are kept as they are.
        assertEquals(BigDecimal("12"), read("$12", "30 min (8 km) total").pay)
    }

    /** The exact screenshot lines logged for the $11.59 offer. */
    @Test fun loggedScreenshotOf11_59Offer() {
        val lines = listOf(
            "Park", "THLD", "A", "5:28 >", "AF", "O Package (2)", "$1l.59", "ON-407 E", "including estimated tip",
            "STEELES- AVE-E", "O 43 min (13.6 km) total", "5831 THORNHILL", "BAT", "S Customer verification", "Match",
        ).mapIndexed { i, t -> OcrLine(t, 1000 + i * 40, 1030 + i * 40) }
        val card = OfferParser.cardFromOcr(lines, 2424)!!
        val e = Scorer.evaluate(OfferParser.parse(card), Thresholds())!!
        assertEquals(Verdict.RED, e.verdict)
        assertEquals("\$14.80/hr · \$0.85/km", e.ratesText)
        assertTrue(e.offer!!.stacked)
    }

    /**
     * 2026-10-28 5:45: the $9.07 pop-up over a web page showing sample badges ("$25.64/hr").
     * The small $25.64 behind the card was taken as the pay (green $49.63/hr). The card's own
     * pay is far larger text, so it must win. Positions are from that screenshot (2000 px tall).
     */
    @Test fun ocrIgnoresSmallerDollarAmountsBehindThePopup() {
        val lines = listOf(
            OcrLine("On a live offer: the badge over the Uber Driver offer card", 755, 778),
            OcrLine("$15.83", 1016, 1032), OcrLine("/hr", 1020, 1030),
            OcrLine("$25.64", 1016, 1032), OcrLine("/hr", 1020, 1030),
            OcrLine("$24.00", 1016, 1032), OcrLine("/hr", 1020, 1030),
            OcrLine("Delivery", 1130, 1170),
            OcrLine("$9.07", 1205, 1290),
            OcrLine("including estimated tip", 1335, 1370),
            OcrLine("31 min (19.2 km) total", 1450, 1490),
            OcrLine("Burger King (1607 Birchmount Road)", 1550, 1590),
            OcrLine("Match", 1800, 1840),
        )
        val e = Scorer.evaluate(OfferParser.parse(OfferParser.cardFromOcr(lines, 2000)!!), Thresholds())!!
        assertEquals(BigDecimal("9.07"), e.offer!!.pay)
        // The card's top edge is about one row above the 85 px pay line.
        assertEquals(1205 - 119, OfferParser.ocrCardTop(lines, 2000))
        assertEquals(Verdict.RED, e.verdict)
        assertEquals("\$17.55/hr · \$0.47/km", e.ratesText)
    }

    /** 2026-10-28 4:37: the $10.07 two-package offer; map labels "ort", "UI" sit left of the card. */
    @Test fun restaurantAndDropoffFromScreenshot() {
        val lines = listOf(
            OcrLine("$10.07", 1215, 1290, 72, 352),
            OcrLine("including estimated tip", 1335, 1370, 88, 460),
            OcrLine("ort", 1470, 1505, 0, 40),
            OcrLine("O 48 min (14.8 km) total", 1450, 1490, 72, 530),
            OcrLine("Lazeez Shawarma (2900 Steeles)", 1550, 1590, 140, 735),
            OcrLine("UI", 1590, 1620, 0, 30),
            OcrLine("Annibale Dr & Bembridge Dr,", 1615, 1655, 140, 650),
            OcrLine("Markham", 1672, 1712, 140, 312),
            OcrLine("Accept", 1800, 1840, 380, 510),
            OcrLine("Sunnybrook Park", 1905, 1930, 300, 555),
        )
        val r = OfferParser.parse(OfferParser.cardFromOcr(lines, 2000)!!) as ReadResult.Read
        assertEquals("Lazeez Shawarma (2900 Steeles)", r.offer.pickup)
        assertEquals("Annibale Dr & Bembridge Dr, Markham", r.offer.dropoff)
        assertEquals(BigDecimal("10.07"), r.offer.pay)
        assertEquals(48, r.offer.minutes)
    }

    @Test fun placesFromAccessibilityTexts() {
        val o = read(
            "Delivery", "Exclusive", "$5.50", "including estimated tip", "24 min (10.0 km) total",
            "McDonald's (Steeles & Hilda)", "Yonge St, Toronto", "Accept",
        )
        assertEquals("McDonald's (Steeles & Hilda)", o.pickup)
        assertEquals("Yonge St, Toronto", o.dropoff)
    }

    /**
     * The 2026-11-01 Khorak Supermarket offer, from the courier's screenshot and the CSV export: Uber
     * says 57 min and 22.2 km; the card's $21.84/hr and $0.96/km include the 20% drive back over
     * 10 km (+11 min, +4.4 km) and the 2 min wait buffer, so 70 min. "St)" is cut off by Uber's
     * floating buttons and reads "Sy".
     */
    @Test fun khorakOfferFromScreenshot20261101() {
        val o = read(
            "Delivery", "Exclusive", "\$25.48", "including estimated tip", "57 min (22.2 km) total",
            "Khorak Supermarket (6125 Yonge Sy", "Annette St & Indian Road Cres,", "Toronto", "Accept",
        )
        assertEquals(57, o.minutes)
        assertEquals("Khorak Supermarket (6125 Yonge Sy", o.pickup)
        assertEquals("Annette St & Indian Road Cres, Toronto", o.dropoff)
        val e = Scorer.score(
            o,
            Thresholds(waitBufferMin = 2, maxKm = BigDecimal(20), extraKmPercent = 20, priority = Priority.PER_KM),
        )
        assertEquals(Verdict.RED, e.verdict)
        assertEquals(Check.MAX_KM, e.failed)
        assertEquals(70, e.effectiveMinutes)
        assertEquals("\$21.84/hr · \$0.96/km", e.ratesText)
    }

    /**
     * Restaurant names Uber wraps over two lines, as logged in the 2026-11-02 CSV export: the
     * second part went to the drop-off ("Street) Fennell St & Sheppard Ave W, North York"). The
     * second part has a bracket; the area never does.
     */
    @Test fun wrappedRestaurantNames20261101() {
        for ((lines, want) in listOf(
            listOf("Khaki Restaurant North York (Yonge", "Street)", "Fennell St & Sheppard Ave W, North York") to
                ("Khaki Restaurant North York (Yonge Street)" to "Fennell St & Sheppard Ave W, North York"),
            listOf("aRAİTaiker Taiwanese Fried", "Chicken (North York)", "Esther Shiner Blvd & McMahon Dr, North York") to
                ("aRAİTaiker Taiwanese Fried Chicken (North York)" to "Esther Shiner Blvd & McMahon Dr, North York"),
            listOf("Millstone Rice Rolls", "(Richmond Hill)", "Manorheights St & Martini Dr, Richmond Hill") to
                ("Millstone Rice Rolls (Richmond Hill)" to "Manorheights St & Martini Dr, Richmond Hill"),
            listOf("Popeyes Louisiana Kitchen (7163", "Yonge St Unit 124A)", "b Yonge St, Markham") to
                ("Popeyes Louisiana Kitchen (7163 Yonge St Unit 124A)" to "Yonge St, Markham"),
            listOf("Yang's Braised Chicken Rice(North", "York)aiTNKt", "o Olive Ave & Wilfred Ave, North York") to
                ("Yang's Braised Chicken Rice(North York)aiTNKt" to "Olive Ave & Wilfred Ave, North York"),
            listOf("Hoja Lamb Clay Pot & Stir-fry (unit", "61-550 Highway 7)", "Bathford Cres & Chase Rd, North York") to
                ("Hoja Lamb Clay Pot & Stir-fry (unit 61-550 Highway 7)" to "Bathford Cres & Chase Rd, North York"),
            // Cut short with no closing line: the area stays the drop-off.
            listOf("3 Mariachis Express (", "Liverpool Rd & Londo Newmarket") to
                ("3 Mariachis Express (" to "Liverpool Rd & Londo Newmarket"),
        )) {
            val o = read("\$12.08", "Delivery (2)", "34 min (10.2 km) total", *lines.toTypedArray(), "Accept")
            assertEquals(lines.first(), want, o.pickup to o.dropoff)
        }
    }

    /**
     * The route icon left of the place lines, read as a letter (2026-11-02 CSV export): the
     * restaurant's pin as "9", "P" or "t", the drop-off's square as "o" or "b".
     */
    @Test fun routeIconIsNotPartOfAPlace20261101() {
        for ((lines, want) in listOf(
            listOf("9 Shawarma Royale (320l Yonge St)", "o Harlow Ave & Kirknewton Rd, York") to
                ("Shawarma Royale (320l Yonge St)" to "Harlow Ave & Kirknewton Rd, York"),
            listOf("P Ramona's Kitchen (Bayview)", "Fleming Cres & Parkhurst Blvd, East York") to
                ("Ramona's Kitchen (Bayview)" to "Fleming Cres & Parkhurst Blvd, East York"),
            listOf("t Charlie's Tea · North York", "Ridge Rd, Aurora") to ("Charlie's Tea · North York" to "Ridge Rd, Aurora"),
            listOf("AFRAA RESTAURANT", "b Gandhi Ln, Markham") to ("AFRAA RESTAURANT" to "Gandhi Ln, Markham"),
        )) {
            val o = read("\$6.02", "28 min (9.0 km) total", *lines.toTypedArray(), "Accept")
            assertEquals(lines.first(), want, o.pickup to o.dropoff)
        }
    }

    /** Uber's "Orders have the same drop-off" note was glued onto the drop-off (2026-11-01 21:58). */
    @Test fun sameDropoffNoteIsNotAPlace() {
        val o = read(
            "Delivery (2)", "\$21.07", "including estimated tip", "57 min (32.7 km) total",
            "OnOff Toronto Restaurant & Bar", "King St E& Sherbourne St, Toronto", "Orders have the same drop-off", "Accept",
        )
        assertEquals("OnOff Toronto Restaurant & Bar", o.pickup)
        assertEquals("King St E& Sherbourne St, Toronto", o.dropoff)
    }

    /**
     * 2026-11-02 00:13: "brt" was logged as the restaurant and "Little Caesars (370 Steeles Ave W)"
     * as part of the drop-off. Map labels show in the strip right of the card ("brt", "Pai", "ark",
     * "Air"), and their line starts just above the restaurant's. Positions follow the courier's
     * screenshot (891 × 2000): text column at 140, the card's right edge at 855.
     */
    @Test fun mapLabelRightOfTheCardIsNotTheRestaurant() {
        val lines = listOf(
            OcrLine("Delivery (2)", 1130, 1170, 88, 330),
            OcrLine("\$16.02", 1215, 1290, 72, 360),
            OcrLine("including estimated tip", 1335, 1370, 88, 460),
            OcrLine("O 53 min (25.7 km) total", 1450, 1490, 72, 525),
            OcrLine("brt", 1545, 1580, 856, 891),
            OcrLine("Little Caesars (370 Steeles Ave W)", 1550, 1590, 140, 800),
            OcrLine("o Black Creek Blvd & Jane St, York", 1615, 1655, 85, 700),
            OcrLine("Accept", 1800, 1840, 383, 510),
            OcrLine("Sunnybrook Park", 1905, 1930, 300, 555),
        )
        val r = OfferParser.parse(OfferParser.cardFromOcr(lines, 2000)!!) as ReadResult.Read
        assertEquals("Little Caesars (370 Steeles Ave W)", r.offer.pickup)
        assertEquals("Black Creek Blvd & Jane St, York", r.offer.dropoff)
        assertEquals(53, r.offer.minutes)
        assertEquals(2, r.offer.orders)
    }

    @Test fun noPlacesWhenCardEndsAtTripLine() {
        val o = read("$6.07", "23 min (11.5 km) total")
        assertEquals(null, o.pickup)
        assertEquals(null, o.dropoff)
    }

    /** 2026-10-28 6:21: an "Add a delivery" card; every number is what it adds. */
    @Test fun addOnOffer() {
        val o = read(
            "Add a delivery", "Exclusive", "+ $5.10", "including estimated tip", "+ 13 min (+ 3.5 km) total",
            "Booster Juice (5937 Leslie St)", "Empress Ave & Wilfred Ave, North", "York", "Accept",
        )
        assertEquals(BigDecimal("5.10"), o.pay)
        assertEquals(13, o.minutes)
        assertEquals(BigDecimal("3.5"), o.km)
        assertTrue(o.addOn)
        assertEquals("Booster Juice (5937 Leslie St)", o.pickup)
        assertEquals("Empress Ave & Wilfred Ave, North York", o.dropoff)
        val e = Scorer.score(o, Thresholds(minPay = BigDecimal.ZERO))
        assertEquals("\$23.54/hr · \$1.46/km", e.ratesText)
        // OCR spacing variants of the same line.
        assertEquals(13, read("+$5.10", "+13 min (+3.5 km) total").minutes)
    }

    /** 2026-10-28 6:33: a three-order trip over an hour. */
    @Test fun hoursAndThreeOrders() {
        val o = read(
            "Delivery (3)", "Exclusive", "$19.02", "including estimated tip", "1 hr 1 min (14.6 km) total",
            "My Sushi (Yonge St)", "Raglan Ave & St Clair Ave W, Toronto", "Accept",
        )
        assertEquals(61, o.minutes)
        assertEquals(3, o.orders)
        assertTrue(o.stacked)
        assertFalse(o.addOn)
        val e = Scorer.score(o, Thresholds())
        assertEquals(Verdict.RED, e.verdict)
        // 61 min + 2 min pickup wait per order (3) = 67 min.
        assertEquals("\$17.03/hr · \$1.30/km", e.ratesText)
        assertEquals(120, read("$30.00", "2 hr (40 km) total").minutes)
        assertEquals(75, read("$30.00", "1 hour 15 min (40 km) total").minutes)
    }

    /**
     * 2026-10-28 9:38: "$13.54 · Delivery (2) · 1 hr 3 min (38.3 km) total" got eh. at $270.80/hr:
     * the hour was dropped and the trip scored as 3 minutes. Uber's "1" reads as l or I.
     */
    @Test fun hourWithALetterForTheOne() {
        val card = arrayOf("Delivery (2)", "$13.54", "including estimated tip")
        for (trip in listOf("1 hr 3 min (38.3 km) total", "l hr 3 min (38.3 km) total", "I hr 3 min (38.3 km) total", "|hr 3min (38.3km) total")) {
            val o = read(*card, trip, "Ziyafet Kebab Modern Turkish", "Cuisine", "Church St & Dundas St E, Toronto", "Match")
            assertEquals(trip, 63, o.minutes)
            assertEquals(2, o.orders)
            val e = Scorer.score(o, Thresholds())
            assertEquals(Verdict.RED, e.verdict)
            // 63 min + 2 min pickup wait per order (2) = 67 min.
            assertEquals("\$12.13/hr · \$0.35/km", e.ratesText)
        }
        // An hour that can't be read at all is can't read., never "3 min".
        for (trip in listOf("? hr 3 min (38.3 km) total", "hr 3 min (38.3 km) total", "Q hr 3 min (38.3 km) total")) {
            assertTrue(trip, OfferParser.parse(listOf(*card, trip)) is ReadResult.Unreadable)
        }
        assertEquals(13, read("$5.10", "13 min (3.5 km) total", "Kebab House (Church St)", "Accept").minutes)
    }

    /**
     * 2026-10-29 4:55: "$19.04 · Delivery (2) · 1 hr 12 min (25.0 km) total" got eh. at $190.40/hr:
     * text recognition ran "hr" into "12", and the trip was scored as 2 minutes (+4 for 2 orders).
     */
    @Test fun hourRunIntoTheMinutes() {
        val card = arrayOf("Delivery (2)", "Exclusive", "\$19.04", "including estimated tip")
        val places = arrayOf("Chinese Halal Restaurant 中华牛羊馆", "(Ravel Rd)", "Oak St & Tubman Ave, Toronto", "Accept")
        for (trip in listOf("1 hr12 min (25.0 km) total", "1hr12min (25.0km) total", "l hr12 min (25.0 km) total")) {
            val o = read(*card, trip, *places)
            assertEquals(trip, 72, o.minutes)
            assertEquals(trip, 2, o.orders)
        }
        // At the courier's rules ($17.50/hr, 10% drive back): 72 + 7 + 4 = 83 min, 27.5 km, as the
        // phone showed when it read the card right.
        val e = Scorer.score(
            read(*card, "1 hr 12 min (25.0 km) total", *places),
            Thresholds(minHourly = BigDecimal("17.50"), extraKmPercent = 10),
        )
        assertEquals(Verdict.RED, e.verdict)
        assertEquals("\$13.76/hr · \$0.69/km", e.ratesText)
        // An hours word whose number was lost is can't read., never "2 min".
        assertTrue(OfferParser.parse(listOf(*card, "hr12 min (25.0 km) total")) is ReadResult.Unreadable)
    }

    /**
     * 2026-11-01 14:54: the Shamshiri Thornhill offer ($23.02, Delivery (2), 31.0 km) was logged at
     * 83 min, then 3 s later at 803 min ($1.72/hr). At the courier's rules (20% drive back, 2 min
     * buffer, 2 orders) 803 is 664 of Uber's minutes, 11 hr 4 min, where 83 is 1 hr 4 min: a glyph
     * read against the "1". The exact line wasn't in the export, so these are what it could have been.
     */
    @Test fun elevenHourTripIsUnreadable() {
        val card = arrayOf("Delivery (2)", "\$23.02", "including estimated tip")
        val places = arrayOf("Shamshiri Thornhill", "Butterfly Hts & McMichael Ave, Kleinburg", "Accept")
        for (trip in listOf("l1 hr 4 min (31.0 km) total", "|1 hr 4 min (31.0 km) total", "11 hr 4 min (31.0 km) total")) {
            assertTrue(trip, OfferParser.parse(listOf(*card, trip, *places)) is ReadResult.Unreadable)
        }
        val o = read(*card, "1 hr 4 min (31.0 km) total", *places)
        assertEquals(64, o.minutes)
        val e = Scorer.score(o, Thresholds(waitBufferMin = 2, extraKmPercent = 20, priority = Priority.PER_KM))
        assertEquals(83, e.effectiveMinutes)
        assertEquals("\$16.64/hr · \$0.62/km", e.ratesText)
        // Up to 4 hours is a trip Uber could offer.
        assertEquals(240, read("\$60.00", "4 hr (90 km) total").minutes)
        assertTrue(OfferParser.parse(listOf("\$60.00", "5 hr (90 km) total")) is ReadResult.Unreadable)
    }

    /** A time too short for the distance (over 100 km/h) is a misread: can't read., not $190.40/hr. */
    @Test fun impossibleSpeedIsUnreadable() {
        for (trip in listOf("2 min (25.0 km) total", "12 min (25.0 km) total")) {
            assertTrue(trip, OfferParser.parse(listOf("\$19.04", trip)) is ReadResult.Unreadable)
        }
        // Exactly 100 km/h still reads.
        assertEquals(15, read("\$19.04", "15 min (25.0 km) total").minutes)
    }

    @Test fun tripWithoutATimeIsUnreadable() {
        assertTrue(OfferParser.parse(listOf("$6.07", "hr (11.5 km) total")) is ReadResult.Unreadable)
    }

    /** 2026-10-28 6:35: one offer logged twice because its restaurant read two ways. */
    @Test fun placeNamesMatchDespiteOcrSlips() {
        assertTrue(samePlace("ARAİTaiker Taiwanese Fried", "AITaiker Taiwanese Fried"))
        assertTrue(samePlace("Kakuya (Yonge St)", "Kakuya (Yonge St.)"))
        assertTrue(samePlace(null, "Kakuya (Yonge St)"))
        assertFalse(samePlace("Kakuya (Yonge St)", "Ono Poke Bar (Yonge & Finch)"))
        assertFalse(samePlace("Burger King (1607 Birchmount Road)", "Booster Juice (5937 Leslie St)"))
    }

    /** The card's new reasons ("Short on $/km", "Under $5.50 minimum") must never read back as a place either. */
    @Test fun ownReasonLinesAreNotAPlace() {
        for (reason in listOf("Short on \$/km", "Under \$5.50 minimum", "Under your \$20", "Clears your \$20", "\$0.53/km")) {
            val o = read("\$9.40", "22 min (6.8 km) total", "nah.", reason, "Kakuya (Yonge St)", "Accept")
            assertEquals(reason, "Kakuya (Yonge St)", o.pickup)
            assertEquals(reason, null, o.dropoff)
        }
    }

    /** 2026-10-28 6:21: "can't read." (nahmeter's own card) was logged as the restaurant. */
    @Test fun ownVerdictCardIsNotAPlace() {
        val o = read("+ $5.10", "+ 13 min (+ 3.5 km) total", "can't read.", "Check this offer yourself", "Booster Juice (5937 Leslie St)", "Accept")
        assertEquals("Booster Juice (5937 Leslie St)", o.pickup)
        assertEquals(null, o.dropoff)
    }

    /** The verdict words as the card shows them ("nah. meh. bet!") must never read back as a place. */
    @Test fun verdictWordsAreNotAPlace() {
        for (word in listOf("bet!", "meh.", "nah.", "can't read.")) {
            val o = read("\$9.40", "22 min (6.8 km) total", word, "Kakuya (Yonge St)", "Accept")
            assertEquals(word, "Kakuya (Yonge St)", o.pickup)
            assertEquals(word, null, o.dropoff)
        }
    }

    /** The verdict card's flag line ("Flagged: slow pickup") must never read back as a place either. */
    @Test fun ownFlagLineIsNotAPlace() {
        for (line in listOf("Flagged: slow pickup", "Flagged: was closed")) {
            val o = read("\$9.40", "22 min (6.8 km) total", "nah.", line, "Kakuya (Yonge St)", "Accept")
            assertEquals(line, "Kakuya (Yonge St)", o.pickup)
            assertEquals(line, null, o.dropoff)
        }
    }

    /** A flag follows its restaurant through text-recognition slips, but each location is its own. */
    @Test fun restaurantFlags() {
        val flags = listOf(
            FlaggedPlace("Kakuya (Yonge St)", PlaceFlag.SLOW),
            FlaggedPlace("McDonald's (Steeles & Hilda)", PlaceFlag.CLOSED),
        )
        assertEquals(PlaceFlag.SLOW, flagFor("Kakuya (Yonge St.)", flags)?.flag)
        assertEquals(PlaceFlag.CLOSED, flagFor("McDonald's (Steeles & Hilda)", flags)?.flag)
        assertEquals(null, flagFor("McDonald's (Yonge St)", flags))
        assertEquals(null, flagFor("Ono Poke Bar (Yonge & Finch)", flags))
        // Unknown, or nothing to compare: never a match (samePlace would say yes).
        assertEquals(null, flagFor(null, flags))
        assertEquals(null, flagFor("中华牛羊馆", flags))
        assertEquals(null, flagFor("Kakuya (Yonge St)", listOf(FlaggedPlace("中华牛羊馆", PlaceFlag.SLOW))))
        assertEquals(null, flagFor("Kakuya (Yonge St)", emptyList()))
        assertTrue(canFlag("Chinese Halal Restaurant 中华牛羊馆"))
        assertFalse(canFlag("中华牛羊馆"))
        assertFalse(canFlag(null))
    }

    // 2026-11-01 3:08: Uber Driver's screens, offline and online, from the courier's screenshots.
    private val offlineMap = listOf(
        "GREENSBOROUGH", "\$124.40", "Today", "Richmond", "Markham", "ROWNRIDGE", "AGINCOURT", "North York",
        "Scarborough", "GO", "Uber Eats Pro Platinum", "Unlock Diamond", "100%", "2 / 750 pts", "See driving time", "Waybill",
    )
    private val offlineHome = listOf(
        "You're offline", "Ready to go?", "Richmond", "Markham", "OWNRIDGE", "AGINCOURT", "North York", "Opportunities",
        "Earnings", "Earnings trends for deliveries in", "Pleasant View/Steeles", "Explore the best times and places to deliver",
        "Go Online", "Home", "Discover", "Earnings", "Inbox", "Menu",
    )
    private val tripPlanner = listOf(
        "Trip Planner", "Unlock Diamond", "100%", "2 / 750 pts", "Later Today", "See Earnings Trends",
        "See upcoming promotions", "See driving time", "Waybill", "GO OFFLINE",
    )
    private val onlineMapLabels = listOf(
        "\$124.40", "MILLIKEN WEST", "LESLIE ST", "DENISON ST", "JOHN ST", "GLEN", "STEELES", "Cummer Park", "Community",
        "Centre", "FINCH AVE E", "ON-404 S", "VICTORIA PARK AVE", "BAYVIEW", "VILLAGE", "SHEPPARD AVE E", "HENRY FARM",
        "MACDONALD CAR", "SILVER HILLS",
    )

    @Test fun uberOffline20261101() {
        // The map with the big GO button: the button is the only sign it's offline.
        assertEquals(StatusRead(OnlineState.OFFLINE, "GO"), OfferParser.onlineStatus(offlineMap))
        assertEquals(StatusRead(OnlineState.OFFLINE, "You're offline"), OfferParser.onlineStatus(offlineHome))
    }

    @Test fun uberOnline20261101() {
        assertEquals(StatusRead(OnlineState.ONLINE, "GO OFFLINE"), OfferParser.onlineStatus(tripPlanner))
        assertEquals(
            StatusRead(OnlineState.ONLINE, "You're online"),
            OfferParser.onlineStatus(onlineMapLabels + listOf("You're online", "Unlock Diamond", "100%", "2 / 750 pts")),
        )
        assertEquals(
            StatusRead(OnlineState.ONLINE, "Finding trips"),
            OfferParser.onlineStatus(onlineMapLabels + listOf("Finding trips", "Unlock Diamond", "100%", "2 / 750 pts")),
        )
    }

    /** The earnings figure above Uber's map, online and offline: it goes up when a delivery pays. */
    @Test fun uberEarnings20261101() {
        assertEquals(BigDecimal("124.40"), OfferParser.uberEarnings(offlineMap))
        assertEquals(BigDecimal("124.40"), OfferParser.uberEarnings(onlineMapLabels + listOf("Finding trips", "Unlock Diamond")))
        assertEquals(BigDecimal("124.40"), OfferParser.uberEarnings(onlineMapLabels + listOf("You're online")))
        // Text recognition slips in the amount.
        assertEquals(BigDecimal("124.40"), OfferParser.uberEarnings(listOf("\$l24.40", "Finding trips")))
        assertEquals(BigDecimal("124.40"), OfferParser.uberEarnings(listOf("\$124,40", "Finding trips")))
        // A map boost isn't earnings.
        assertEquals(BigDecimal("124.40"), OfferParser.uberEarnings(onlineMapLabels + listOf("+\$2.50", "Finding trips")))
    }

    @Test fun uberEarningsNeverGuessed() {
        // No online or offline line on the screen: maybe an earnings page or an offer card.
        assertEquals(null, OfferParser.uberEarnings(onlineMapLabels))
        assertEquals(null, OfferParser.uberEarnings(listOf("Delivery", "\$6.07", "including estimated tip", "23 min (11.5 km) total", "Accept")))
        // No amount.
        assertEquals(null, OfferParser.uberEarnings(offlineHome))
        // Two different amounts: which one?
        assertEquals(null, OfferParser.uberEarnings(listOf("\$124.40", "\$56.10", "Finding trips")))
    }

    @Test fun suspectRows() {
        // One offer read as 1.9 km in the 2026-11-04 log: $5.49/km.
        assertTrue(OfferParser.suspect(BigDecimal("5.49"), "Kakuya (Yonge St)", "Yonge St, Markham"))
        assertFalse(OfferParser.suspect(BigDecimal("3.00"), "Kakuya (Yonge St)", "Yonge St, Markham"))
        assertTrue(OfferParser.suspect(BigDecimal("1.20"), "Khorak Supermarket (6125 Yonge Sy", "Annette St & Indian Road Cres, Toronto"))
        assertTrue(OfferParser.suspect(BigDecimal("1.20"), null, "5831 THORNHILL"))
        assertFalse(OfferParser.suspect(null, null, null))
    }

    /** What text recognition may make of the same lines: a curly or missing apostrophe, a button's icon or ring. */
    @Test fun uberStatusOcrVariants() {
        assertEquals(OnlineState.ONLINE, OfferParser.onlineStatus(listOf("You’re online"))?.state)
        assertEquals(OnlineState.ONLINE, OfferParser.onlineStatus(listOf("Youre online"))?.state)
        assertEquals(OnlineState.ONLINE, OfferParser.onlineStatus(listOf("FINDING TRIPS"))?.state)
        assertEquals(OnlineState.OFFLINE, OfferParser.onlineStatus(listOf("You’re offline"))?.state)
        assertEquals(OnlineState.OFFLINE, OfferParser.onlineStatus(listOf("@ Go Online"))?.state)
        assertEquals(OnlineState.OFFLINE, OfferParser.onlineStatus(listOf("(GO)"))?.state)
        assertEquals(OnlineState.ONLINE, OfferParser.onlineStatus(listOf("GO  OFFLINE"))?.state)
    }

    @Test fun uberStatusNeedsAWholeLine() {
        // An offer card, and lines that only contain the words, say nothing about the status.
        assertEquals(null, OfferParser.onlineStatus(listOf("Delivery", "\$6.07", "including estimated tip", "23 min (11.5 km) total", "Accept")))
        assertEquals(null, OfferParser.onlineStatus(listOf("Go to Earnings", "Gordon St", "Explore the best times to go online", "GOLF RD")))
        assertEquals(null, OfferParser.onlineStatus(emptyList()))
        // Both at once (a screen changing over): no guess.
        assertEquals(null, OfferParser.onlineStatus(listOf("You're online", "GO")))
    }

    // Uber's offer notification (what Android Auto shows on the car screen). Its real wording isn't
    // known yet, so these are shapes, not real cases: replace them with lines from the diagnostics
    // log ("Uber notification") once one is pasted.

    @Test fun notificationWithPayAndTripOnOneLine() {
        val card = OfferParser.notificationCard(listOf("Delivery", "\$7.50 · 23 min (11.5 km) total", "Pizza Nova · Finch Ave W, North York"))
        assertEquals(listOf("Delivery", "\$7.50", "23 min (11.5 km) total", "Pizza Nova", "Finch Ave W, North York"), card)
        val o = read(*card.toTypedArray())
        assertEquals(BigDecimal("7.50"), o.pay)
        assertEquals(23, o.minutes)
        assertEquals("Pizza Nova", o.pickup)
        assertEquals("Finch Ave W, North York", o.dropoff)
    }

    @Test fun notificationExpandedTextRepeatsTheShortOne() {
        // Title, text, then the expanded text with the same line and more: each line once.
        val card = OfferParser.notificationCard(
            listOf("\$12.40 including estimated tip", "1 hr 1 min (14.6 km) total", "1 hr 1 min (14.6 km) total\nDelivery (2)"),
        )
        assertEquals(listOf("\$12.40 including estimated tip", "1 hr 1 min (14.6 km) total", "Delivery (2)"), card)
        val o = read(*card.toTypedArray())
        assertEquals(61, o.minutes)
        assertEquals(2, o.orders)
    }

    @Test fun notificationWithoutTripIsNoOffer() {
        assertEquals(ReadResult.NoOffer, OfferParser.parse(OfferParser.notificationCard(listOf("Uber", "You're online", "Finding trips"))))
    }

    @Test fun notificationWithTripButNoPayIsUnreadable() {
        // Never a guess: an offer without a readable pay is can't read.
        assertTrue(OfferParser.parse(OfferParser.notificationCard(listOf("New request • 23 min (11.5 km) total"))) is ReadResult.Unreadable)
    }
}
