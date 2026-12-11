package dev.edmel.offerchecker.core

import java.math.BigDecimal

/**
 * Turns the text inside an Uber Eats offer card into an [Offer].
 *
 * All patterns live here so a change in Uber's wording is a one-file fix.
 * Built from the 2026-10-28 offer screenshot.
 */
object OfferParser {
    /**
     * "$6.07", "$ 6.07", "CA$6.07", optionally followed by "including estimated tip".
     * Tolerates stray symbols before the "$" that screen text recognition adds (e.g. "|$6.05").
     */
    private val PAY = Regex(
        """^[^\w$]*(?:CA)?\$\s?(\d{1,3}(?:\.\d{2})?)(?:\s*\(?\s*including estimated tip\w?\s*\)?)?$""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * "23 min (11.5 km) total". Also accepts what text recognition makes of it:
     * "(" read as "C", "[" or "{", missing brackets or spaces ("43min (13.6km)total", "1 hr12 min"),
     * and letters for digits in the time ("l hr 3 min": Uber's "1" has no foot and reads as l or I).
     * Groups: 1 hours, 2 minutes after the hours, 3 minutes alone, 4 km.
     */
    private val TRIP = Regex(
        """(?:(?<![a-z])([0-9lIi|O]{1,2})\s*h(?:r|rs|our|ours)?\.?\s*(?:([0-9lIi|O]{1,3})\s*min\.?)?|(?<![a-z])([0-9lIi|O]{1,3})\s*min\.?)?\s*[(\[{C]?\s*\+?\s*(\d+(?:[.,]\d+)?)\s*km\s*[)\]}]?\s*total""",
        RegexOption.IGNORE_CASE,
    )

    /** An hours word in the trip line ("hr", or "hr12"): if its number wasn't read, the minutes alone are wrong. */
    private val HOURS_WORD = Regex("""(?<![a-z])h(?:r|rs|our|ours)(?![a-z])""", RegexOption.IGNORE_CASE)

    /** Faster than this (km/h, over the whole trip) is a misread time, not a real offer. */
    private val MAX_KMH = BigDecimal(100)

    /**
     * More hours than this is a misread time: an Uber Eats trip doesn't take half a day. The clock
     * icon read as "l" or "|" against the "1" turns "1 hr 4 min" into 11 hr 4 min (2026-11-01).
     */
    private const val MAX_HOURS = 4

    /** "l" → 1, "O" → 0: a time number as text recognition may have read it. */
    private fun timeNumber(s: String): Int? =
        s.map { LOOKALIKES[it] ?: it }.joinToString("").takeIf { it.isNotEmpty() }?.toIntOrNull()

    /** A line that is shaped like the trip line even if its numbers can't be read. */
    private val TRIP_LIKE = Regex("""(min|hr|hour).*km.*total""", RegexOption.IGNORE_CASE)

    /** How many orders: "Delivery (3)", "Package (2)", "×2", "2 orders". */
    private val ORDER_COUNT = Regex(
        """(?:[×x]\s?([2-9])\b)|(?:\b([2-9]|two|three)\s+(?:orders|deliveries|pickups|packages)\b)|(?:\b(?:package|packages|delivery|deliveries|orders?)\s*\(\s*([2-9])\s*\))""",
        RegexOption.IGNORE_CASE,
    )

    /** An add-on to a trip already accepted: "Add a delivery", with "+ $5.10" and "+ 13 min (+ 3.5 km)". */
    private val ADD_ON = Regex("""add a delivery|add-on|^\W*\+\s*\$""", RegexOption.IGNORE_CASE)

    /** Markers of a stacked (multi-order) offer, e.g. "Package (2)", "×2", "2 orders". */
    private val STACKED = Regex(
        """(?:[×x]\s?[2-9]\b)|(?:\b(?:[2-9]|two|three)\s+(?:orders|deliveries|pickups|packages)\b)|(?:\b(?:package|packages|delivery|deliveries|orders?)\s*\(\s*[2-9]\s*\))""",
        RegexOption.IGNORE_CASE,
    )

    private fun lines(texts: List<String>): List<String> =
        texts.flatMap { it.split('\n') }
            .map { it.replace(' ', ' ').trim() }
            .filter { it.isNotEmpty() }

    /**
     * Uber Driver's own words for online and offline (screenshots, 2026-11-01): "You're online",
     * "Finding trips" and the Trip Planner's "GO OFFLINE"; "You're offline", "Ready to go?", the
     * home screen's "Go Online" button and the map's big "GO" button. Whole lines only, so a
     * sentence or street name with "go" in it never counts.
     */
    private val ONLINE_LINE = Regex("""you'?re online|finding trips|go offline""", RegexOption.IGNORE_CASE)
    private val OFFLINE_LINE = Regex("""you'?re offline|ready to go\??|go online|go""", RegexOption.IGNORE_CASE)

    /**
     * Whether Uber's screen says the courier is online or offline, and the line that says it.
     * Null when no line says, or when lines say both (a screen changing over): never a guess.
     * Text recognition may curl or drop the apostrophe, and read a button's icon or ring as a
     * symbol at either end ("@ Go Online", "(GO)").
     */
    fun onlineStatus(texts: List<String>): StatusRead? {
        val found = lines(texts).mapNotNull { line ->
            val l = line.replace('’', '\'').replace('‘', '\'').replace(Regex("""\s+"""), " ")
                .trim { !it.isLetterOrDigit() && it != '?' }
            when {
                ONLINE_LINE.matches(l) -> StatusRead(OnlineState.ONLINE, line)
                OFFLINE_LINE.matches(l) -> StatusRead(OnlineState.OFFLINE, line)
                else -> null
            }
        }
        val state = found.firstOrNull()?.state ?: return null
        return if (found.all { it.state == state }) found.first() else null
    }

    /** Uber's earnings figure: a line that is only a dollar amount with cents. Not "+$2.50" (a map boost). */
    private val EARNINGS = Regex("""^[^\w$+]*(?:CA)?\$\s?(\d{1,4}\.\d{2})$""")

    /**
     * What Uber's map says you've earned today ("$124.40" above the map, screenshots 2026-11-01).
     * Only on a screen that also says online or offline ([onlineStatus]: the map or home screen,
     * never an earnings page or an offer card), and only when exactly one amount stands alone on a
     * line. Otherwise null: never a guess. It goes up when a delivery pays, which is how nah.meter
     * knows a trip ended.
     */
    fun uberEarnings(texts: List<String>): BigDecimal? {
        val ls = lines(texts)
        if (onlineStatus(ls) == null) return null
        return ls.mapNotNull { EARNINGS.matchEntire(fixPayDigits(it))?.groupValues?.get(1)?.toBigDecimalOrNull() }
            .distinct().singleOrNull()
    }

    /** More than this per km is almost always a misread km (one offer read as 1.9 km, $5.49/km). */
    private val SUSPECT_PER_KM = BigDecimal(3)

    /**
     * Whether a logged offer looks misread, for the CSV: over $3/km, a restaurant name cut off
     * inside its brackets ("Khorak Supermarket (6125 Yonge Sy"), or a drop-off with no area after a
     * comma ("5831 THORNHILL").
     */
    fun suspect(perKm: BigDecimal?, pickup: String?, dropoff: String?): Boolean =
        (perKm != null && perKm > SUSPECT_PER_KM) ||
            (pickup != null && pickup.count { it == '(' } != pickup.count { it == ')' }) ||
            (dropoff != null && ',' !in dropoff)

    /** True if this text contains an offer's "min (… km) total" line, readable or not. */
    fun isTripLine(text: String): Boolean = lines(listOf(text)).any { TRIP_LIKE.containsMatchIn(it) }

    /** True if any text is a standalone pay amount. */
    fun containsPay(texts: List<String>): Boolean = payValues(lines(texts)).isNotEmpty()

    /**
     * Standalone pay amounts. Also tries each line joined with the next, for apps that
     * draw "$" and "5.50" as separate text pieces.
     */
    private fun payValues(lines: List<String>): List<BigDecimal> {
        val candidates = lines + lines.zipWithNext { a, b -> a + b } + lines.zipWithNext { a, b -> "$a $b" }
        return candidates.mapNotNull { PAY.matchEntire(fixPayDigits(it))?.groupValues?.get(1)?.toBigDecimalOrNull() }
    }

    /** "$" then what should be the amount, possibly with letters text recognition mistook for digits. */
    private val PAY_AMOUNT = Regex("""^([^\w$]*(?:CA)?\$\s?)([0-9lIi|OoSsBZ]{1,5}(?:[.,][0-9lIi|OoSsBZ]{2})?)([^0-9.,].*)?$""")
    private val LOOKALIKES = mapOf(
        'l' to '1', 'I' to '1', 'i' to '1', '|' to '1', 'O' to '0', 'o' to '0',
        'S' to '5', 's' to '5', 'B' to '8', 'Z' to '2', ',' to '.',
    )

    /**
     * Undoes text-recognition slips in a pay amount: "$1l.59" → "$11.59", "$11,59" → "$11.59",
     * and a dropped decimal point "$1159" → "$11.59" (Uber always shows cents).
     */
    private fun fixPayDigits(line: String): String {
        val m = PAY_AMOUNT.matchEntire(line) ?: return line
        var amount = m.groupValues[2].map { LOOKALIKES[it] ?: it }.joinToString("")
        if ('.' !in amount && amount.length >= 3) amount = amount.dropLast(2) + "." + amount.takeLast(2)
        return m.groupValues[1] + amount + m.groupValues[3]
    }

    /**
     * Parses the texts of one card. Text outside the card (map labels, street names)
     * must not be passed in; the caller limits [cardTexts] to the card.
     */
    fun parse(cardTexts: List<String>): ReadResult {
        val lines = lines(cardTexts)
        if (lines.none { TRIP_LIKE.containsMatchIn(it) }) return ReadResult.NoOffer

        val (tripLine, trip) = lines.firstNotNullOfOrNull { l -> TRIP.find(l)?.let { l to it } }
            ?: return ReadResult.Unreadable(lines)
        // The largest $ value inside the card is the pay.
        val pay = payValues(lines).maxOrNull()
            ?: return ReadResult.Unreadable(lines)
        // "1 hr 1 min" = 61; "1 hr" = 60; "23 min" = 23.
        val hours = timeNumber(trip.groupValues[1])
        val mins = timeNumber(trip.groupValues[2].ifEmpty { trip.groupValues[3] })
        // "? hr 3 min" with the hours unreadable: 3 minutes would be a guess, and a wildly good one.
        if (hours == null && HOURS_WORD.containsMatchIn(tripLine.substringBefore("km"))) {
            return ReadResult.Unreadable(lines)
        }
        // "l1 hr 4 min": a stray glyph joined the hours. 11 hours would be a guess, and a wildly bad one.
        if (hours != null && hours > MAX_HOURS) return ReadResult.Unreadable(lines)
        val minutes = if (hours == null && mins == null) null else (hours ?: 0) * 60 + (mins ?: 0)
        val km = trip.groupValues[4].replace(',', '.').toBigDecimalOrNull()
        if (minutes == null || minutes <= 0 || km == null || km < BigDecimal.ZERO) {
            return ReadResult.Unreadable(lines)
        }
        // 25 km in 2 min: a digit of the time was lost, so any verdict would be a guess.
        if (km.multiply(BigDecimal(60)) > MAX_KMH.multiply(BigDecimal(minutes))) {
            return ReadResult.Unreadable(lines)
        }
        val orders = lines.firstNotNullOfOrNull { ORDER_COUNT.find(it) }?.let { m ->
            when (val n = m.groupValues.drop(1).first { it.isNotEmpty() }.lowercase()) {
                "two" -> 2
                "three" -> 3
                else -> n.toInt()
            }
        } ?: if (lines.any { STACKED.containsMatchIn(it) }) 2 else 1
        val addOn = lines.any { ADD_ON.containsMatchIn(it) }
        val (pickup, dropoff) = places(lines)
        return ReadResult.Read(
            Offer(pay, minutes, km, orders > 1, pickup, dropoff, orders = orders, addOn = addOn),
            lines,
        )
    }

    /** The card's buttons: the place lines end here. */
    private val STOP = Regex("""^\W*(accept|match|decline|reject)\b""", RegexOption.IGNORE_CASE)

    /**
     * Card furniture that isn't a place, and nahmeter's own verdict card if a screenshot caught it
     * ("can't read.", "meh.", "Check this offer yourself", "Under your $20 ·", "Flagged: slow pickup").
     * "Orders have the same drop-off" is Uber's note under the area on some multi-order cards.
     */
    private val NOT_A_PLACE = Regex(
        """customer verification|including estimated tip|exclusive|add a delivery|^\W*(delivery|package)\b|\$\s?\d|""" +
            """^\W*(bet|meh|nah|can'?t read)\W*$|check this offer|under your|clears your|pays the hour|short on \$/km|add-on ·|flagged:|""" +
            """orders have the same|same drop-?off""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * The route icon left of the place lines, as text recognition reads it: the restaurant's circle
     * with its stem down ("9 Shawarma Royale", "P Ramona's Kitchen", "t Charlie's Tea") and the
     * drop-off's square with the stem up ("o Finch Ave W", "b Yonge St"). Not "3": "3 Mariachis".
     */
    private val ROUTE_ICON = Regex("""^[obPpqt69]\s+(?=\S)""")

    /**
     * The restaurant and the drop-off area: the lines between the trip line and the card's button.
     * The restaurant comes first; Uber wraps a long name over two lines, and the second part has a
     * bracket in it ("Khaki Restaurant North York (Yonge" / "Street)", "Millstone Rice Rolls" /
     * "(Richmond Hill)"), which the area ("Fennell St & Sheppard Ave W, North York") never has.
     * The rest is the drop-off, also wrapped at times.
     */
    private fun places(lines: List<String>): Pair<String?, String?> {
        val start = lines.indexOfFirst { TRIP_LIKE.containsMatchIn(it) }
        if (start < 0) return null to null
        val places = lines.drop(start + 1)
            .takeWhile { !STOP.containsMatchIn(it) }
            .map { it.replace(ROUTE_ICON, "") }
            .filter { it.count(Char::isLetter) >= 3 && !NOT_A_PLACE.containsMatchIn(it) && !TRIP_LIKE.containsMatchIn(it) }
            .distinct()
        if (places.isEmpty()) return null to null
        // A name cut short with no closing line ("3 Mariachis Express (") keeps the area out of it.
        var next = 1
        while (next < places.size && places[next].any { it == '(' || it == ')' }) next++
        val name = places.take(next).joinToString(" ")
        // Uber wraps one address over lines ("…, North" / "York"), so the lines join with a space.
        val dropoff = places.drop(next).joinToString(" ").trim().trimEnd(',').ifEmpty { null }
        return name.trimEnd(',') to dropoff
    }

    /** What a notification puts between pieces on one line: "$7.50 · 23 min (11.5 km) total". */
    private val NOTIFICATION_SEPARATOR = Regex("""\s*[·•|]\s*""")

    /**
     * The lines of an Uber notification (its title, text, expanded text and the car screen's
     * text, in that order), as card lines for [parse]: one piece per line, so a pay amount that
     * shares a line with the trip ("$7.50 · 23 min (11.5 km) total") stands alone, and each line
     * once (the expanded text repeats the short one). Notification text is exact, not OCR.
     *
     * Uber's offer notification is what Android Auto shows on the car screen. Its real wording
     * isn't known yet: the reader logs every Uber notification so this can follow real text.
     */
    fun notificationCard(texts: List<String>): List<String> =
        lines(texts).flatMap { it.split(NOTIFICATION_SEPARATOR) }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    /**
     * Picks the offer card's lines out of a whole-screen OCR result: the trip line plus the
     * lines just above it (pay, "including estimated tip"), so map labels elsewhere are ignored.
     * Of the dollar amounts there, only the one in the largest text is kept as the pay.
     * Returns null when no trip line was recognised.
     */
    fun cardFromOcr(lines: List<OcrLine>, screenHeight: Int): List<String>? {
        val (band, pay) = ocrBand(lines, screenHeight) ?: return null
        val pays = band.filter { containsPay(listOf(it.text)) }
        // Uber's pay is the biggest text on the card. Other dollar amounts in the band come from
        // whatever is behind the pop-up (a web page, another app), so drop them.
        val above = band.filter { it == pay || it !in pays }.sortedBy { it.top }
        return (above + placeLines(lines, screenHeight)).map { it.text }
    }

    /**
     * The lines under the trip line, down to the card's button: the restaurant and drop-off area.
     * Only lines starting near the trip line's left edge, so map labels beside the card stay out:
     * left of it ("ort", "UI") and right of it, where the map shows past the card's edge ("brt",
     * "Pai", "ark", 2026-11-01), which would otherwise be taken for the restaurant.
     */
    private fun placeLines(lines: List<OcrLine>, screenHeight: Int): List<OcrLine> {
        val trip = lines.firstOrNull { isTripLine(it.text) } ?: return emptyList()
        val bottom = trip.bottom + (screenHeight * OCR_BELOW).toInt()
        val slack = trip.bottom - trip.top
        val below = lines.filter { it.top >= trip.bottom - 4 && it.top <= bottom }.sortedBy { it.top }
        // The button is centred, right of where the place lines start, so find it before filtering.
        val stop = below.indexOfFirst { STOP.containsMatchIn(it.text) }
        val card = if (stop >= 0) below.take(stop + 1) else below
        if (trip.right == 0) return card
        val middle = (trip.left + trip.right) / 2
        return card.filter { STOP.containsMatchIn(it.text) || it.left in (trip.left - slack)..middle }
    }

    /**
     * Where the offer card's top edge is, estimated from the pay line (the card shows one row,
     * the "Delivery" chip, above the pay): used to dock the verdict card just above the offer.
     */
    fun ocrCardTop(lines: List<OcrLine>, screenHeight: Int): Int? {
        val pay = ocrBand(lines, screenHeight)?.second ?: return null
        return pay.top - (pay.bottom - pay.top) * 14 / 10
    }

    /** The lines from 30% of the screen above the trip line down to it, and the pay line among them. */
    private fun ocrBand(lines: List<OcrLine>, screenHeight: Int): Pair<List<OcrLine>, OcrLine?>? {
        val trip = lines.firstOrNull { isTripLine(it.text) } ?: return null
        val bandTop = trip.top - (screenHeight * OCR_BAND).toInt()
        val band = lines.filter { it.top >= bandTop && it.bottom <= trip.bottom + 4 }
        val pay = band.filter { containsPay(listOf(it.text)) }
            .maxWithOrNull(compareBy<OcrLine>({ it.bottom - it.top }, { it.bottom }))
        return band to pay
    }

    /** How far above the trip line (as a share of screen height) the pay can be. */
    private const val OCR_BAND = 0.3

    /** How far below the trip line the restaurant and drop-off lines can be. */
    private const val OCR_BELOW = 0.25
}
