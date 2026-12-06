package app.relay.photodrop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnoseTest {
    private val ts = "100.101.1.2"
    private val lan = "192.168.1.20"
    private fun c(host: String, ok: Boolean) = HostCheck(host, ok, 30)

    @Test fun tailscaleWorks() {
        val d = diagnose(listOf(c(ts, true), c(lan, false)), "100.88.0.9")
        assertTrue(d.anywhere)
        assertEquals("พร้อมส่งจากทุกที่", d.title)
    }

    @Test fun pcHasNoTailscaleAddress() {
        val d = diagnose(listOf(c(lan, true)), "100.88.0.9")
        assertFalse(d.anywhere)
        assertTrue(d.ok)
        assertEquals("ยังไม่มีที่อยู่ Tailscale ของ PC", d.title)
    }

    @Test fun phoneTailscaleOff() {
        val d = diagnose(listOf(c(ts, false), c(lan, true)), null)
        assertEquals("Tailscale บนโทรศัพท์ยังไม่ได้เปิด", d.title)
    }

    @Test fun firewallBlocksTailscale() {
        val d = diagnose(listOf(c(ts, false), c(lan, true)), "100.88.0.9")
        assertEquals("Firewall บน PC บล็อกการเชื่อมต่อผ่าน Tailscale", d.title)
        assertTrue(d.advice.contains("อนุญาตใน Firewall"))
    }

    @Test fun nothingAnswers() {
        val d = diagnose(listOf(c(ts, false), c(lan, false)), "100.88.0.9")
        assertFalse(d.ok)
        assertEquals("ติดต่อ PC ไม่ได้", d.title)
    }
}
