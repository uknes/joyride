package inc.`fun`.joyride.plan

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class PlanResponsesTest {
    @Test fun usesPreviewRequestContract() {
        val input = JSONArray().put(JSONObject().put("role", "user").put("content", "Hello"))
        val request = PlanResponses.request("account-model", input)
        assertFalse(request.getBoolean("store"))
        assertTrue(request.getBoolean("stream"))
        assertFalse(request.has("previous_response_id"))
        assertFalse(request.has("conversation"))
    }

    @Test fun exposesOnlyAccountListedModelsInOrder() {
        val body = JSONObject("""{"models":[{"slug":"instant","display_name":"Instant","visibility":"list"},{"slug":"hidden","display_name":"Hidden","visibility":"hidden"},{"slug":"other","display_name":"Other","visibility":"list"}]}""")
        assertEquals(listOf("instant", "other"), PlanResponses.parseModels(body).map { it.slug })
    }

    @Test fun collectsDeltasUntilSuccessfulCompletion() {
        val stream = """data: {"type":"response.output_text.delta","delta":"Hey"}

data: {"type":"response.output_text.delta","delta":" choom"}

data: {"type":"response.completed"}

"""
        val deltas = mutableListOf<String>()
        assertEquals("Hey choom", PlanResponses.readResponse(stream.reader().buffered()) { deltas.add(it) })
        assertEquals(listOf("Hey", " choom"), deltas)
    }

    @Test(expected = IOException::class)
    fun truncatedStreamFails() {
        PlanResponses.readResponse("""data: {"type":"response.output_text.delta","delta":"Partial"}
""".reader().buffered()) {}
    }

    @Test(expected = IOException::class)
    fun failedStreamFails() {
        PlanResponses.readResponse("""data: {"type":"response.failed"}

""".reader().buffered()) {}
    }

    @Test(expected = IllegalArgumentException::class)
    fun identityOnlyGrantIsRejected() {
        PlanResponses.Grant("not-a-real-token", setOf("openid", "profile"))
    }
}
