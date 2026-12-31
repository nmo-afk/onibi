package tv.onibi.app

import android.app.AlertDialog
import android.app.Activity
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/** A daily OS job and app startup use the same freshness checks. Nothing here opens a stream. */
internal object LiveRefresh {
    private const val JOB=706
    private val worker=Executors.newSingleThreadExecutor()
    private val pictures=Executors.newSingleThreadExecutor()
    private val ui by lazy { Handler(Looper.getMainLooper()) }
    private val observers=mutableSetOf<(String)->Unit>()
    @Volatile private var checked=0L
    fun observe(listener: (String)->Unit) { observers.add(listener) }
    fun remove(listener: (String)->Unit) { observers.remove(listener) }
    private fun publish(scope: String) { ui.post { observers.toList().forEach { it(scope) } } }
    private fun prefs(c: Context)=c.getSharedPreferences("onibi_settings",0)
    private fun enabled(c: Context)=prefs(c).getBoolean("daily_tv_guide",true)
    fun due(last: Long,now: Long,previous: Long,current: LiveSelection): Boolean {
        if (previous!=current.code || last<=0 || last>now+300 || now-last>=86400L) return true
        if (now-last<21600L) return false
        val zone=java.time.ZoneId.systemDefault()
        return java.time.Instant.ofEpochSecond(last).atZone(zone).toLocalDate()!=
            java.time.Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
    }
    private fun schedule(app: Context,needed: Boolean) {
        runCatching {
            val jobs=app.getSystemService(JobScheduler::class.java) ?: return
            val job=jobs.getPendingJob(JOB)
            if (!needed) {
                if (job!=null) jobs.cancel(JOB)
            } else if (job==null) {
                jobs.schedule(JobInfo.Builder(JOB,ComponentName(app,GuideRefreshJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(TimeUnit.DAYS.toMillis(1)).setPersisted(true).build())
            }
        }
    }
    @Synchronized fun check(context: Context,immediate: Boolean=false) {
        val now=epochNow()
        if (!immediate && checked>0 && now-checked in 0L..899L) return
        checked=now
        val app=context.applicationContext
        worker.execute { runCatching { update(app) } }
    }
    fun job(context: Context,complete: ()->Unit): Future<*> {
        val app=context.applicationContext
        return worker.submit {
            try { update(app) } finally { if (!Thread.currentThread().isInterrupted) ui.post(complete) }
        }
    }
    fun refreshCategories(context: Context,scope: String) {
        val app=context.applicationContext
        app.getSharedPreferences("guide_$scope",0).edit()
            .putString("refresh_status","Updating selected categories…").apply()
        worker.execute { runCatching { update(app,scope) } }
    }
    private fun update(app: Context,request: String?=null) {
        val account=app.xtream()
        val playlist=M3uProfile.current(app)
        schedule(app,enabled(app) && (account!=null || playlist!=null))
        if (request==null && !enabled(app)) return
        if (account!=null && (request==null || request==account.scope)) process(app,account.scope,account.base,{ true },request!=null,
            valid={ app.xtream()?.let { it.scope==account.scope && it.password==account.password }==true },
            channels={ store,valid ->
                val groups=XtreamClient().groups(account)
                if (!valid()) throw InterruptedException()
                store.saveGroups(groups)
                store.refreshChannels(account,XtreamGroup(null,"All channels"),valid)
            },
            guide={ store,valid -> store.importGuide(account,valid) })
        if (playlist!=null && (request==null || request==playlist.scope) && !Thread.currentThread().isInterrupted) {
            var current: M3uProfile=playlist
            process(app,playlist.scope,playlist.url,{ current.xml.isNotBlank() },request!=null,
                valid={ M3uProfile.current(app)?.revision==current.revision },
                channels={ _,valid ->
                    val next=M3uProfile(playlist.url,playlist.xml)
                    val count=next.install(app,playlist.revision,valid)
                    current=next
                    count
                },
                guide={ store,valid -> current.download(store,valid) })
        }
    }

    private fun process(app: Context,scope: String,origin: String,hasGuide: ()->Boolean,requested: Boolean,valid: ()->Boolean,
                        channels: (GuideStore,()->Boolean)->Int,guide: (GuideStore,()->Boolean)->Int) {
        val choice=LiveSelection.current(app,scope)
        val flags=app.getSharedPreferences("guide_$scope",0)
        val now=epochNow()
        val active={ (requested || enabled(app)) && choice==LiveSelection.current(app,scope) && valid() }
        if (!active()) return
        try {
            GuideStore(app,scope).use { store ->
                val listDue=due(store.stamp("channels:"),now,store.stamp("selection"),choice)
                val guideDue=hasGuide() && (store.stamp("guide_match_version")<2L || due(store.stamp("xml"),now,store.stamp("xml_selection"),choice))
                fun supplement() {
                    if (active() && prefs(app).getBoolean("supplement_epg",true)) {
                        val added=try { store.fillGuideGaps(now,active) }
                            catch (e: InterruptedException) { throw e }
                            catch (_: Exception) { 0 }
                        if (added>0 && active()) {
                            flags.edit().putString("refresh_status","${store.channelCount()} channels  ·  ${store.stamp("xml_rows")} listings  ·  $added supplementary").apply()
                            publish(scope)
                        }
                    }
                }
                if (!listDue && !guideDue) {
                    supplement()
                    if (requested) {
                        flags.edit().putString("refresh_status","Selected channels are up to date.").apply()
                        publish(scope)
                    }
                    return
                }
                if (!requested && flags.getInt("guide_import",0)==6 && flags.getLong("attempt_selection",0L)==choice.code && now-flags.getLong("attempt",0L) in 0..1799) return
                flags.edit().putInt("guide_import",6).putLong("attempt",now).putLong("attempt_selection",choice.code)
                    .putString("refresh_status","Updating saved Live TV data…").apply()
                if (listDue) {
                    try {
                        channels(store,active)
                    } catch (e: Exception) {
                        if (e is InterruptedException || (e as? XtreamError)?.rateLimited==true) throw e
                        if (guideDue && active() && store.channelCount()>0 && store.stamp("selection")==choice.code)
                            guide(store,active)
                        throw e
                    }
                    if (!active()) return
                    publish(scope)
                }
                if (hasGuide() && active() && (guideDue || listDue && store.stamp("xml")==0L)) guide(store,active)
                if (!active()) return
                val saved=store.channelCount()
                val listings=store.stamp("xml_rows")
                flags.edit().putString("refresh_status","$saved channels"+if (hasGuide()) "  ·  $listings listings" else "").apply()
                publish(scope)
                if (flags.getBoolean("logos",true)) prefetch(app,scope,origin,active)
                supplement()
            }
        } catch (_: InterruptedException) {
            // A stopped job or account change must never publish into another profile.
        } catch (e: Exception) {
            if (active()) {
                flags.edit().putString("refresh_status",(e as? XtreamError)?.message
                    ?: "Refresh interrupted. Saved data is still available.").apply()
                publish(scope)
            }
        }
    }
    private fun prefetch(app: Context,scope: String,origin: String,active: ()->Boolean) {
        pictures.execute {
            runCatching {
                val flags=app.getSharedPreferences("guide_$scope",0)
                val page=GuideStore(app,scope).use { it.channels(limit=80) }
                for (c in page.distinctBy { it.logo ?: it.name }.take(24)) {
                    if (!flags.getBoolean("logos",true) || !active()) break
                    try { StationLogos.load(app,scope,c,origin) }
                    catch (_: java.io.IOException) { /* A single missing icon need not block the next one. */ }
                    Thread.sleep(350)
                }
            }
        }
    }
    fun label(c: Context)="Daily Live TV refresh  ·  "+if (enabled(c)) "On" else "Off"
    fun status(c: Context,scope: String): String {
        val flags=c.getSharedPreferences("guide_$scope",0)
        return flags.getString("refresh_status",null) ?: if (enabled(c)) "Daily refresh enabled" else "Manual refresh"
    }
    fun options(activity: Activity,changed: ()->Unit) {
        val automatic=enabled(activity)
        val supplement=prefs(activity).getBoolean("supplement_epg",true)
        AlertDialog.Builder(activity).setTitle("Daily Live TV refresh")
            .setMessage("Automatically update selected live channels and their guide each day. Choose Manage categories in your playlist to change the selection.")
            .setOnKeyListener(RemoteGuard()).setNegativeButton("Cancel",null)
            .setNeutralButton("Extra guide  ·  "+if (supplement) "On" else "Off") { _,_ ->
                prefs(activity).edit().putBoolean("supplement_epg",!supplement).apply()
                if (!supplement) check(activity,true)
                changed()
            }
            .setPositiveButton(if (automatic) "Turn off" else "Turn on") { _,_ ->
                prefs(activity).edit().putBoolean("daily_tv_guide",!automatic).apply()
                check(activity,true)
                changed()
            }.show()
    }
}

class GuideRefreshJob : JobService() {
    private var task: Future<*>?=null
    override fun onStartJob(params: JobParameters): Boolean {
        task=LiveRefresh.job(this) { jobFinished(params,false) }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        task?.cancel(true)
        return true
    }
}
