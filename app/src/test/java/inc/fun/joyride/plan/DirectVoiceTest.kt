package inc.`fun`.joyride.plan

import org.junit.Assert.*
import org.junit.Test

class DirectVoiceTest {
    @Test fun localCommands() {
        assertEquals(Phone.Command("open","YouTube"),DirectVoice.parse("Open YouTube"))
        assertEquals(Phone.Command("open","YouTube"),DirectVoice.parse("Hey Capri, can you open YouTube?"))
        assertEquals(Phone.Command("tap","Search"),DirectVoice.parse("Capri, tap Search button"))
        assertEquals(Phone.Command("home",""),DirectVoice.parse("go to home screen"))
        assertEquals(Phone.Command("scroll","down"),DirectVoice.parse("scroll down"))
        assertEquals(Phone.Command("timer","300"),DirectVoice.parse("set a timer for 5 minutes"))
        assertEquals(Phone.Command("type","hello"),DirectVoice.parse("type hello"))
        assertNull(DirectVoice.parse("open YouTube and search for cats"))
        assertEquals(listOf(Phone.Command("open","YouTube"),Phone.Command("tap","Subscriptions")),
            DirectVoice.sequence("open YouTube and tap Subscriptions")?.map{it.command})
        assertNull(DirectVoice.sequence("open YouTube and search for cats"))
        assertNull(DirectVoice.parse("what is YouTube"))
        assertNull(DirectVoice.parse("set a timer for 99 hours"))
        assertFalse(DirectVoice.visualRequest("go to home screen"))
        assertTrue(DirectVoice.visualRequest("describe my screen"))
    }
    @Test fun directSafety() {
        assertTrue(DirectSafety.mayExecute(Phone.Command("open","YouTube"),"Open YouTube"))
        assertFalse(DirectSafety.mayExecute(Phone.Command("open","YouTube"),"What is YouTube?"))
        assertTrue(DirectSafety.mayTap("Search","open YouTube and search"))
        assertTrue(DirectSafety.mayTap("My playlist","tap My playlist"))
        assertFalse(DirectSafety.mayTap("My playlist","open YouTube"))
        for(label in listOf("Pay now","Send","Allow","Delete account","Buy","Confirm","5551234567")) assertFalse(label,DirectSafety.mayTap(label,"tap "+label))
        assertFalse(DirectSafety.safePackage("com.android.permissioncontroller"))
        assertFalse(DirectSafety.safePackage("com.example.wallet"))
        assertTrue(DirectSafety.blockedScreenLabel("Enter password"))
        assertFalse(DirectSafety.mayExecute(Phone.Command("type","arbitrary"),"type hello"))
        assertFalse(DirectSafety.mayExecute(Phone.Command("dial","123456"),"open YouTube"))
        assertTrue(DirectVoice.stopRequest("stop listening"))
        assertTrue(DirectVoice.endRequest("end session"))
    }
}
