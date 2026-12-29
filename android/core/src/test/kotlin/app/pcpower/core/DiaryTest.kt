package app.pcpower.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiaryTest {
    private var clock = System.currentTimeMillis()
    private var diary: String? = null

    /** PC의 이력을 베끼고, 실패한 것은 여기에 적고, 30일이 지나면 지운다. */
    @Test fun diaryKeepsThirtyDays() {
        val d = Diary({ diary }, { diary = it }, { clock })
        d.add("pc", Event(clock - 31 * 86_400_000L, "on", By("phone", "옛 폰"))); d.add("pc", Event(clock, "on", By("phone", "내 폰"), "asleep"))
        repeat(400) { d.add("many", Event(clock - it, "on", By("local"))) }; assertEquals(300, d.of("many").size)
        d.copy("pc", "m1", listOf(Event(clock - 5, "sleep", By("ai", "Claude")))); assertEquals("m1", d.mark("pc"))
        assertEquals(listOf("내 폰", "Claude"), Diary({ diary }, { }, { clock }).of("pc").map { it.by.name })
        d.tidy(setOf("pc")); assertEquals(0, d.of("many").size); d.clear("pc"); assertEquals(0, d.of("pc").size); assertEquals("", d.mark("pc"))
        assertEquals("예약이 있던 시험판에서 적은 것", By("local", ""), By.of(JSONObject("""{"kind":"plan"}"""))); assertEquals(By("local", ""), By.of(JSONObject("""{"kind":"root"}"""))); assertEquals(By("phone", ""), By.phone("{")); assertEquals(By("phone", "가"), By.phone("""{"by":{"kind":"ai","name":"가"}}"""))
    }
}
