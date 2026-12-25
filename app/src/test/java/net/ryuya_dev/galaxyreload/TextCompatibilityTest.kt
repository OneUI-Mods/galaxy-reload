package net.ryuya_dev.galaxyreload

import org.junit.Assert.*
import org.junit.Test

class TextCompatibilityTest {
    @Test
    fun licenseSearchUsesTheDisplayedFieldsAndPreservesNonBreakingSpaces() {
        val entry = LicenseEntry("org.example:core", "Library", "Apache-2.0", "legal/file.txt", "2.5.0")
        for (input in listOf(" LIBRARY ", "EXAMPLE:", "\u2003apache\t", "2.5.0", "\u3000", null)) {
            assertTrue(entry.matches(licenseQuery(input)))
        }
        assertFalse(entry.matches(licenseQuery("file.txt")))
        assertTrue(entry.hasVersion)
        assertFalse(entry.copy(version = "\t \u2003").hasVersion)
        for (space in listOf("\u00a0", "\u2007", "\u202f")) {
            val query = licenseQuery(" $space\t")
            assertEquals(space, query)
            assertFalse(entry.matches(query))
            assertFalse(entry.matches(licenseQuery(space + "Library")))
            val nonBreakingVersion = entry.copy(version = space)
            assertTrue(nonBreakingVersion.hasVersion)
            assertTrue(nonBreakingVersion.matches(query))
        }
    }

    @Test
    fun everyBmpBoundaryRetainsTheJavaStripAndBlankContract() {
        val strip = String::class.java.getMethod("strip")
        val blank = String::class.java.getMethod("isBlank")
        for (code in 0..0xffff) {
            val char = code.toChar()
            val surrounded = "$char-content-$char"
            assertEquals(
                "strip U+${code.toString(16)}",
                strip.invoke(surrounded),
                TextCompatibility.strip(surrounded),
            )
            val single = char.toString()
            assertEquals(
                "blank U+${code.toString(16)}",
                blank.invoke(single),
                TextCompatibility.isBlank(single),
            )
        }
    }

    @Test
    fun nonBreakingSpacesAreContentRatherThanDiscardedRowsOrQueries() {
        for (space in charArrayOf('\u00a0', '\u2007', '\u202f')) {
            assertFalse(TextCompatibility.isBlank(space.toString()))
            assertEquals("$space-title-$space", TextCompatibility.strip("$space-title-$space"))
        }
        assertEquals("title", TextCompatibility.strip("\u2003 title\u2003"))
        assertFalse(TextCompatibility.isBlank("\u0000"))
    }

    @Test
    fun emptySplitRetainsOneElementButDelimiterOnlyInputDoesNot() {
        assertArrayEquals(arrayOf(""), TextCompatibility.split("", ","))
        assertArrayEquals(emptyArray<String>(), TextCompatibility.split(",,,", ","))
        assertArrayEquals(arrayOf("a"), TextCompatibility.split("a,,,", ","))
    }

    @Test
    fun zeroWidthAndPositiveWidthLeadingMatchesFollowJava() {
        assertArrayEquals(arrayOf("a", "b"), TextCompatibility.split("ab", ""))
        assertArrayEquals(arrayOf("", "a"), TextCompatibility.split(",a", ","))
        assertArrayEquals(arrayOf("a", "b"), TextCompatibility.split("ab", "(?=b)"))
    }

    @Test
    fun splitMatchesTheOriginalStringApiAcrossBoundaryInputs() {
        assertThrows(java.util.regex.PatternSyntaxException::class.java) {
            TextCompatibility.split("", "[")
        }
        val original = String::class.java.getMethod("split", String::class.java)
        val inputs =
            arrayOf("", " ", "ab", ",a,,b,,,", "\n", "a\r\nb\n", "\u00a0", "x\u0000y\u0000")
        for (input in inputs) for (regex in arrayOf(",", "\\R", "", "(?=b)", "\u0000", "\\s+")) {
            @Suppress("UNCHECKED_CAST")
            val expected = original.invoke(input, regex) as Array<String>
            assertArrayEquals(
                "input=$input regex=$regex",
                expected,
                TextCompatibility.split(input, regex),
            )
        }
    }
}
