package com.local.smsrelay

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** 전달 규칙. 발신번호·키워드 칸이 비어 있으면 "모두"로 취급한다. */
data class Rule(
    val id: Long,
    val name: String,
    val senders: String,   // 쉼표로 구분. 숫자면 번호 일부 일치, 글자면 이름 일부 일치
    val keywords: String,  // 쉼표로 구분. 하나라도 본문에 있으면 일치
    val target: String,    // 받을 번호
    val enabled: Boolean = true,
) {
    fun matches(sender: String, body: String): Boolean {
        val s = split(senders)
        val k = split(keywords)
        val from = normalize(sender)
        val senderOk = s.isEmpty() || s.any { item ->
            val d = normalize(item)
            if (d.isNotEmpty()) from.contains(d) else sender.contains(item, ignoreCase = true)
        }
        val keywordOk = k.isEmpty() || k.any { body.contains(it, ignoreCase = true) }
        return senderOk && keywordOk
    }

    fun summary(): String {
        val s = senders.ifBlank { "모든 발신자" }
        val k = keywords.ifBlank { "모든 내용" }
        return "발신: $s · 키워드: $k\n→ $target"
    }

    fun toJson() = JSONObject()
        .put("id", id).put("name", name).put("senders", senders)
        .put("keywords", keywords).put("target", target).put("enabled", enabled)

    companion object {
        fun fromJson(o: JSONObject) = Rule(
            o.getLong("id"), o.optString("name"), o.optString("senders"),
            o.optString("keywords"), o.optString("target"), o.optBoolean("enabled", true),
        )

        fun split(v: String) = v.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
    }
}

data class LogEntry(
    val id: Long,
    val time: Long,
    val sender: String,
    val target: String,
    val preview: String,
    val status: String,
) {
    fun toJson() = JSONObject()
        .put("id", id).put("time", time).put("sender", sender)
        .put("target", target).put("preview", preview).put("status", status)

    companion object {
        fun fromJson(o: JSONObject) = LogEntry(
            o.getLong("id"), o.getLong("time"), o.optString("sender"),
            o.optString("target"), o.optString("preview"), o.optString("status"),
        )
    }
}

/** 전화번호를 숫자만 남기고 +82 국가번호를 0으로 바꾼다. */
fun normalize(number: String): String {
    val d = number.filter { it.isDigit() }
    return if (d.startsWith("82") && d.length >= 11) "0" + d.drop(2) else d
}

object Store {
    private const val MAX_LOG = 100

    fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences("relay", Context.MODE_PRIVATE)

    fun isEnabled(ctx: Context) = prefs(ctx).getBoolean("enabled", false)
    fun setEnabled(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("enabled", on).apply()

    fun rules(ctx: Context): List<Rule> {
        val arr = JSONArray(prefs(ctx).getString("rules", "[]"))
        return (0 until arr.length()).map { Rule.fromJson(arr.getJSONObject(it)) }
    }

    fun saveRules(ctx: Context, rules: List<Rule>) {
        val arr = JSONArray().apply { rules.forEach { put(it.toJson()) } }
        prefs(ctx).edit().putString("rules", arr.toString()).apply()
    }

    fun upsertRule(ctx: Context, rule: Rule) {
        val list = rules(ctx).toMutableList()
        val i = list.indexOfFirst { it.id == rule.id }
        if (i >= 0) list[i] = rule else list.add(rule)
        saveRules(ctx, list)
    }

    fun deleteRule(ctx: Context, id: Long) = saveRules(ctx, rules(ctx).filter { it.id != id })

    @Synchronized
    fun logs(ctx: Context): List<LogEntry> {
        val arr = JSONArray(prefs(ctx).getString("log", "[]"))
        return (0 until arr.length()).map { LogEntry.fromJson(arr.getJSONObject(it)) }
    }

    @Synchronized
    private fun saveLogs(ctx: Context, logs: List<LogEntry>) {
        val arr = JSONArray().apply { logs.take(MAX_LOG).forEach { put(it.toJson()) } }
        // commit: 수신기 프로세스가 곧 끝날 수 있어 즉시 기록
        prefs(ctx).edit().putString("log", arr.toString()).commit()
    }

    @Synchronized
    fun addLog(ctx: Context, entry: LogEntry) = saveLogs(ctx, listOf(entry) + logs(ctx))

    @Synchronized
    fun updateLogStatus(ctx: Context, id: Long, status: String) {
        saveLogs(ctx, logs(ctx).map {
            // 여러 조각 중 하나라도 실패하면 실패 상태를 유지
            if (it.id == id && !it.status.startsWith("실패")) it.copy(status = status) else it
        })
    }

    @Synchronized
    fun clearLogs(ctx: Context) = saveLogs(ctx, emptyList())

    /** 감지 기록: 규칙에 맞지 않아 전달하지 않은 것까지 남겨 규칙 조정에 쓴다. */
    @Synchronized
    fun detects(ctx: Context): List<JSONObject> {
        val arr = JSONArray(prefs(ctx).getString("detect", "[]"))
        return (0 until arr.length()).map { arr.getJSONObject(it) }
    }

    @Synchronized
    fun addDetect(ctx: Context, sender: String, body: String, via: String, result: String) {
        val o = JSONObject().put("time", System.currentTimeMillis()).put("sender", sender)
            .put("preview", body.take(40)).put("via", via).put("result", result)
        val arr = JSONArray().apply { (listOf(o) + detects(ctx)).take(20).forEach { put(it) } }
        prefs(ctx).edit().putString("detect", arr.toString()).commit()
    }

    /**
     * 같은 내용을 최근 [windowMs] 안에 이미 처리했으면 true.
     * 처음 보는 내용이면 기록하고 false. (문자 수신과 알림이 같은 문자를 두 번 잡는 것 방지)
     */
    @Synchronized
    fun seenRecently(ctx: Context, key: String, windowMs: Long = 10 * 60_000L): Boolean {
        val now = System.currentTimeMillis()
        val obj = JSONObject(prefs(ctx).getString("seen", "{}"))
        val fresh = JSONObject()
        obj.keys().forEach { k -> val t = obj.getLong(k); if (now - t < windowMs) fresh.put(k, t) }
        val hit = fresh.has(key)
        if (!hit) fresh.put(key, now)
        prefs(ctx).edit().putString("seen", fresh.toString()).commit()
        return hit
    }
}
