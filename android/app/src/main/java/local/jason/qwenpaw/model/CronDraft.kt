package local.jason.qwenpaw.model

import local.jason.qwenpaw.core.Json
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** 定时任务的可编辑部分。其余字段（投递目标、运行选项等）始终沿用服务端原文。 */
data class CronDraft(
    val name: String, val mode: Mode = Mode.DAILY, val interval: Int = 30,
    /** 时间都按“任务时区里的钟面时间”保存；改时区时钟面不变。 */
    val time: LocalTime = LocalTime.of(9, 0),
    val weekdays: Set<String> = setOf("mon"), val monthDay: Int = 1, val runAt: LocalDateTime = LocalDateTime.now(), val cron: String = "",
    val timezone: String,
    /** null 表示内容是无法用纯文本无损表达的结构，只读。 */
    val content: String?,
) {
    enum class Mode(val title: String) {
        MINUTES("每隔几分钟"), HOURLY("每小时"), DAILY("每天"), WEEKLY("每周"), MONTHLY("每月"), ONCE("指定时间"), CUSTOM("自定义 cron")
    }

    val expression: String get() {
        val at = "${time.minute} ${time.hour}"
        return when (mode) {
            Mode.MINUTES -> if (interval == 1) "* * * * *" else "*/$interval * * * *"
            Mode.HOURLY -> "0 * * * *"
            Mode.DAILY -> "$at * * *"
            Mode.WEEKLY -> "$at * * " + DAYS.map { it.first }.filter { it in weekdays }.joinToString(",")
            Mode.MONTHLY -> "$at $monthDay * *"
            Mode.CUSTOM, Mode.ONCE -> cron.trim()
        }
    }

    val summary: String get() {
        val clock = "%02d:%02d".format(time.hour, time.minute)
        return when (mode) {
            Mode.MINUTES -> if (interval == 1) "每分钟" else "每 $interval 分钟"
            Mode.HOURLY -> "每小时"
            Mode.DAILY -> "每天 $clock"
            Mode.WEEKLY -> DAYS.filter { it.first in weekdays }.joinToString("、") { it.second } + " " + clock
            Mode.MONTHLY -> "每月 $monthDay 日 $clock"
            Mode.ONCE -> "${runAt.year}-${runAt.monthValue}-${runAt.dayOfMonth} " + "%02d:%02d".format(runAt.hour, runAt.minute)
            Mode.CUSTOM -> cron
        }
    }

    /** 不能保存的原因；null 表示可以保存。 */
    val problem: String? get() = when {
        name.isBlank() -> "名称不能为空"
        content != null && content.isBlank() -> "内容不能为空"
        mode == Mode.WEEKLY && weekdays.isEmpty() -> "至少选一天"
        mode == Mode.CUSTOM && cron.split(" ").count { it.isNotEmpty() } != 5 -> "cron 需要 5 段：分 时 日 月 周"
        else -> null
    }

    fun applied(latest: Json, original: CronDraft): Json {
        var j = latest
        if (name != original.name) j = j.with("name", name.trim())
        if (content != null && content != original.content) {
            j = if (j["task_type"]?.string == "text") j.with("text", content) else j.with("request", (j["request"] ?: Json.obj())
                .with("input", listOf(mapOf("role" to "user", "content" to listOf(mapOf("type" to "text", "text" to content))))))
        }
        var s = j["schedule"] ?: Json.obj()
        if (timezone != original.timezone) s = s.with("timezone", timezone)
        if (mode == Mode.ONCE) {
            if (original.mode != Mode.ONCE || runAt != original.runAt || timezone != original.timezone)
                s = s.with("type", "once").with("cron", null).with("run_at", runAt.atZone(zone(timezone)).format(STAMP))
        } else if (original.mode == Mode.ONCE || expression != original.expression) {
            s = s.with("type", "cron").with("run_at", null).with("cron", expression)
        }
        return j.with("schedule", s)
    }

    companion object {
        val INTERVALS = listOf(1, 2, 3, 5, 10, 15, 20, 30)
        val DAYS = listOf("mon" to "周一", "tue" to "周二", "wed" to "周三", "thu" to "周四", "fri" to "周五", "sat" to "周六", "sun" to "周日")
        private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx")

        fun zone(id: String): ZoneId = runCatching { ZoneId.of(id) }.getOrDefault(ZoneOffset.UTC)

        fun of(j: Json): CronDraft {
            val s = j["schedule"]
            val tz = s?.get("timezone")?.string ?: "UTC"
            val base = CronDraft(
                name = j["name"]?.string ?: "", timezone = tz, runAt = LocalDateTime.now(zone(tz)).withSecond(0).withNano(0),
                content = if (j["task_type"]?.string == "text") j["text"]?.string ?: "" else plainText(j["request"]?.get("input")),
            )
            if (s?.get("type")?.string != "once") return base.parse(s?.get("cron")?.string ?: "")
            val at = s["run_at"]?.string?.replace(' ', 'T')
            // 不带时区的时间按任务时区理解，即本身就是钟面时间。
            val wall = at?.let {
                runCatching { OffsetDateTime.parse(it).atZoneSameInstant(zone(tz)).toLocalDateTime() }.getOrNull()
                    ?: runCatching { LocalDateTime.parse(it) }.getOrNull()
            }
            return base.copy(mode = Mode.ONCE, runAt = wall ?: base.runAt)
        }

        private fun CronDraft.parse(text: String): CronDraft {
            val d = copy(cron = text, mode = Mode.CUSTOM)
            val p = text.lowercase().split(" ").filter { it.isNotEmpty() }
            if (p.size != 5 || p[3] != "*") return d
            fun number(s: String, r: IntRange) = if (s.all { it in '0'..'9' }) s.toIntOrNull()?.takeIf { it in r } else null
            if (p[1] == "*" && p[2] == "*" && p[4] == "*") {
                if (p[0] == "0") return d.copy(mode = Mode.HOURLY)
                val n = if (p[0] == "*") 1 else if (p[0].startsWith("*/")) p[0].drop(2).toIntOrNull() ?: 0 else 0
                return if (n in INTERVALS) d.copy(mode = Mode.MINUTES, interval = n) else d
            }
            val t = LocalTime.of(number(p[1], 0..23) ?: return d, number(p[0], 0..59) ?: return d)
            if (p[2] == "*" && p[4] == "*") return d.copy(mode = Mode.DAILY, time = t)
            if (p[2] == "*") return days(p[4])?.let { d.copy(mode = Mode.WEEKLY, weekdays = it, time = t) } ?: d
            if (p[4] == "*") return number(p[2], 1..31)?.let { d.copy(mode = Mode.MONTHLY, monthDay = it, time = t) } ?: d
            return d
        }

        private fun days(field: String): Set<String>? {
            val names = DAYS.map { it.first }
            // crontab 数字：0 和 7 都是周日。
            fun index(s: String): Int? = s.toIntOrNull()?.let { if (it in 0..7) (it + 6) % 7 else null } ?: names.indexOf(s).takeIf { it >= 0 }
            val out = LinkedHashSet<String>()
            for (part in field.split(",")) {
                val ends = part.split("-")
                if (ends.size > 2) return null
                val a = index(ends.first()) ?: return null
                val b = index(ends.last()) ?: return null
                if (a > b) return null
                out += names.subList(a, b + 1)
            }
            return out
        }

        /** 只接受能无损还原的单条文字消息，与官方网页端的规则一致。 */
        private fun plainText(input: Json?): String? {
            if (input == null) return ""
            input.string?.let { return it }
            val m = input.array?.singleOrNull()?.obj ?: return null
            if (m.keys != setOf("role", "content") || m["role"]?.string != "user") return null
            val b = m["content"]?.array?.singleOrNull()?.obj ?: return null
            if (b.keys != setOf("type", "text") || b["type"]?.string != "text") return null
            return b["text"]?.string
        }
    }
}
