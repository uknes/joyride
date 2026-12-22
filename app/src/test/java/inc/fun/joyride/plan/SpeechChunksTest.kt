package inc.`fun`.joyride.plan
import org.junit.Assert.*
import org.junit.Test
class SpeechChunksTest {
    @Test fun streamsBeforeEnd() {
        val chunker=SpeechChunks()
        assertTrue(chunker.add("I can help").isEmpty())
        assertEquals(listOf("I can help you."),chunker.add(" you. Here"))
        assertEquals(listOf("Here is the rest."),chunker.add(" is the rest.",true))
    }
    @Test fun neverSpeaksControlEnvelope() {
        val chunker=SpeechChunks()
        assertTrue(chunker.add(" ").isEmpty())
        assertTrue(chunker.add("{\"action\":\"tap\",").isEmpty())
        assertTrue(chunker.add("\"value\":\"Search\"}",true).isEmpty())
    }
}
