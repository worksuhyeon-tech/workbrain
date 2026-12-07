package com.workbrain.app.reminders

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.workbrain.app.MainActivity
import com.workbrain.app.R
import com.workbrain.app.Supa
import com.workbrain.app.data.Server
import com.workbrain.app.data.TaskRow
import com.workbrain.app.tasks.DUE_DIGEST_MAX_LINES
import com.workbrain.app.tasks.digestLine
import com.workbrain.app.tasks.digestTitle
import com.workbrain.app.tasks.dueDigestTasks
import com.workbrain.app.tasks.nextDigestAt
import com.workbrain.app.ui.SEOUL
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * 오늘 마감 알림(DEC-119, Design §3.24): 매일 오전 9시·오후 1시에 '오늘 마감 N개 남았어요' 알림 하나.
 * 울릴 때 서버에서 다시 읽어 그 순간 안 끝난 것만 넣고(인터넷이 안 되면 마지막 맞추기 때 적어 둔 목록), 없으면 울리지 않는다.
 * 다음 시각 하나만 예약해 두고 울릴 때마다 다음 것을 건다. 앱을 열 때·휴대폰을 다시 켤 때도 다시 건다
 */
object DueDigest {
    /** 채널을 따로 둬서 휴대폰 설정에서 이 알림만 끌 수 있게 한다(앱 안에는 설정을 두지 않음) */
    const val CHANNEL_ID = "due_digest"
    const val ACTION_FIRE = "com.workbrain.app.DUE_DIGEST"
    private const val NOTIFICATION_ID = 0x5400_0001
    private const val PREFS = "due_digest"
    private const val KEY_DAY = "day"
    private const val KEY_LINES = "lines"
    /** 알림 방송 안에서 서버를 기다리는 한도(넘으면 적어 둔 목록) */
    private const val FETCH_TIMEOUT_MS = 8_000L

    /** 다음 9시 또는 1시에 건다(같은 주소라 다시 걸면 바뀔 뿐 겹치지 않음) */
    fun schedule(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java)
        val at = nextDigestAt(ZonedDateTime.now(SEOUL)).toInstant().toEpochMilli()
        val pi = fireIntent(context)
        // 미리 알림과 같이: '알람 및 리마인더' 허용이 없으면 몇 분 늦을 수 있는 예약으로
        if (ReminderScheduler.canExact(context)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    /** 미리 알림 맞추기 때 오늘 목록을 적어 둔다(울릴 때 인터넷이 안 되면 이걸로) */
    fun remember(context: Context, tasks: List<TaskRow>, today: LocalDate) {
        val lines = dueDigestTasks(tasks, today).map(::digestLine)
        prefs(context).edit().putString(KEY_DAY, today.toString()).putString(KEY_LINES, JSONArray(lines).toString()).apply()
    }

    /** 울릴 시각: 서버에서 다시 읽어 알리거나, 남은 게 없으면 떠 있던 알림도 지운다 */
    suspend fun fire(context: Context) {
        val today = LocalDate.now(SEOUL)
        val fresh = withTimeoutOrNull(FETCH_TIMEOUT_MS) {
            try {
                Supa.client.auth.awaitInitialization()
                // 로그아웃 상태면 알리지 않는다(적어 둔 목록도 쓰지 않음)
                if (Supa.client.auth.currentSessionOrNull() == null) return@withTimeoutOrNull emptyList()
                Server.dueTodayTasks(today).also { remember(context, it, today) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("WorkBrain", "due digest fetch failed", e)
                null
            }
        }
        val lines = if (fresh != null) dueDigestTasks(fresh, today).map(::digestLine) else cached(context, today)
        if (lines.isEmpty()) NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) else show(context, lines)
    }

    private fun cached(context: Context, today: LocalDate): List<String> {
        val p = prefs(context)
        if (p.getString(KEY_DAY, null) != today.toString()) return emptyList()
        val arr = runCatching { JSONArray(p.getString(KEY_LINES, "[]")) }.getOrNull() ?: return emptyList()
        return List(arr.length()) { arr.getString(it) }
    }

    private fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            // 미리 알림 채널과 같이 높음 + 진동(11/15: 진동이 꺼진 채널은 진동 모드에서 팝업 없이 목록에만 들어감)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "오늘 마감 알림", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "오늘 마감인데 아직 안 끝난 할 일을 오전 9시·오후 1시에 모아서 알려요(미리 알림을 정한 할 일은 빼요)"
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 300, 150, 300)
                },
            )
        }
    }

    private fun show(context: Context, lines: List<String>) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context, NOTIFICATION_ID,
            Intent(context, MainActivity::class.java).setData(Uri.parse("workbrain-digest://today"))
                .putExtra(ReminderLaunch.EXTRA_OPEN_TODAY, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val style = NotificationCompat.InboxStyle()
        lines.take(DUE_DIGEST_MAX_LINES).forEach(style::addLine)
        if (lines.size > DUE_DIGEST_MAX_LINES) style.setSummaryText("외 ${lines.size - DUE_DIGEST_MAX_LINES}개")
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(digestTitle(lines.size))
            .setContentText(lines.joinToString(" · "))
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        // 같은 번호라 1시 알림이 9시 알림을 바꿔 쓴다(쌓이지 않음)
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, n)
    }

    private fun fireIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, NOTIFICATION_ID,
        Intent(context, DueDigestReceiver::class.java).setAction(ACTION_FIRE),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** 9시·1시 알람을 받는다(앱 안에서만). 알린 뒤 다음 시각을 건다 */
class DueDigestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DueDigest.ACTION_FIRE) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                runCatching { DueDigest.fire(context) }.onFailure { android.util.Log.w("WorkBrain", "due digest failed", it) }
            } finally {
                DueDigest.schedule(context)
                pending.finish()
            }
        }
    }
}
