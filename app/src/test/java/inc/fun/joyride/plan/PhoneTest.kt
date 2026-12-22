package inc.`fun`.joyride.plan
import org.junit.Test
import org.junit.Assert.*

class PhoneTest {
    @Test fun choosesVisibleFastModel() {
        val m = listOf(PlanResponses.Model("x","Mini"),PlanResponses.Model("y","Instant"))
        assertEquals("y",Phone.fastest(m)?.slug)
        assertNull(Phone.fastest(emptyList()))
    }
    @Test fun rejectsCommandsOutsideList() {
        for (raw in listOf("hello", """{"action":"shell","value":"anything"}""",
            """{"action":"dial","value":"*123#"}""","""{"action":"timer","value":"-1"}""",
            """{"action":"tap","value":""}""","""{"action":"scroll","value":"left"}""")) assertNull(Phone.parse(raw))
        assertEquals("maps",Phone.parse("""{"action":"maps","value":"Fes"}""")?.action)
    }
}
