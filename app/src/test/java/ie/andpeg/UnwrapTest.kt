package ie.andpeg

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class UnwrapTest {
    @Test fun joinsLinesThatWereOnlyBrokenForWidth() {
        val text = "  A line that's long enough to have been broken for its width\n  goes on.\n\nTitle\nShort"
        assertEquals(
            listOf("A line that's long enough to have been broken for its width goes on.", "Title\nShort"),
            unwrap(text)
        )
    }

    /** People have to be given the licences word for word. */
    @Test fun keepsEveryWordOfTheLicences() {
        val files = File("src/main/assets/licences").listFiles()!!
        assertEquals(3, files.size)
        for (file in files) {
            val words = Regex("\\S+")
            assertEquals(
                words.findAll(file.readText()).map { it.value }.toList(),
                unwrap(file.readText()).flatMap { p -> words.findAll(p).map { it.value } }
            )
        }
    }
}
