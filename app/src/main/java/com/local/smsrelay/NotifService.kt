package com.local.smsrelay

import android.app.Notification
import android.app.Person
import android.os.Bundle
import android.util.Log
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * 메시지 앱 알림을 읽어 전달한다.
 * SMS_RECEIVED로 들어오지 않는 장문(LMS/MMS), RCS 비즈메시지, 채팅+ 메시지를 잡기 위한 경로.
 * 일반 SMS는 SmsReceiver와 이 서비스가 둘 다 잡을 수 있어 Relay에서 내용 기준으로 중복을 거른다.
 */
class NotifService : NotificationListenerService() {

    private data class Msg(val sender: String?, val text: String, val time: Long)

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName !in WATCH) return
        if (!Store.isEnabled(this)) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val ex = n.extras
        val title = (ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
            ?: ex.getCharSequence(Notification.EXTRA_TITLE))?.toString()?.let(::clean).orEmpty()
        val now = System.currentTimeMillis()
        val style = messagingStyle(ex)
        // 진단용: 내용은 남기지 않고 구조만
        Log.i(TAG, "notif pkg=${sbn.packageName} cat=${n.category} msgs=${style.size} withSender=${style.count { it.sender != null }} " +
            "fresh=${style.count { now - it.time < FRESH_MS }} textLen=${ex.getCharSequence(Notification.EXTRA_TEXT)?.length} " +
            "bigLen=${ex.getCharSequence(Notification.EXTRA_BIG_TEXT)?.length}")

        // 대화형 알림: 메시지 목록 중 새로 온 것만 (알림이 갱신되면 예전 메시지도 같이 들어 있음)
        val incoming = style.filter { it.sender != null }
        if (incoming.isNotEmpty()) {
            incoming.filter { now - it.time < FRESH_MS }.forEach {
                Relay.handle(this, clean(it.sender!!).ifBlank { title }, it.text, via = "알림")
            }
            return
        }

        // 일반 알림
        if (now - sbn.postTime > FRESH_MS) return
        val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim() ?: return
        Relay.handle(this, title, text, via = "알림")
    }

    /** 알림 이름 앞뒤에 붙는 보이지 않는 방향 제어 문자(⁨ ⁩ 등) 제거 */
    private fun clean(s: String) = s.replace(Regex("[\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]"), "").trim()

    @Suppress("DEPRECATION")
    private fun messagingStyle(ex: Bundle): List<Msg> {
        val arr = ex.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return emptyList()
        return arr.mapNotNull { p ->
            val b = p as? Bundle ?: return@mapNotNull null
            val text = b.getCharSequence("text")?.toString()?.trim() ?: return@mapNotNull null
            // sender가 없으면 내가 보낸 메시지
            val sender = (b.getParcelable<Person>("sender_person")?.name ?: b.getCharSequence("sender"))?.toString()
            Msg(sender, text, b.getLong("time", System.currentTimeMillis()))
        }
    }

    companion object {
        /** 감시할 메시지 앱 */
        val WATCH = setOf(
            "com.samsung.android.messaging",       // 삼성 메시지
            "com.google.android.apps.messaging",   // 구글 메시지
        )
        private const val TAG = "SmsRelay"
        private const val FRESH_MS = 10 * 60_000L
    }
}
