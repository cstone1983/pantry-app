package io.github.cstone1983.pantry.work

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.cstone1983.pantry.MainActivity
import io.github.cstone1983.pantry.PantryApp
import io.github.cstone1983.pantry.R
import io.github.cstone1983.pantry.Settings
import io.github.cstone1983.pantry.domain.Dates
import io.github.cstone1983.pantry.domain.ReminderSummary
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Once a day: one note listing what to use soon and what has expired, or nothing at all. */
class ExpiryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  override suspend fun doWork(): Result {
    val settings = Settings(applicationContext)
    if (!settings.remindersOn) return Result.success()
    val repo = (applicationContext as PantryApp).repository
    val products = repo.dao.products().associateBy { it.id }
    val items = repo.dao.batches().mapNotNull { b ->
      val p = products[b.productId] ?: return@mapNotNull null
      val e = b.expiresOn ?: return@mapNotNull null
      p.name to e
    }
    val summary = ReminderSummary.build(items, repo.today(), settings.leadDays) ?: return Result.success()
    notify(applicationContext, summary)
    return Result.success()
  }

  companion object {
    private const val CHANNEL = "expiry"
    private const val WORK = "expiry-reminder"

    fun createChannel(context: Context) {
      val nm = context.getSystemService(NotificationManager::class.java)
      nm.createNotificationChannel(
        NotificationChannel(CHANNEL, "Use soon reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
          description = "One daily note about food that expires soon"
        },
      )
    }

    @SuppressLint("MissingPermission") // checked just below on Android 13+
    fun notify(context: Context, s: ReminderSummary) {
      if (Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
      ) return
      val open = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, "soon")
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )
      val n = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(s.title)
        .setContentText(s.text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(s.text))
        .setContentIntent(open)
        .setAutoCancel(true)
        .build()
      runCatching { NotificationManagerCompat.from(context).notify(1, n) }
    }

    /** Runs every day at the chosen hour. Call again after the hour changes. */
    fun schedule(context: Context, settings: Settings, replace: Boolean = false) {
      val delay = Dates.millisUntilNextHour(Instant.now(), ZoneId.systemDefault(), settings.reminderHour)
      val req = PeriodicWorkRequestBuilder<ExpiryWorker>(24, TimeUnit.HOURS)
        .setInitialDelay(delay, TimeUnit.MILLISECONDS)
        .build()
      WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        WORK, if (replace) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP, req,
      )
    }
  }
}
