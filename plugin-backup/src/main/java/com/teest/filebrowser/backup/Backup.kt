package com.teest.filebrowser.backup

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.teest.filebrowser.kit.Kit
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ExcludeFileFilter
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import net.lingala.zip4j.progress.ProgressMonitor
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** One backup job: which folder, where to, and when. */
class Task(val id: Int) {
    var name by mutableStateOf("")
    var source by mutableStateOf("")
    var target by mutableStateOf("")
    var enabled by mutableStateOf(true)
    /** 0 = daily at [hour]:[minute], 1 = whenever Wi-Fi is connected (at most every [intervalHours] hours) */
    var trigger by mutableIntStateOf(0)
    var hour by mutableIntStateOf(3)
    var minute by mutableIntStateOf(0)
    var intervalHours by mutableIntStateOf(24)
    /** for the time trigger: wait for Wi-Fi if there is none at that time */
    var wifiOnly by mutableStateOf(true)
    var charging by mutableStateOf(false)
    var password by mutableStateOf("")
    /** 0 = store only, 1 = normal, 2 = maximum */
    var level by mutableIntStateOf(1)
    /** how many backups stay (0 = all) */
    var keep by mutableIntStateOf(5)
    var skipUnchanged by mutableStateOf(true)

    var lastRun by mutableLongStateOf(0L)
    var lastOk by mutableStateOf(true)
    var lastMsg by mutableStateOf("")
    var lastSize by mutableLongStateOf(0L)
    var lastStamp by mutableLongStateOf(0L)

    fun copyConfig(o: Task) {
        name = o.name; source = o.source; target = o.target; enabled = o.enabled; trigger = o.trigger
        hour = o.hour; minute = o.minute; intervalHours = o.intervalHours; wifiOnly = o.wifiOnly; charging = o.charging
        password = o.password; level = o.level; keep = o.keep; skipUnchanged = o.skipUnchanged
    }

    fun toJson() = JSONObject().put("id", id).put("name", name).put("source", source).put("target", target).put("enabled", enabled)
        .put("trigger", trigger).put("hour", hour).put("minute", minute).put("interval", intervalHours).put("wifi", wifiOnly)
        .put("charging", charging).put("password", password).put("level", level).put("keep", keep).put("skip", skipUnchanged)
        .put("lastRun", lastRun).put("lastOk", lastOk).put("lastMsg", lastMsg).put("lastSize", lastSize).put("lastStamp", lastStamp)

    companion object {
        fun fromJson(o: JSONObject) = Task(o.getInt("id")).apply {
            name = o.optString("name"); source = o.optString("source"); target = o.optString("target"); enabled = o.optBoolean("enabled", true)
            trigger = o.optInt("trigger"); hour = o.optInt("hour", 3); minute = o.optInt("minute"); intervalHours = o.optInt("interval", 24)
            wifiOnly = o.optBoolean("wifi", true); charging = o.optBoolean("charging"); password = o.optString("password")
            level = o.optInt("level", 1); keep = o.optInt("keep", 5); skipUnchanged = o.optBoolean("skip", true)
            lastRun = o.optLong("lastRun"); lastOk = o.optBoolean("lastOk", true); lastMsg = o.optString("lastMsg")
            lastSize = o.optLong("lastSize"); lastStamp = o.optLong("lastStamp")
        }
    }
}

object Backup {
    val tasks = mutableStateListOf<Task>()
    /** running tasks and how far they are (0..1) */
    val progress = mutableStateMapOf<Int, Float>()
    /** the task being edited (kept here so a folder picker in between does not lose it) */
    var draft by mutableStateOf<Task?>(null)
    var draftIsNew = false

    private lateinit var prefs: SharedPreferences
    private val cancelled = HashSet<Int>()

    @Synchronized fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        prefs = ctx.applicationContext.getSharedPreferences("backup", Context.MODE_PRIVATE)
        runCatching {
            val a = JSONArray(prefs.getString("tasks", "[]"))
            for (i in 0 until a.length()) tasks.add(Task.fromJson(a.getJSONObject(i)))
        }
    }

    @Synchronized fun save() {
        val a = JSONArray()
        tasks.toList().forEach { a.put(it.toJson()) }
        prefs.edit().putString("tasks", a.toString()).apply()
    }

    fun newId(): Int = (tasks.maxOfOrNull { it.id } ?: 0) + 1

    fun add(t: Task) { tasks.add(t); save(); schedule(t, true) }
    fun update(t: Task) { save(); schedule(t, true) }
    fun remove(t: Task) { cancel(t.id); Kit.host.cancelJob(t.id); tasks.remove(t); save() }

    // ───────── planning ─────────

    private fun msUntil(hour: Int, minute: Int): Long {
        val c = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        if (c.timeInMillis <= System.currentTimeMillis() + 30_000L) c.add(Calendar.DAY_OF_YEAR, 1)
        return c.timeInMillis - System.currentTimeMillis()
    }

    /** When the next run is due at the earliest (for the list). */
    fun nextRun(t: Task): Long =
        if (t.trigger == 0) System.currentTimeMillis() + msUntil(t.hour, t.minute)
        else maxOf(System.currentTimeMillis(), t.lastRun + t.intervalHours * 3_600_000L)

    fun schedule(t: Task, force: Boolean) {
        val h = Kit.host
        if (!t.enabled) { h.cancelJob(t.id); return }
        if (!force && h.isJobScheduled(t.id)) return
        if (t.trigger == 0) {
            val delay = msUntil(t.hour, t.minute)
            // without a condition the system may run it up to 20 minutes late (saves battery); with Wi-Fi/charger it waits for them
            val deadline = if (t.wifiOnly || t.charging) 0L else delay + 20 * 60_000L
            h.scheduleJob(t.id, delay, deadline, t.wifiOnly, t.charging)
        } else {
            val delay = maxOf(0L, t.lastRun + t.intervalHours * 3_600_000L - System.currentTimeMillis())
            h.scheduleJob(t.id, delay, 0L, true, t.charging)
        }
    }

    fun ensureScheduled() { tasks.toList().forEach { runCatching { schedule(it, false) } } }

    // ───────── running ─────────

    fun cancel(id: Int) { synchronized(cancelled) { cancelled.add(id) } }
    private fun isCancelled(id: Int) = synchronized(cancelled) { id in cancelled }

    /** The system job: run the task, then plan the next run. */
    fun runJob(id: Int) {
        val t = tasks.firstOrNull { it.id == id } ?: return
        if (!t.enabled) return
        runCatching { run(t, manual = false) }
        schedule(t, true)
    }

    fun isRunning(id: Int) = progress.containsKey(id)

    /** Backs up one task. Blocks until done - call from a background thread. */
    fun run(t: Task, manual: Boolean) {
        synchronized(progress) { if (progress.containsKey(t.id)) return; progress[t.id] = 0f }
        synchronized(cancelled) { cancelled.remove(t.id) }
        try {
            val msg = doRun(t, manual)
            t.lastOk = true; t.lastMsg = msg
        } catch (e: Throwable) {
            t.lastOk = false
            t.lastMsg = if (isCancelled(t.id)) "Abgebrochen" else (e.message ?: e.javaClass.simpleName)
        } finally {
            t.lastRun = System.currentTimeMillis()
            progress.remove(t.id)
            save()
            if (!manual && (!t.lastOk || t.lastSize > 0)) notify(t)
        }
    }

    private class Scan(val files: Int, val bytes: Long, val newest: Long)

    private fun scan(src: File, skip: File?): Scan {
        var n = 0; var b = 0L; var m = 0L
        src.walkTopDown().onEnter { skip == null || it.canonicalPath != skip.canonicalPath }.forEach {
            if (it.isFile) { n++; b += it.length(); if (it.lastModified() > m) m = it.lastModified() }
        }
        return Scan(n, b, m)
    }

    private fun safeName(t: Task) = t.name.replace(Regex("[^A-Za-z0-9ÄÖÜäöüß._-]+"), "_").trim('_').ifEmpty { "Backup" }

    private fun doRun(t: Task, manual: Boolean): String {
        val src = File(t.source)
        if (!src.isDirectory) throw IllegalStateException("Quellordner nicht gefunden")
        val dst = File(t.target)
        if (!dst.isDirectory && !dst.mkdirs()) throw IllegalStateException("Zielordner kann nicht angelegt werden")
        val srcPath = src.canonicalPath
        val dstPath = dst.canonicalPath
        if (dstPath == srcPath) throw IllegalStateException("Ziel und Quelle sind derselbe Ordner")
        val inside = dstPath.startsWith(srcPath + File.separator)
        val sc = scan(src, if (inside) dst else null)
        if (sc.files == 0) { t.lastSize = 0; return "Quellordner ist leer" }
        val stamp = sc.newest * 31 + sc.files
        if (!manual && t.skipUnchanged && t.lastStamp == stamp && t.lastRun > 0) { t.lastSize = 0; return "Keine Änderungen seit der letzten Sicherung" }
        if (dst.usableSpace < sc.bytes / 2) throw IllegalStateException("Zu wenig freier Speicher im Zielordner")

        val safe = safeName(t)
        val out = File(dst, "${safe}_${SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.GERMANY).format(Date())}.zip")
        val tmp = File(dst, out.name + ".part")
        tmp.delete()

        val pw = t.password
        val zf = if (pw.isEmpty()) ZipFile(tmp) else ZipFile(tmp, pw.toCharArray())
        val params = ZipParameters().apply {
            compressionMethod = if (t.level == 0) CompressionMethod.STORE else CompressionMethod.DEFLATE
            compressionLevel = if (t.level == 2) CompressionLevel.MAXIMUM else CompressionLevel.NORMAL
            isIncludeRootFolder = true
            if (pw.isNotEmpty()) { isEncryptFiles = true; encryptionMethod = EncryptionMethod.AES; aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256 }
            if (inside) excludeFileFilter = ExcludeFileFilter { f -> f.canonicalPath == dstPath || f.canonicalPath.startsWith(dstPath + File.separator) }
        }
        zf.isRunInThread = true
        zf.addFolder(src, params)
        val pm = zf.progressMonitor
        while (pm.state == ProgressMonitor.State.BUSY) {
            if (isCancelled(t.id)) pm.isCancelAllTasks = true
            progress[t.id] = (pm.percentDone / 100f).coerceIn(0f, 1f)
            Thread.sleep(250)
        }
        if (pm.result != ProgressMonitor.Result.SUCCESS) {
            tmp.delete()
            throw IllegalStateException(if (isCancelled(t.id)) "Abgebrochen" else pm.exception?.message ?: "Packen fehlgeschlagen")
        }
        if (!tmp.renameTo(out)) { tmp.delete(); throw IllegalStateException("Archiv konnte nicht abgelegt werden") }

        t.lastSize = out.length(); t.lastStamp = stamp
        // keep only the newest ones
        var removed = 0
        if (t.keep > 0) {
            dst.listFiles { f -> f.isFile && f.name.startsWith(safe + "_") && f.name.endsWith(".zip") }
                ?.sortedByDescending { it.lastModified() }?.drop(t.keep)?.forEach { if (it.delete()) removed++ }
        }
        return "${sc.files} Dateien gesichert" + if (removed > 0) ", $removed alte gelöscht" else ""
    }

    private fun notify(t: Task) {
        runCatching {
            val nm = Kit.app.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("backup", "Backup", NotificationManager.IMPORTANCE_LOW))
            val n = Notification.Builder(Kit.app, "backup").setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setContentTitle(if (t.lastOk) "Backup „${t.name}“ fertig" else "Backup „${t.name}“ fehlgeschlagen")
                .setContentText(t.lastMsg).setAutoCancel(true).build()
            nm.notify(9000 + t.id, n)
        }
    }
}
