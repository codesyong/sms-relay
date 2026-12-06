package com.local.smsrelay

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var root: LinearLayout
    private val timeFmt = SimpleDateFormat("MM/dd HH:mm:ss", Locale.KOREA)
    private val prefsListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> runOnUiThread { render() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(32))
        }
        val scroll = ScrollView(this).apply { addView(root); clipToPadding = false }
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        Store.prefs(this).registerOnSharedPreferenceChangeListener(prefsListener)
        render()
    }

    override fun onPause() {
        super.onPause()
        Store.prefs(this).unregisterOnSharedPreferenceChangeListener(prefsListener)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        render()
    }

    // ---------- 화면 ----------

    private fun render() {
        root.removeAllViews()
        root.addView(text("문자 릴레이", 26f, bold = true))
        root.addView(text("받은 문자 중 규칙에 맞는 것을 다른 번호로 자동 전달합니다.", 14f, muted = true))

        // 준비 상태
        section("준비")
        val smsOk = hasSmsPermission()
        root.addView(text(if (smsOk) "✓ 문자·전화 상태 권한 허용됨" else "✗ 문자·전화 상태 권한이 필요합니다", 15f))
        if (!smsOk) root.addView(button("문자 권한 허용") {
            requestPermissions(arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.SEND_SMS, Manifest.permission.READ_PHONE_STATE), 1)
        })
        val notifOk = getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(this, NotifService::class.java))
        root.addView(text(if (notifOk) "✓ 알림 읽기 허용됨 (장문·RCS 전달)" else "✗ 알림 읽기 권한이 필요합니다 (장문·RCS 전달용)", 15f))
        if (!notifOk) root.addView(button("알림 읽기 허용") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        val pm = getSystemService(PowerManager::class.java)
        val batteryOk = pm.isIgnoringBatteryOptimizations(packageName)
        root.addView(text(if (batteryOk) "✓ 배터리 최적화 제외됨" else "△ 배터리 최적화 제외를 권장합니다 (꺼짐 방지)", 15f))
        if (!batteryOk) root.addView(button("배터리 최적화 제외") {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")),
            )
        })

        // 켜기
        section("전달")
        root.addView(Switch(this).apply {
            text = if (Store.isEnabled(this@MainActivity)) "전달 켜짐" else "전달 꺼짐"
            textSize = 18f
            isChecked = Store.isEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, on ->
                if (on && !hasSmsPermission()) {
                    toast("먼저 문자 권한을 허용해 주세요"); isChecked = false
                } else Store.setEnabled(this@MainActivity, on)
            }
        })

        // 규칙
        section("규칙")
        val rules = Store.rules(this)
        if (rules.isEmpty()) root.addView(text("아직 규칙이 없습니다. 규칙에 맞는 문자만 전달됩니다.", 14f, muted = true))
        rules.forEach { root.addView(ruleRow(it)) }
        root.addView(row(
            button("+ 규칙 추가") { editRule(null) },
            button("테스트") { testDialog() },
        ))

        // 감지
        section("최근 감지한 메시지 (규칙 조정용)")
        val detects = Store.detects(this)
        if (detects.isEmpty()) root.addView(text("아직 감지한 메시지가 없습니다.", 14f, muted = true))
        detects.take(10).forEach { d ->
            root.addView(text("${timeFmt.format(Date(d.getLong("time")))} · ${d.optString("result")} (${d.optString("via")})", 13f, bold = true).apply {
                setPadding(0, dp(10), 0, 0)
            })
            root.addView(text("발신자 표시: ${d.optString("sender")}\n${d.optString("preview")}", 13f, muted = true))
        }

        // 기록
        section("최근 전달 기록")
        val logs = Store.logs(this)
        if (logs.isEmpty()) root.addView(text("아직 전달한 문자가 없습니다.", 14f, muted = true))
        logs.take(30).forEach { e ->
            root.addView(text("${timeFmt.format(Date(e.time))} · ${e.status}", 13f, bold = true).apply {
                setPadding(0, dp(10), 0, 0)
            })
            root.addView(text("${e.sender} → ${e.target}\n${e.preview}", 13f, muted = true))
        }
        if (logs.isNotEmpty()) root.addView(button("기록 지우기") { Store.clearLogs(this) })
    }

    private fun ruleRow(r: Rule): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundResource(android.R.drawable.list_selector_background)
            setOnClickListener { editRule(r) }
        }
        box.addView(Switch(this).apply {
            text = r.name.ifBlank { "이름 없는 규칙" }
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            isChecked = r.enabled
            setOnCheckedChangeListener { _, on -> Store.upsertRule(this@MainActivity, r.copy(enabled = on)) }
        })
        box.addView(text(r.summary(), 13f, muted = true))
        return box
    }

    // ---------- 대화상자 ----------

    private fun editRule(existing: Rule?) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val name = field(box, "이름", existing?.name, "예: 카드 승인")
        val senders = field(box, "발신번호/이름 (쉼표로 여러 개, 비우면 모두)", existing?.senders, "예: 15881688, 01012345678")
        val keywords = field(box, "키워드 (하나라도 있으면 전달, 비우면 모두)", existing?.keywords, "예: 인증번호, 승인")
        val target = field(box, "받을 번호", existing?.target, "01012345678", InputType.TYPE_CLASS_PHONE)

        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "규칙 추가" else "규칙 수정")
            .setView(box)
            .setPositiveButton("저장") { _, _ ->
                if (normalize(target.text.toString()).length < 3) {
                    toast("받을 번호를 입력해 주세요"); return@setPositiveButton
                }
                Store.upsertRule(this, Rule(
                    id = existing?.id ?: System.currentTimeMillis(),
                    name = name.text.toString().trim(),
                    senders = senders.text.toString().trim(),
                    keywords = keywords.text.toString().trim(),
                    target = target.text.toString().trim(),
                    enabled = existing?.enabled ?: true,
                ))
            }
            .setNegativeButton("취소", null)
            .apply {
                if (existing != null) setNeutralButton("삭제") { _, _ ->
                    AlertDialog.Builder(this@MainActivity)
                        .setMessage("이 규칙을 삭제할까요?")
                        .setPositiveButton("삭제") { _, _ -> Store.deleteRule(this@MainActivity, existing.id) }
                        .setNegativeButton("취소", null).show()
                }
            }
            .show()
    }

    private fun testDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val sender = field(box, "가상의 발신번호", null, "15881688", InputType.TYPE_CLASS_PHONE)
        val body = field(box, "가상의 문자 내용", null, "[Web발신] 인증번호 123456", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)

        AlertDialog.Builder(this)
            .setTitle("규칙 테스트")
            .setView(box)
            .setPositiveButton("확인") { _, _ ->
                val s = sender.text.toString(); val b = body.text.toString()
                val targets = Relay.targetsFor(this, s, b)
                val msg = if (targets.isEmpty()) "일치하는 규칙이 없어 전달하지 않습니다."
                else "다음 번호로 전달됩니다:\n" + targets.joinToString("\n")
                AlertDialog.Builder(this).setTitle("결과").setMessage(msg)
                    .setNegativeButton("닫기", null)
                    .apply {
                        if (targets.isNotEmpty() && hasSmsPermission()) setPositiveButton("실제로 보내보기") { _, _ ->
                            val n = Relay.handle(this@MainActivity, s, b, via = "테스트")
                            toast("${n}건 보냈습니다. 아래 기록에서 결과를 확인하세요.")
                        }
                    }.show()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    // ---------- 도우미 ----------

    private fun hasSmsPermission() =
        checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    private fun section(title: String) {
        root.addView(text(title, 13f, bold = true, muted = true).apply { setPadding(0, dp(24), 0, dp(6)) })
    }

    private fun text(s: String, size: Float, bold: Boolean = false, muted: Boolean = false) =
        TextView(this).apply {
            text = s
            textSize = size
            if (bold) typeface = Typeface.DEFAULT_BOLD
            if (muted) alpha = 0.7f
        }

    private fun button(label: String, onClick: () -> Unit) =
        Button(this).apply { text = label; isAllCaps = false; setOnClickListener { onClick() } }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEach { addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
    }

    private fun field(
        parent: LinearLayout, label: String, value: String?, hint: String,
        type: Int = InputType.TYPE_CLASS_TEXT,
    ): EditText {
        parent.addView(text(label, 13f, muted = true).apply { setPadding(0, dp(12), 0, 0) })
        return EditText(this).apply {
            setText(value ?: "")
            this.hint = hint
            inputType = type
            parent.addView(this)
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
