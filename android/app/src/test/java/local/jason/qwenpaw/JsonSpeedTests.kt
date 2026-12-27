package local.jason.qwenpaw

import local.jason.qwenpaw.core.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonSpeedTests {
    /** 与 OpenRouter 规模接近的模型列表：字段多、几乎没有反斜杠。耗时必须随大小线性增长。 */
    private fun models(n: Int) = Json.obj("models" to (1..n).map { i ->
        mapOf("id" to "vendor/model-$i", "name" to "Vendor Model $i", "description" to "说明文字 plain text. ".repeat(20)) +
            (1..30).associate { "field_$it" to "value-$it" }
    }).encode()

    @Test fun largeListParsesQuickly() {
        Json.parse(models(50))
        val text = models(2000)
        val t = System.nanoTime()
        val json = Json.parse(text)
        val ms = (System.nanoTime() - t) / 1_000_000
        println("SPEED ${text.length} chars, $ms ms")
        assertEquals(2000, json["models"]!!.array!!.size)
        assertTrue("解析 ${text.length} 字符用了 $ms 毫秒", ms < 1500)
    }

    @Test fun escapesStillWork() {
        val json = Json.parse("""{"a":"x\"y\\","b":"plain","c":"\u4f60\n","d":""}""")
        assertEquals("x\"y\\", json["a"]!!.string)
        assertEquals("plain", json["b"]!!.string)
        assertEquals("你\n", json["c"]!!.string)
        assertEquals("", json["d"]!!.string)
    }
}
