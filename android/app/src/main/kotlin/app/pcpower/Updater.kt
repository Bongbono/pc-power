package app.pcpower

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import app.pcpower.core.Depot
import app.pcpower.core.Forged
import app.pcpower.core.Refused
import app.pcpower.core.Release
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.PublicKey
import java.security.cert.CertificateFactory
import kotlin.concurrent.thread

/**
 * 앱을 배포 저장소에서 받아 업데이트한다. 인터넷에서 못 받으면 집 와이파이에 있는 PC에서 받는다.
 * 목록과 파일은 앱과 같은 키의 서명으로 확인하고, 설치할 때 안드로이드가 앱의 서명을 한 번 더 확인한다.
 */
object Updater {
    private fun file(context: Context) = File(context.cacheDir, "update.apk")

    @Suppress("DEPRECATION") // 새 방법은 안드로이드 13부터 있다.
    private fun info(context: Context, file: File) = if (!file.exists()) null else context.packageManager.getPackageArchiveInfo(file.path, 0)
        ?.takeIf { it.packageName == context.packageName && it.longVersionCode > context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode }

    /** 받아 둔 새 앱. 이미 설치했으면 null */
    fun ready(context: Context): File? = file(context).takeIf { info(context, it) != null }

    /** 확인하는 중이거나 확인하지 못했을 때의 안내(Words.K)와, 받는 중이면 0부터 100까지 */
    @Volatile private var note = ""
    @Volatile private var percent = -1
    @Volatile var busy = false
        private set
    /** 고를 수 있는 확인 주기(일) */
    val PERIODS = listOf("1", "7", "30")
    fun periodLabel(days: String) = when (days) { "1" -> L("하루"); "7" -> L("일주일"); else -> L("30일") }
    /** 확인한 지 정한 날이 지났으면 참. 그때 폰이 꺼져 있었으면 다음에 켜졌을 때 확인한다. */
    private fun due(store: Store, time: Long) = time >= next && (store.checkedAt > time || time - store.checkedAt >= store.updateDays * 86_400_000L)
    /** 확인하지 못했으면 이 시각까지는 다시 하지 않는다. */
    @Volatile private var next = 0L

    fun status(store: Store, ready: Boolean): String = when {
        percent >= 0 -> L("새 버전을 받고 있어요. {0}%", percent)
        note.isNotEmpty() -> L(note)
        ready -> L("새 버전이 준비됐어요.")
        store.checkedAt == 0L -> L("아직 확인하지 않았어요.")
        else -> L("최신 버전이에요")
    }

    /** 마지막으로 확인한 때. 확인한 적이 없으면 빈 글자 */
    fun checked(store: Store): String {
        val m = (System.currentTimeMillis() - store.checkedAt) / 60_000
        return if (store.checkedAt == 0L) "" else if (m < 1) L("방금 확인") else if (m < 60) L("{0}분 전 확인", m) else if (m < 1440) L("{0}시간 전 확인", m / 60) else L("{0}일 전 확인", m / 1440)
    }

    fun readyVersion(context: Context): String? = info(context, file(context))?.versionName

    /** 새 앱이 있으면 받아 두고 버전을 돌려준다. now면 와이파이가 아니어도 지금 확인한다. */
    @Synchronized fun fetch(context: Context, store: Store, now: Boolean = false): String? {
        val time = System.currentTimeMillis()
        if (now || store.autoUpdate && due(store, time) && Net.unmetered(context)) {
            busy = true
            try {
                note = K("새 버전을 확인하고 있어요.")
                fromInternet(context)
                note = ""
                store.checkedAt = System.currentTimeMillis()
                next = 0
            } catch (e: IOException) {
                note = if (e is Forged) K("업데이트 파일에 문제가 있어 설치하지 않았어요.") else K("업데이트를 확인하지 못했어요. 잠시 뒤 다시 확인해요.")
                next = time + 3600_000L
            } finally { percent = -1; busy = false }
        }
        return readyVersion(context) ?: if (now || store.autoUpdate) fromPc(context, store) else null
    }

    /** 앱에 서명한 키. 업데이트 목록도 같은 키로 서명한다. */
    private fun key(context: Context): PublicKey {
        val signer = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo!!.apkContentsSigners[0]
        return CertificateFactory.getInstance("X.509").generateCertificate(signer.toByteArray().inputStream()).publicKey
    }

    /** 시험할 때만 바꾼다. */
    internal var depot: (Context) -> Depot = { Depot.github(it.assets.open("update-address.txt").bufferedReader().readText().trim()) }
    internal var signedBy: (Context) -> PublicKey = ::key

    private fun fromInternet(context: Context) {
        val depot = depot(context)
        val list = ByteArrayOutputStream()
        depot.get("update.txt", 65_536, { list.reset(); list })
        val release = Release.read(list.toByteArray(), signedBy(context)) ?: return
        // 서명이 맞는 예전 목록을 다시 보여 줘 새 버전을 숨기는 것을 막는다.
        val store = Store(context)
        if (store.newestSeen.isNotEmpty() && Net.older(release.version, store.newestSeen)) throw IOException()
        store.newestSeen = release.version
        if (!Net.older(Net.version(context), release.version)) return
        val file = file(context)
        if (release.matches(file)) return
        val part = File(context.cacheDir, "update.part")
        depot.get(release.file, release.size, { part.outputStream() }) { percent = (it * 100 / release.size).toInt() }
        if (!release.matches(part)) { part.delete(); throw Forged("파일이 목록과 다름") }
        if (info(context, part) != null) part.renameTo(file)
    }

    /** PC에 새 앱이 있으면 받아 두고 버전을 돌려준다. 없거나 PC에 닿지 않으면 null */
    private fun fromPc(context: Context, store: Store): String? {
        val link = Net.older(context, store).firstOrNull() ?: return null
        val file = file(context)
        val part = File(context.cacheDir, "update.part")
        if (!Net.remote(context, store, link.id).download(part)) return null
        val version = info(context, part)?.versionName ?: return null
        return if (part.renameTo(file)) version else null
    }

    /** 결과는 [InstallReceiver]로 온다. 안드로이드 12부터는 허용해 둔 앱의 업데이트를 다시 묻지 않는다. */
    fun install(context: Context, file: File) {
        val installer = context.packageManager.packageInstaller
        val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        try {
            installer.openSession(installer.createSession(p)).use { s ->
                s.openWrite("app", 0, file.length()).use { to -> file.inputStream().use { it.copyTo(to) }; s.fsync(to) }
                // 설치 관리자가 결과를 채워 넣으므로 바꿀 수 있어야 한다. 받는 곳은 이 앱으로 정해져 있다.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                s.commit(PendingIntent.getBroadcast(context, 0, Intent(context, InstallReceiver::class.java), flags).intentSender)
            }
        } catch (e: IOException) { notify(context, L("업데이트하지 못했어요. 앱을 열어 다시 시도해 주세요."), open(context)) }
    }

    /** 앱을 보고 있지 않을 때 스스로 업데이트하거나, 그럴 수 없으면 알림을 보낸다. */
    fun quietly(context: Context, store: Store) {
        if (MainActivity.shown || !store.autoUpdate || !store.agreed && store.links.isEmpty()) return
        val version = fetch(context, store) ?: return
        if (store.offered == version || MainActivity.shown) return
        store.offered = version
        if (Build.VERSION.SDK_INT >= 31 && context.packageManager.canRequestPackageInstalls()) install(context, file(context))
        else notify(context, L("v{0}이 준비됐어요. 눌러서 업데이트하세요.", version), open(context))
    }

    private fun open(context: Context) = Intent(context, MainActivity::class.java)

    fun notify(context: Context, text: String, open: Intent) {
        val m = context.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel("update", L("업데이트 알림"), NotificationManager.IMPORTANCE_DEFAULT))
        m.notify(3, Notification.Builder(context, "update").setSmallIcon(R.drawable.ic_note).setContentTitle(NAME).setContentText(text).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, 3, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
    }
}

class InstallReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        Words.use(context, Store(context).language)
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> {}
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val ask = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                if (MainActivity.shown) context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                else Updater.notify(context, L("새 버전이 준비됐어요. 눌러서 업데이트하세요."), ask)
            }
            else -> Updater.notify(context, L("업데이트하지 못했어요. 앱을 열어 다시 시도해 주세요."), Intent(context, MainActivity::class.java))
        }
    }
}

/** 들고 다니는 폰이 와이파이에 있을 때 가끔 새 앱을 확인한다. 집에 두는 폰은 [RelayService]가 확인한다. */
class UpdateJob : JobService() {
    override fun onStartJob(job: JobParameters): Boolean {
        val store = Store(this)
        Words.use(this, store.language)
        thread {
            store.links.forEach { try { Net.remote(this, store, it.id).direct() } catch (e: IOException) { } catch (e: Refused) { } }
            try { Updater.quietly(this, store) } catch (e: IOException) { } finally { jobFinished(job, false) }
        }
        return true
    }

    override fun onStopJob(job: JobParameters) = false

    companion object {
        fun schedule(context: Context) {
            val s = context.getSystemService(JobScheduler::class.java)
            if (s.getPendingJob(1) != null) return
            s.schedule(JobInfo.Builder(1, ComponentName(context, UpdateJob::class.java)).setPeriodic(6 * 3600_000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED).setPersisted(true).build())
        }
    }
}
