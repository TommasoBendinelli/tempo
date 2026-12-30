package org.tbend.tempo

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.net.Uri
import android.location.Location
import android.os.Build
import android.os.PowerManager
import android.provider.CalendarContract
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.Tasks
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Notices when the reminders that wait for something ([Trigger]) are due. Tempo itself never rings: Quiora writes them in Tide.
 * Google Play Services watches the places (geofences) and
 * Android tells of Bluetooth devices, both also while Tempo is closed. What rings is read from the calendar at that
 * moment, so a reminder done, changed or deleted meanwhile stays quiet. Nothing here runs on the main thread.
 */
object Triggers {
    const val TAG = "TempoWhen"
    const val FENCE = "org.tbend.tempo.WHEN_FENCE"
    const val MEET = "org.tbend.tempo.WHEN_MEET"
    private const val MEET_DAYS = 60L
    private const val MEET_JOB = 7
    private const val MET = "met:"
    private const val TIDE_MILLIS = 4_000L
    private const val RADIUS_METRES = 150f
    /** At a shop: this near for this long, so that a tram going past it does not ring. */
    private const val SHOP_METRES = 100f
    /** Indoors the position is often only good to 100 m, too vague to be sure of the small circle (the Migros in Zürich HB,
     *  30 Dec 2026): a stay in this one asks whether the shop is near the best guess ([Shops.roughlyAt]). */
    private const val SHOP_ROUGH_METRES = 200f
    private const val STAY_MILLIS = 60_000
    private const val BESIDE_HOME = 200.0
    /** Android allows an app 100 places. */
    private const val MAX_FENCES = 95
    private const val MAX_SHOPS = 45
    private const val SHOP = "shop|"
    private const val ROUGH = "rough|"
    /** With a number: Play Services gives a fence of the same name the side the old one had, and then never tells of leaving it. */
    private const val AREA = "area|"
    private const val SHOPS_FOR = "shops_for"
    /** A position wandering over the edge, or a device connecting twice, is one time. */
    private const val PAUSE_MILLIS = 30 * 60_000L

    /** What Tempo still has to be allowed before the reminders can ring, in the order to ask. */
    enum class Need { LOCATE, LOCATE_ALWAYS, BLUETOOTH, BATTERY }

    private fun prefs(context: Context) = context.getSharedPreferences("triggers", Context.MODE_PRIVATE)

    fun granted(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun waiting(context: Context): List<Item> {
        val store = CalendarStore(context)
        if (!store.canRead()) return emptyList()
        return store.conditional(store.calendars()).filterNot { it.done || it.trigger!!.isBacklog }
    }

    fun missing(context: Context, waiting: List<Item> = waiting(context)): Need? {
        val triggers = waiting.mapNotNull(Item::trigger).filterNot(Trigger::isBacklog)
        val places = triggers.any(Trigger::watchesPlaces)
        return when {
            triggers.isEmpty() -> null
            places && !granted(context, Manifest.permission.ACCESS_FINE_LOCATION) -> Need.LOCATE
            places && !granted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) -> Need.LOCATE_ALWAYS
            Build.VERSION.SDK_INT >= 31 && triggers.any { it.kind == TriggerKind.CONNECT } &&
                !granted(context, Manifest.permission.BLUETOOTH_CONNECT) -> Need.BLUETOOTH
            !context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName) &&
                !prefs(context).getBoolean("battery_asked", false) -> Need.BATTERY
            else -> null
        }
    }

    /** Working with the battery saver is only asked once: they ring without it too, maybe later. */
    fun batteryAsked(context: Context) = prefs(context).edit().putBoolean("battery_asked", true).apply()

    // MARK: Watching the places

    private fun fenceId(item: Item) = "${item.eventId}|${item.trigger!!.kind.word}|${item.trigger.target}"

    private fun fenceIntent(context: Context) = PendingIntent.getBroadcast(context, 1,
        Intent(context, TriggerReceiver::class.java).setAction(FENCE),
        PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))

    private fun fence(id: String, latitude: Double, longitude: Double, radius: Float, transition: Int) = Geofence.Builder().setRequestId(id)
        .setCircularRegion(latitude, longitude, radius).setExpirationDuration(Geofence.NEVER_EXPIRE).setTransitionTypes(transition)
        .setLoiteringDelay(STAY_MILLIS).build()

    /**
     * Watches the places of the waiting reminders and no others. A place already watched is left alone: watching it anew
     * would forget on which side of it the phone was. [anew]: after a restart or an update nothing is watched any more.
     * [at]: the phone left the area whose shops are watched, and is here now.
     */
    @Synchronized
    @SuppressLint("MissingPermission")
    fun sync(context: Context, anew: Boolean = false, at: Location? = null) {
        if (!CalendarStore(context).canRead()) return
        runCatching {
            val prefs = prefs(context)
            val waiting = waiting(context)
            val ids = waiting.map { it.eventId.toString() }.toSet()
            val old = prefs.all.keys.filter { key -> listOf(RANG, MET).any { key.startsWith(it) && key.removePrefix(it) !in ids } }
            if (old.isNotEmpty()) prefs.edit().apply { old.forEach(::remove) }.apply()

            meetings(context, waiting)
            val places = waiting.filter { it.trigger!!.isPlace }.associateBy(::fenceId).mapValues { (id, item) ->
                val trigger = item.trigger!!
                fence(id, trigger.latitude, trigger.longitude, RADIUS_METRES, BOTH)
            }
            val watched = prefs.getStringSet(FENCES, emptySet()).orEmpty()
            val terms = waiting.filter { it.trigger!!.kind == TriggerKind.SHOP }.flatMap { it.trigger!!.terms }.toSortedSet()
            val allowed = granted(context, Manifest.permission.ACCESS_FINE_LOCATION) && granted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            // The shops around: those watched already, until others are asked for or the phone leaves the area.
            val known = watched.filter { it.startsWith(SHOP) || it.startsWith(ROUGH) || it.startsWith(AREA) }.toSet()
            val renew = terms.isNotEmpty() && allowed && (anew || at != null || known.isEmpty() || prefs.getString(SHOPS_FOR, "") != terms.joinToString(","))
            val around = if (renew) (at ?: position(context))?.let { around(context, terms, it, MAX_FENCES - places.size) } else null
            val shops = around?.keys ?: if (terms.isEmpty()) emptySet() else known
            // Until all of it is watched, the next sync tries again.
            if (renew) prefs.edit().remove(SHOPS_FOR).apply()
            if (renew && around == null) Log.w(TAG, "no position yet: the shops wait")

            val wanted = places.keys + shops
            if (wanted.isEmpty() && watched.isEmpty()) return
            val client = LocationServices.getGeofencingClient(context)
            val gone = watched - wanted
            if (gone.isNotEmpty()) Tasks.await(client.removeGeofences(gone.toList()), 8, TimeUnit.SECONDS)
            var now = watched - gone
            prefs.edit().putStringSet(FENCES, now).apply()
            val builders = places + around.orEmpty()
            val new = builders.filterKeys { anew || it !in now }
            if (new.isEmpty() || !allowed) return
            // Being at home already is not arriving there: which side the phone is on now is written down first.
            val sided = new.filter { it.value.transitionTypes == BOTH }
            val here = if (sided.isEmpty()) null else at ?: position(context)
            var inside = prefs.getStringSet(INSIDE, emptySet()).orEmpty().filter { it in now || it in new }.toSet()
            if (here != null) inside = inside - sided.keys + sided.filterValues { within(here, it) }.keys
            prefs.edit().putStringSet(INSIDE, inside).apply()
            // For leaving, Play Services tells of being inside, in case the position was not known yet.
            val leaving = places.filterKeys { id -> id in new && waiting.any { it.trigger!!.kind == TriggerKind.LEAVE && fenceId(it) == id } }
            for ((some, first) in listOf(leaving to GeofencingRequest.INITIAL_TRIGGER_ENTER, new - leaving.keys to 0)) if (some.isNotEmpty())
                Tasks.await(client.addGeofences(GeofencingRequest.Builder().setInitialTrigger(first).addGeofences(some.values.toList()).build(),
                    fenceIntent(context)), 8, TimeUnit.SECONDS)
            now = now + new.keys
            prefs.edit().putStringSet(FENCES, now).apply()
            if (around != null) prefs.edit().putString(SHOPS_FOR, terms.joinToString(",")).apply()
            Log.i(TAG, "watching ${now.size} places, ${now.count { it.startsWith(SHOP) }} of them shops")
        }.onFailure { Log.w(TAG, "could not watch the places", it) }
    }

    /** The nearest shops [terms] mean, and the area in which they stay the nearest: leaving it asks for others. */
    private fun around(context: Context, terms: Collection<String>, here: Location, room: Int): Map<String, Geofence> {
        val found = Shops.matching(Shops.all(context), terms).map { it to Shops.distance(here.latitude, here.longitude, it) }.sortedBy { it.second }
        val near = found.take(minOf(MAX_SHOPS, (room - 1) / 2).coerceAtLeast(0))
        val homes = lociPlaces(context).filter { it.name.equals("Home", ignoreCase = true) }
        val out = mutableMapOf<String, Geofence>()
        for ((shop, _) in near) {
            // Beside home the phone cannot tell the shop from the flat: it rings on coming back, still in the street.
            val beside = homes.any { Shops.distance(it.latitude, it.longitude, shop) < BESIDE_HOME }
            if (!beside) out[ROUGH + shop.spot] = fence(ROUGH + shop.spot, shop.latitude, shop.longitude, SHOP_ROUGH_METRES, Geofence.GEOFENCE_TRANSITION_DWELL)
            out[SHOP + shop.spot] = fence(SHOP + shop.spot, shop.latitude, shop.longitude, if (beside) RADIUS_METRES else SHOP_METRES,
                if (beside) BOTH else Geofence.GEOFENCE_TRANSITION_DWELL)
        }
        if (near.size < found.size && near.isNotEmpty())
            (AREA + System.currentTimeMillis()).let { out[it] = fence(it, here.latitude, here.longitude, (near.last().second * 0.7).coerceAtLeast(500.0).toFloat(), Geofence.GEOFENCE_TRANSITION_EXIT) }
        return out
    }

    private fun within(here: Location, fence: Geofence): Boolean {
        val metres = FloatArray(1)
        Location.distanceBetween(here.latitude, here.longitude, fence.latitude, fence.longitude, metres)
        return metres[0] < fence.radius
    }

    @SuppressLint("MissingPermission")
    private fun position(context: Context): Location? {
        val client = LocationServices.getFusedLocationProviderClient(context)
        return runCatching { Tasks.await(client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null), 10, TimeUnit.SECONDS) }.getOrNull()
            ?: runCatching { Tasks.await(client.lastLocation, 3, TimeUnit.SECONDS) }.getOrNull()
    }

    /** Google Play Services stopped watching (location was turned off): the next [sync] starts again. */
    fun forgotten(context: Context) = prefs(context).edit().remove(FENCES).remove(SHOPS_FOR).apply()

    // MARK: Meeting someone

    /** The next entries that name [person], in the calendars on the phone. */
    fun meetings(context: Context, person: String, days: Long = MEET_DAYS): List<Item> {
        val store = CalendarStore(context)
        val calendars = store.calendars()
        val rows = Calendars.classify(calendars)
        // Not holidays and the birthdays Google makes: nobody is met there.
        val real = rows.filter { it.section != CalendarSection.OTHER }.map { it.cal.id }.toSet()
        val mine = rows.filter { it.section == CalendarSection.MINE }.map { it.cal.id }.toSet()
        val me = calendars.filter { it.id in mine }.map { it.account.substringBefore('@') }.filter { '.' in it }.flatMap(Meetings::words).toSet()
        val now = System.currentTimeMillis()
        val events = store.items(now - 86_400_000L, now + days * 86_400_000L, real, calendars)
        val guests = store.guests(events.map(Item::eventId).toSet())
        return events.filter { Meetings.names(it, person, guests[it.eventId].orEmpty(), mine, me) }.sortedBy { it.begin }
    }

    /**
     * Rings what is due for the reminders that wait for a person and sets the alarm for the next ring. A changed
     * calendar runs this again ([CalendarJob]), so a dinner entered this afternoon still rings before it.
     */
    private fun meetings(context: Context, waiting: List<Item>) {
        val waits = waiting.filter { it.trigger!!.kind == TriggerKind.MEET }
        val alarm = context.getSystemService(AlarmManager::class.java)
        val wake = PendingIntent.getBroadcast(context, 2, Intent(context, TriggerReceiver::class.java).setAction(MEET),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val jobs = context.getSystemService(JobScheduler::class.java)
        if (waits.isEmpty()) { alarm.cancel(wake); jobs.cancel(MEET_JOB); return }
        CalendarJob.arm(context, MEET_JOB)
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val prefs = prefs(context)
        var next = Long.MAX_VALUE
        for (item in waits) {
            val rung = prefs.getStringSet(MET + item.eventId, emptySet()).orEmpty()
            val rings = Meetings.rings(meetings(context, item.trigger!!.target).filter { it.begin >= item.begin || it.allDay }, now, zone)
                .filter { it.key !in rung }
            rings.lastOrNull { it.at <= now }?.let { ring ->
                val said = tell(context, item, (if (ring.before) "Soon: " else "") + Meetings.text(ring, zone))
                if (said) prefs.edit().putStringSet(MET + item.eventId, (rung + rings.filter { it.at <= now }.map { it.key }).toList().takeLast(40).toSet())
                    .putLong(RANG + item.eventId, now).apply()
            }
            rings.firstOrNull { it.at > now }?.let { next = minOf(next, it.at) }
        }
        if (next == Long.MAX_VALUE) { alarm.cancel(wake); return }
        if (Build.VERSION.SDK_INT < 31 || alarm.canScheduleExactAlarms()) alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, wake)
        else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, wake)
        Log.i(TAG, "next meeting ring at ${java.time.Instant.ofEpochMilli(next)}")
    }

    // MARK: Ringing

    /** Writes down that the phone is now in or out of [fences]; which of them it was in before. */
    @Synchronized
    private fun cross(context: Context, fences: Set<String>, entered: Boolean): Set<String> {
        val inside = prefs(context).getStringSet(INSIDE, emptySet()).orEmpty()
        prefs(context).edit().putStringSet(INSIDE, if (entered) inside + fences else inside - fences).apply()
        return inside.intersect(fences)
    }

    fun arrivedOrLeft(context: Context, fences: Set<String>, transition: Int, at: Location?) {
        val waiting = waiting(context)
        val stayed = transition == Geofence.GEOFENCE_TRANSITION_DWELL
        val entered = transition == Geofence.GEOFENCE_TRANSITION_ENTER
        val was = if (stayed) emptySet() else cross(context, fences.filterNot { it.startsWith(AREA) }.toSet(), entered)
        waiting.filter { it.trigger!!.isPlace && fenceId(it) in fences }.forEach {
            if (it.trigger!!.crossed(entered, fenceId(it) in was)) ring(context, it)
            else Log.i(TAG, "${fenceId(it)}: ${if (entered) "in" else "out"}, was ${if (fenceId(it) in was) "in" else "out"}: nothing to say")
        }
        val spots = fences.filter { it.startsWith(SHOP) && (stayed || entered && it !in was) }.map { it.removePrefix(SHOP) }.toSet()
        val rough = if (stayed) fences.filter { it.startsWith(ROUGH) }.map { it.removePrefix(ROUGH) }.toSet() else emptySet()
        if (spots.isNotEmpty() || rough.isNotEmpty()) waiting.filter { it.trigger!!.kind == TriggerKind.SHOP }.forEach { item ->
            val shops = Shops.matching(Shops.all(context), item.trigger!!.terms)
            val shop = shops.firstOrNull { it.spot in spots }
                ?: at?.let { here -> Shops.roughlyAt(shops.filter { it.spot in rough }, here.latitude, here.longitude, here.accuracy, SHOP_METRES) }
            shop?.let { ring(context, item, it.label) }
        }
        if (fences.any { it.startsWith(AREA) }) sync(context, at = at)
    }

    fun connected(context: Context, address: String) =
        waiting(context).filter { it.trigger!!.kind == TriggerKind.CONNECT && address.uppercase(Locale.ROOT) in it.trigger.addresses }.forEach { ring(context, it) }

    /** When each reminder last rang, by event. */
    fun rang(context: Context): Map<Long, Long> = prefs(context).all.mapNotNull { (key, value) ->
        if (key.startsWith(RANG) && value is Long) key.removePrefix(RANG).toLongOrNull()?.let { it to value } else null
    }.toMap()

    /** It may ring again: the user changed it, or asked for the next time. */
    fun again(context: Context, eventId: Long) = prefs(context).edit().remove(RANG + eventId).remove(MET + eventId).apply()

    fun due(item: Item, rangAt: Long?, now: ZonedDateTime): Boolean {
        val trigger = item.trigger ?: return false
        if (item.done || item.begin > now.toInstant().toEpochMilli() || !trigger.allows(now)) return false
        return rangAt == null || trigger.every && now.toInstant().toEpochMilli() - rangAt >= PAUSE_MILLIS
    }

    @Synchronized
    private fun ring(context: Context, item: Item, why: String = item.trigger!!.whenLabel) {
        val now = ZonedDateTime.now()
        if (!due(item, rang(context)[item.eventId], now)) return
        if (tell(context, item, why))
            prefs(context).edit().putLong(RANG + item.eventId, now.toInstant().toEpochMilli()).apply()
    }

    /**
     * Has Quiora write it in Tide, which rings (user, 29 Dec 2026: "Stuff should not ring in Tempo"). Tide shows it without a network too.
     * False when Tide did not answer: then it counts as not rung. A second try has the same key, so it is not written twice.
     */
    private fun tell(context: Context, item: Item, why: String): Boolean {
        val arg = JSONObject().put("key", "${item.key}@${System.currentTimeMillis()}").put("title", item.shownTitle).put("why", why).put("note", item.note.take(500))
        repeat(2) {
            val taken = java.util.concurrent.CompletableFuture<Boolean>()
            thread(name = "Tempo to Tide") {
                taken.complete(runCatching {
                    val answer = context.contentResolver.call(Uri.parse("content://org.tbend.wagate.agent"), "reminder_rang", arg.toString(), null)
                    JSONObject(answer?.getString("result") ?: "{}").optBoolean("taken")
                }.onFailure { Log.w(TAG, "Tide did not answer", it) }.getOrDefault(false))
            }
            // Slow is not lost: Tide keeps the reminder before it goes to the network.
            if (runCatching { taken.get(TIDE_MILLIS, TimeUnit.MILLISECONDS) }.getOrDefault(true)) return true
        }
        Log.w(TAG, "Tide did not take ${item.key}")
        return false
    }

    // MARK: What to choose from

    data class Spot(val name: String, val address: String, val latitude: Double, val longitude: Double)

    /** The places named in Loci that have a position (it answers apps signed with the same key); none without Loci. */
    fun lociPlaces(context: Context): List<Spot> = runCatching {
        val answer = context.contentResolver.call(Uri.parse("content://org.tbend.loci.agent"), "list_places", """{"limit": 500}""", null)
        val items = JSONObject(answer?.getString("result") ?: return emptyList()).getJSONArray("items")
        (0 until items.length()).map(items::getJSONObject).filter { it.has("latitude") && it.has("longitude") }
            .map { Spot(it.getString("path"), it.optString("address"), it.getDouble("latitude"), it.getDouble("longitude")) }
    }.onFailure { Log.w(TAG, "no places from Loci", it) }.getOrDefault(emptyList())

    /** What the phone's address lookup finds for [text]; needs a network. */
    fun find(context: Context, text: String): List<Spot> =
        @Suppress("DEPRECATION") Geocoder(context, Locale.getDefault()).getFromLocationName(text, 5).orEmpty()
            .filter { it.hasLatitude() && it.hasLongitude() }
            .map { Spot(text, it.getAddressLine(0).orEmpty().ifBlank { text }, it.latitude, it.longitude) }

    /** The paired Bluetooth devices (address, name) without computers and phones, cars first. */
    @SuppressLint("MissingPermission")
    fun devices(context: Context): List<Pair<String, String>> = runCatching {
        context.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty()
            .filter { d -> d.bluetoothClass?.majorDeviceClass.let { it != BluetoothClass.Device.Major.COMPUTER && it != BluetoothClass.Device.Major.PHONE } }
            .sortedWith(compareBy({ !isCar(it) }, { it.name.orEmpty().lowercase() }))
            .map { it.address to (it.name ?: it.address) }
    }.getOrDefault(emptyList())

    @SuppressLint("MissingPermission")
    private fun isCar(d: BluetoothDevice) = d.bluetoothClass?.deviceClass.let {
        it == BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE || it == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO }

    private const val RANG = "rang:"
    private const val FENCES = "fences"
    /** The places the phone is in now. Play Services does not keep it over its own restarts. */
    private const val INSIDE = "inside"
    private const val BOTH = Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT
}

/** The places' geofences and the meetings' alarm; only Tempo's own PendingIntents reach it. */
class TriggerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val event = if (intent.action == Triggers.FENCE) GeofencingEvent.fromIntent(intent) else null
        work("Tempo when") {
            when (intent.action) {
                Triggers.MEET -> Triggers.sync(app)
                Triggers.FENCE -> when {
                    event == null -> Unit
                    event.hasError() -> {
                        Log.w(Triggers.TAG, "places: " + GeofenceStatusCodes.getStatusCodeString(event.errorCode))
                        Triggers.forgotten(app)
                    }
                    else -> Triggers.arrivedOrLeft(app, event.triggeringGeofences.orEmpty().map { it.requestId }.toSet(), event.geofenceTransition, event.triggeringLocation)
                }
            }
        }
    }
}

/** Runs when any calendar changed, while a reminder waits for a person, and arms itself again. */
class CalendarJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        thread(name = "Tempo calendar changed") {
            // A content job is over once it ran; sync arms the next one.
            jobFinished(params, false)
            Triggers.sync(app)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = true

    companion object {
        fun arm(context: Context, id: Int) {
            val job = JobInfo.Builder(id, ComponentName(context, CalendarJob::class.java))
                .addTriggerContentUri(JobInfo.TriggerContentUri(CalendarContract.CONTENT_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                .setTriggerContentUpdateDelay(10_000).setTriggerContentMaxDelay(120_000).build()
            context.getSystemService(JobScheduler::class.java).schedule(job)
        }
    }
}

/** A Bluetooth device connected; only the system can send this. */
class ConnectReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BluetoothDevice.ACTION_ACL_CONNECTED) return
        val address = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)?.address ?: return
        val app = context.applicationContext
        work("Tempo connected") { Triggers.connected(app, address) }
    }
}

private fun BroadcastReceiver.work(name: String, run: () -> Unit) {
    val pending = goAsync()
    thread(name = name) {
        try {
            runCatching(run).onFailure { Log.w(Triggers.TAG, name, it) }
        } finally {
            pending.finish()
        }
    }
}
