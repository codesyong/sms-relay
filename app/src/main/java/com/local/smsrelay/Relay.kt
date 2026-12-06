package com.local.smsrelay

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import java.util.concurrent.atomic.AtomicLong

object Relay {
    /** 전달 문자 머리말. 이 머리말로 시작하는 문자는 다시 전달하지 않는다(무한 반복 방지). */
    const val PREFIX = "[전달]"

    private val seq = AtomicLong(System.currentTimeMillis())

    /** 일치하는 규칙의 대상 번호 목록(중복 제거). */
    fun targetsFor(ctx: Context, sender: String, body: String): List<String> {
        if (body.startsWith(PREFIX)) return emptyList()
        val from = normalize(sender)
        return Store.rules(ctx)
            .filter { it.enabled && it.matches(sender, body) }
            .map { it.target.trim() }
            .filter { normalize(it).isNotEmpty() && normalize(it) != from }
            .distinctBy { normalize(it) }
    }

    /** 중복 판별용 키: 공백과 [Web발신] 머리말을 뺀 본문 앞부분. 발신자 표기는 경로마다 달라 제외. */
    private fun dedupKey(body: String) =
        body.replace("[Web발신]", "").filter { !it.isWhitespace() }.take(80)

    /**
     * 규칙에 맞으면 전달하고, 보낸 건수를 돌려준다.
     * [via]: "문자"(SMS 수신) / "알림"(LMS·MMS·RCS 등 알림으로 받은 것) / "테스트"
     */
    fun handle(ctx: Context, sender: String, body: String, subId: Int = -1, via: String = "문자"): Int {
        if (body.isBlank() || body.startsWith(PREFIX)) return 0
        val targets = targetsFor(ctx, sender, body)
        if (via == "테스트") {
            targets.forEach { send(ctx, it, "$PREFIX $sender\n$body", sender, body, subId, via) }
            return targets.size
        }
        if (targets.isEmpty()) {
            Store.addDetect(ctx, sender, body, via, "규칙 불일치")
            return 0
        }
        if (Store.seenRecently(ctx, dedupKey(body))) {
            Store.addDetect(ctx, sender, body, via, "중복이라 생략")
            return 0
        }
        Store.addDetect(ctx, sender, body, via, "전달 ${targets.size}건")
        val text = "$PREFIX $sender\n$body"
        targets.forEach { send(ctx, it, text, sender, body, subId, via) }
        return targets.size
    }

    private fun send(ctx: Context, target: String, text: String, sender: String, body: String, subId: Int, via: String) {
        val logId = seq.incrementAndGet()
        Store.addLog(
            ctx, LogEntry(logId, System.currentTimeMillis(), "$sender ($via)", target, body.take(60), "보내는 중"),
        )
        try {
            val sm = smsManager(ctx, subId)
            val parts = sm.divideMessage(text)
            val sent = ArrayList<PendingIntent>()
            parts.indices.forEach { i ->
                val intent = Intent(ctx, SentReceiver::class.java)
                    .putExtra(SentReceiver.EXTRA_LOG_ID, logId)
                    .putExtra(SentReceiver.EXTRA_PART, i)
                val req = ((logId % 1_000_000) * 16 + i).toInt()
                sent.add(
                    PendingIntent.getBroadcast(
                        ctx, req, intent,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
            }
            sm.sendMultipartTextMessage(target, null, parts, sent, null)
        } catch (e: Exception) {
            Store.updateLogStatus(ctx, logId, "실패: ${e.javaClass.simpleName} ${e.message ?: ""}".trim())
        }
    }

    /** 문자를 받은 SIM으로 전달한다(듀얼 SIM 대응). 모르면 기본 SIM. */
    private fun smsManager(ctx: Context, subId: Int): SmsManager {
        val base = ctx.getSystemService(SmsManager::class.java)
        val id = if (subId >= 0) subId else SubscriptionManager.getDefaultSmsSubscriptionId()
        return if (id >= 0) base.createForSubscriptionId(id) else base
    }
}
