package com.local.smsrelay

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionManager

/** 문자 수신 → 규칙 확인 → 전달 */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        if (!Store.isEnabled(ctx)) return
        val msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val subId = intent.getIntExtra(
            SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX,
            intent.getIntExtra("subscription", -1),
        )
        // 긴 문자는 여러 조각으로 오므로 발신자별로 이어 붙인다
        msgs.groupBy { it.displayOriginatingAddress ?: "" }.forEach { (sender, parts) ->
            val body = parts.joinToString("") { it.displayMessageBody ?: "" }
            Relay.handle(ctx, sender, body, subId)
        }
    }
}

/** 전송 결과를 기록에 반영 */
class SentReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val logId = intent.getLongExtra(EXTRA_LOG_ID, -1)
        if (logId < 0) return
        val status = when (resultCode) {
            Activity.RESULT_OK -> "전송됨"
            SmsManager.RESULT_ERROR_NO_SERVICE -> "실패: 서비스 지역 아님"
            SmsManager.RESULT_ERROR_RADIO_OFF -> "실패: 비행기 모드"
            SmsManager.RESULT_ERROR_NULL_PDU -> "실패: 메시지 오류"
            else -> "실패: 코드 $resultCode"
        }
        Store.updateLogStatus(ctx, logId, status)
    }

    companion object {
        const val EXTRA_LOG_ID = "logId"
        const val EXTRA_PART = "part"
    }
}
