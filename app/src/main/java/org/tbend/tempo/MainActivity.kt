package org.tbend.tempo

import android.Manifest
import android.content.ContentUris
import android.content.Intent
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.view.Menu
import android.view.View
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.R as M
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.tabs.TabLayout
import com.google.android.material.datepicker.CalendarConstraints
import com.google.android.material.datepicker.DateValidatorPointForward
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.abs

/** Tempo: the user's Google calendars as a month, a schedule of cards, and a list of only reminders and to-dos. */
class MainActivity : AppCompatActivity() {
    enum class Tab(val label: String) { MONTH("Month"), SCHEDULE("Schedule"), REMINDERS("Reminders") }

    private lateinit var store: CalendarStore
    private lateinit var prefs: TempoPrefs
    private lateinit var root: View
    private lateinit var toolbar: MaterialToolbar
    private lateinit var tabs: TabLayout
    private lateinit var month: MonthPager
    private lateinit var list: RecyclerView
    private lateinit var empty: TextView
    private lateinit var access: View
    private lateinit var add: ExtendedFloatingActionButton
    private val adapter = rowsAdapter()
    private fun rowsAdapter() = RowsAdapter(
        onOpen = ::open,
        onReschedule = ::reschedule,
        onHide = ::chooseHide,
        onDone = ::setDone,
        onOpenBacklog = ::openBacklog,
        onNote = ::allowTriggers,
    )
    private val schedule = ScheduleAdapter(onOpen = ::open, onHide = ::chooseHide, onDone = ::setDone)
    /** The Schedule scrolls to today once it is shown (on opening the tab, and on Today). */
    private var toToday = true
    /** The entry ("eventId:begin") to open once loaded, and whether to show the calendars or add a reminder: asked by Thoughts. */
    private var pendingOpen: String? = null
    private var pendingCalendars = false
    private var pendingNewReminder = false
    private var pendingReminderDay: LocalDate? = null
    /** The day whose list to open over the month once loaded. */
    private var pendingDay: LocalDate? = null

    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var loads = 0
    private var tab = Tab.MONTH
    private var showCompleted = false
    private var shownMonth: YearMonth = YearMonth.now()
    /** The day a new entry gets: today, or the 1st in another month. */
    private var selected: LocalDate = LocalDate.now()
    /** The month in the middle of those loaded ([MONTHS_AROUND]); null: none yet. */
    private var loadedMonth: YearMonth? = null
    private var monthItems: List<Item> = emptyList()
    private var daySheet: DaySheet? = null
    private var calendars: List<Cal> = emptyList()
    private var loadedItems: List<Item> = emptyList()
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val firstDayOfWeek get() = WeekFields.of(Locale.getDefault()).firstDayOfWeek

    private val askAccess = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { checkDay() }
    private var asked: ((Boolean) -> Unit)? = null
    private val askFor = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { given ->
        val then = asked
        asked = null
        then?.invoke(given.isNotEmpty() && given.values.all { it })
    }
    private var lastDay = LocalDate.now()
    private val newDay = Runnable { checkDay() }
    private val reloadSoon = Runnable { reload() }
    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) {
            main.removeCallbacks(reloadSoon)
            main.postDelayed(reloadSoon, 300)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = CalendarStore(this)
        prefs = TempoPrefs(this)
        root = findViewById(R.id.root)
        toolbar = findViewById(R.id.toolbar)
        tabs = findViewById(R.id.tabs)
        month = findViewById(R.id.month)
        list = findViewById(R.id.list)
        empty = findViewById(R.id.empty)
        access = findViewById(R.id.access)
        add = findViewById(R.id.add)

        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (tab == Tab.SCHEDULE) scheduleTitle()
            }
        })
        savedInstanceState?.getString(STATE_MONTH)?.let { showMonth(YearMonth.parse(it)) }
        month.show(shownMonth, smooth = false)
        month.onDay = ::openDay
        month.onMonth = ::monthShown

        Tab.entries.forEach { tabs.addTab(tabs.newTab().setText(it.label)) }
        tab = when (val name = prefs.tabName) {
            null -> when (prefs.tab) {
                1, 2 -> Tab.SCHEDULE
                3 -> Tab.REMINDERS
                else -> Tab.MONTH
            }
            else -> Tab.entries.firstOrNull { it.name == name } ?: Tab.MONTH
        }
        tabs.getTabAt(tab.ordinal)?.select()
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(t: TabLayout.Tab) {
                tab = Tab.entries[t.position]
                prefs.tabName = tab.name
                toToday = true
                list.scrollToPosition(0)
                reload()
            }
            override fun onTabUnselected(t: TabLayout.Tab) {}
            override fun onTabReselected(t: TabLayout.Tab) { goToday() }
        })

        showCompleted = savedInstanceState?.getBoolean(STATE_SHOW_COMPLETED) ?: false
        setupMenu()
        add.setOnClickListener { newEntry() }
        findViewById<View>(R.id.allow).setOnClickListener { askForAccess() }
        if (!store.canRead() && savedInstanceState == null) askForAccess()
        if (savedInstanceState == null) takeRequest(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeRequest(intent)
        reload()
    }

    /**
     * What Thoughts asks when it opens Tempo (24 Dec 2026): a day ("Open calendar"), one entry (a row of its
     * Today card), or the choice of calendars (the card's title).
     */
    private fun takeRequest(intent: Intent?) {
        intent ?: return
        val requestedDay = intent.getStringExtra(EXTRA_DAY)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        requestedDay?.let { day ->
            selected = day
            shownMonth = YearMonth.from(day)
            // Today's month already shows today: only another day opens its list.
            pendingDay = day.takeIf { it != LocalDate.now(zone) }
            toToday = true
            if (tab != Tab.SCHEDULE) list.scrollToPosition(0)
        }
        pendingOpen = intent.getStringExtra(EXTRA_ENTRY)
        pendingCalendars = intent.getBooleanExtra(EXTRA_CALENDARS, false)
        if (intent.getBooleanExtra(EXTRA_NEW_REMINDER, false)) {
            pendingNewReminder = true
            pendingReminderDay = requestedDay ?: LocalDate.now(zone)
        }
        if (intent.getBooleanExtra(EXTRA_REMINDERS, false)) tabs.getTabAt(Tab.REMINDERS.ordinal)?.select()
        intent.removeExtra(EXTRA_REMINDERS)
        intent.removeExtra(EXTRA_DAY)
        intent.removeExtra(EXTRA_ENTRY)
        intent.removeExtra(EXTRA_CALENDARS)
        intent.removeExtra(EXTRA_NEW_REMINDER)
    }

    override fun onStart() {
        super.onStart()
        if (store.canRead()) {
            runCatching { contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer) }
        }
        checkDay()
    }

    private fun checkDay() {
        val today = LocalDate.now(zone)
        if (today != lastDay && selected == lastDay) {
            selected = today
            shownMonth = YearMonth.from(today)
            toToday = true
        }
        lastDay = today
        main.removeCallbacks(newDay)
        val midnight = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        main.postDelayed(newDay, (midnight - System.currentTimeMillis()).coerceAtLeast(1000))
        val app = applicationContext
        executor.execute { ReminderRollover.checkDay(app) }
        syncTriggers()
        reload()
    }

    override fun onStop() {
        main.removeCallbacks(newDay)
        super.onStop()
        runCatching { contentResolver.unregisterContentObserver(observer) }
    }

    override fun onDestroy() {
        daySheet?.close()
        super.onDestroy()
        executor.shutdown()
    }

    private fun askForAccess() =
        askAccess.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_SHOW_COMPLETED, showCompleted)
        outState.putString(STATE_MONTH, shownMonth.toString())
        super.onSaveInstanceState(outState)
    }

    private fun completedAction() =
        if (showCompleted) "Hide completed reminders" else "Show completed reminders"

    private fun setupMenu() {
        toolbar.menu.apply {
            add(Menu.NONE, MENU_PREVIOUS, 0, "Previous month").setIcon(R.drawable.ic_chevron_left)
                .setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
            add(Menu.NONE, MENU_NEXT, 1, "Next month").setIcon(R.drawable.ic_chevron_right)
                .setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
            add(Menu.NONE, MENU_TODAY, 2, "Today").setIcon(R.drawable.ic_today)
                .setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
            add(Menu.NONE, MENU_CALENDARS, 3, "Calendars…")
            add(Menu.NONE, MENU_MONTH_REMINDERS, 3, "Show reminders in Month").apply {
                isCheckable = true
                isChecked = prefs.monthReminders
            }
            add(Menu.NONE, MENU_COMPLETED, 4, completedAction())
            add(Menu.NONE, MENU_CARRY, 5, "Carry over unfinished reminders").apply {
                isCheckable = true
                isChecked = prefs.carryReminders
            }
            add(Menu.NONE, MENU_HIDDEN, 6, "Hidden events")
            add(Menu.NONE, MENU_SYNC, 7, "Sync now")
        }
        toolbar.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                MENU_PREVIOUS -> month.show(month.month.minusMonths(1), smooth = true)
                MENU_NEXT -> month.show(month.month.plusMonths(1), smooth = true)
                MENU_TODAY -> goToday()
                MENU_CALENDARS -> chooseCalendars()
                MENU_COMPLETED -> {
                    showCompleted = !showCompleted
                    menuItem.title = completedAction()
                    reload()
                }
                MENU_MONTH_REMINDERS -> {
                    prefs.monthReminders = !prefs.monthReminders
                    menuItem.isChecked = prefs.monthReminders
                    reload()
                }
                MENU_CARRY -> {
                    prefs.carryReminders = !prefs.carryReminders
                    menuItem.isChecked = prefs.carryReminders
                    checkDay()
                    snack(if (prefs.carryReminders) "Unfinished reminders move to the next day" else "Automatic carryover off")
                }
                MENU_HIDDEN -> showHidden()
                MENU_SYNC -> {
                    val all = calendars
                    executor.execute { store.syncNow(all) }
                    snack("Syncing with Google Calendar…")
                }
            }
            true
        }
    }

    private fun showMonth(month: YearMonth) {
        shownMonth = month
        selected = if (YearMonth.from(LocalDate.now(zone)) == month) LocalDate.now(zone) else month.atDay(1)
    }

    /** The pager goes to [month]: the title follows at once, and more months load before the loaded ones run out. */
    private fun monthShown(month: YearMonth) {
        if (month == shownMonth) return
        showMonth(month)
        if (tab != Tab.MONTH) return
        toolbar.title = monthTitle(month)
        val loaded = loadedMonth
        if (loaded == null || abs(ChronoUnit.MONTHS.between(loaded, month)) >= MONTHS_AROUND - 1) reload()
    }

    private fun monthTitle(month: YearMonth) =
        (if (month.year == LocalDate.now(zone).year) MONTH_ONLY else MONTH_TITLE).format(month)

    private fun openDay(day: LocalDate) {
        if (daySheet != null) return
        month.picked = day
        val sheet = DaySheet(this, day, LocalDate.now(zone), rowsAdapter(), onNew = { newEntry(day = it) }, onClosed = {
            daySheet = null
            month.picked = null
        })
        daySheet = sheet
        fillDay(sheet)
        sheet.show()
    }

    private fun fillDay(sheet: DaySheet) {
        val items = Days.byDay(monthItems, sheet.day, sheet.day, zone).flatMap { it.second }
        sheet.rows.now = System.currentTimeMillis()
        sheet.rows.zone = zone
        sheet.rows.rows = items.map { Row.Entry(it, sheet.day) }.ifEmpty { listOf(Row.Note("Nothing on this day.")) }
    }

    private fun goToday() {
        selected = LocalDate.now(zone)
        shownMonth = YearMonth.from(selected)
        toToday = true
        if (tab != Tab.SCHEDULE) list.scrollToPosition(0)
        reload()
    }

    /** The Schedule's title is the month at the top of the screen, as it scrolls. */
    private fun scheduleTitle() {
        val first = (list.layoutManager as LinearLayoutManager).findFirstVisibleItemPosition()
        val slot = schedule.slots.getOrNull(first) ?: return
        val month = YearMonth.from(Schedule.dayOf(slot))
        toolbar.title = monthTitle(month)
    }

    /** Loads the shown range in the background and shows it; a later load wins over an earlier one. */
    fun reload() {
        val readable = store.canRead()
        access.visibility = if (readable) View.GONE else View.VISIBLE
        add.visibility = if (readable) View.VISIBLE else View.GONE
        val showMonth = tab == Tab.MONTH
        val wasShown = month.visibility == View.VISIBLE
        month.visibility = if (readable && showMonth) View.VISIBLE else View.GONE
        list.visibility = if (showMonth) View.GONE else View.VISIBLE
        // The days are darker than what is around them, as in Google Calendar.
        MaterialColors.getColor(toolbar, if (showMonth) M.attr.colorSurfaceContainer else M.attr.colorSurface).let { color ->
            listOf(root, toolbar, tabs).forEach { it.setBackgroundColor(color) }
        }
        if (showMonth) month.show(shownMonth, smooth = wasShown)
        listOf(MENU_PREVIOUS, MENU_NEXT).forEach { toolbar.menu.findItem(it)?.isVisible = showMonth }
        add.text = if (tab == Tab.REMINDERS) "Reminder" else "New"
        add.contentDescription = add.text
        // Over the month only the plus, so it covers less of the days.
        if (showMonth) add.shrink() else add.extend()
        toolbar.title = when (tab) {
            Tab.MONTH -> monthTitle(shownMonth)
            Tab.SCHEDULE -> toolbar.title
            Tab.REMINDERS -> "Reminders"
        }
        if (!readable) {
            adapter.rows = emptyList()
            empty.visibility = View.GONE
            return
        }
        val load = ++loads
        val includeCompleted = showCompleted
        val tab = tab
        val shownMonth = shownMonth
        val zone = zone
        val firstDay = firstDayOfWeek
        val months = (-MONTHS_AROUND..MONTHS_AROUND).map(shownMonth::plusMonths)
        val today = LocalDate.now(zone)
        val (from, to) = when (tab) {
            Tab.MONTH -> MonthGrid.start(months.first(), firstDay) to MonthGrid.end(months.last(), firstDay)
            Tab.SCHEDULE -> today.minusWeeks(BACK_WEEKS).with(TemporalAdjusters.previousOrSame(firstDayOfWeek)) to
                today.plusDays(SCHEDULE_DAYS)
            Tab.REMINDERS -> today.minusDays(OVERDUE_DAYS) to today.plusDays(AHEAD_DAYS)
        }
        executor.execute {
            // A later load already waits (quick swipes): leave it to that one.
            if (load != loads) return@execute
            val result = runCatching {
                val all = store.calendars()
                val shown = prefs.shownCalendars(all)
                val hidden = HiddenEvents(prefs.hideRules())
                val items = store.items(
                    from.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
                    to.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli(),
                    shown, all,
                ).filter { hidden.isVisible(it, includeCompleted) && it.trigger == null }
                val backlog = if (tab == Tab.REMINDERS) ThoughtsBacklog.load(this) else emptyList()
                val waiting = if (tab != Tab.REMINDERS) emptyList() else store.conditional(all)
                    .filter { it.calendarId in shown && hidden.isVisible(it, includeCompleted) }
                val need = Triggers.missing(this, waiting.filterNot(Item::done)).takeUnless { it == Triggers.Need.BATTERY }
                val deduped = WithPerson.dedupe(items, Calendars.classify(all).associateBy { it.cal.id })
                val inMonth = if (tab != Tab.MONTH) emptyList() else if (prefs.monthReminders) deduped else deduped.filter { it.kind == Kind.EVENT }
                val grids = if (tab == Tab.MONTH) months.associateWith { MonthGrid.of(it, inMonth, zone, firstDay) } else emptyMap()
                Loaded(all, items, deduped, inMonth, grids, backlog, waiting, Triggers.rang(this), need)
            }
            main.post {
                if (load != loads || isFinishing) return@post
                result.onSuccess { show(tab, it, from, to, today, shownMonth) }
                    .onFailure { empty.text = "Could not read the calendars: ${it.message}"; empty.visibility = View.VISIBLE }
            }
        }
    }

    private class Loaded(val all: List<Cal>,
                         /** Every entry, and those to show: without a person's entry the user has a copy of. */
                         val raw: List<Item>, val items: List<Item>,
                         /** What the Month shows of them ([TempoPrefs.monthReminders]). */
                         val inMonth: List<Item>, val grids: Map<YearMonth, MonthGrid>, val backlog: List<BacklogItem>,
                         /** The reminders that wait for something, when they rang, and what Android must still allow. */
                         val waiting: List<Item>, val rang: Map<Long, Long>, val need: Triggers.Need?)

    private fun show(tab: Tab, loaded: Loaded, from: LocalDate, to: LocalDate, today: LocalDate, shownMonth: YearMonth) {
        val items = loaded.items
        val backlog = loaded.backlog
        calendars = loaded.all
        loadedItems = loaded.raw
        adapter.rang = loaded.rang
        adapter.todoSteps = backlog.associate { it.id to it.steps }
        adapter.now = System.currentTimeMillis()
        adapter.zone = zone
        val openEntry = pendingOpen
        pendingOpen?.let { key ->
            pendingOpen = null
            (items + loaded.waiting).firstOrNull { it.key == key }?.let { item -> list.post { open(item) } }
        }
        if (pendingCalendars) {
            pendingCalendars = false
            list.post { chooseCalendars() }
        }
        if (pendingNewReminder) {
            val day = pendingReminderDay ?: selected
            pendingNewReminder = false
            pendingReminderDay = null
            list.post { newEntry(startKind = Kind.REMINDER, day = day) }
        }
        if (tab == Tab.SCHEDULE) {
            showSchedule(items, from, to, today)
            return
        }
        if (tab == Tab.MONTH) {
            loadedMonth = shownMonth
            monthItems = loaded.inMonth
            month.set(loaded.grids, today)
            empty.visibility = View.GONE
            daySheet?.let(::fillDay)
            pendingDay?.let { day -> pendingDay = null; if (openEntry == null) openDay(day) }
            return
        }
        if (list.adapter !== adapter) list.adapter = adapter
        val rows: List<Row>
        val emptyText: String
        when (tab) {
            Tab.MONTH, Tab.SCHEDULE -> return
            Tab.REMINDERS -> {
                val reminders = items.filter { it.kind != Kind.EVENT }
                val overdue = reminders.filter { it.kind == Kind.TODO && Days.lastDay(it, zone).isBefore(today) }
                    .sortedWith(Days.order())
                val upcoming = Days.oncePerRepeat(
                    reminders.filter { it !in overdue && !Days.lastDay(it, zone).isBefore(today) },
                )
                rows = buildList {
                    if (overdue.isNotEmpty()) {
                        add(Row.Header("Overdue to-dos", false))
                        overdue.forEach { add(Row.Entry(it, Days.lastDay(it, zone))) }
                    }
                    val (todos, waiting) = loaded.waiting.partition { it.trigger!!.isBacklog }
                    if (waiting.isNotEmpty()) {
                        add(Row.Header("When it happens", false))
                        if (loaded.need != null) add(Row.Note("Quiora can’t write to you about these yet. Tap to allow the position.", action = true))
                        waiting.forEach { add(Row.Entry(it, Days.firstDay(it, zone))) }
                    }
                    addAll(Days.rows(Days.byDay(upcoming, today, to, zone), today))
                    if (todos.isNotEmpty() || backlog.isNotEmpty()) {
                        add(Row.Header("No date", false))
                        todos.forEach { add(Row.Entry(it, Days.firstDay(it, zone))) }
                        backlog.forEach { add(Row.Backlog(it)) }
                    }
                }
                emptyText = "No reminders. Tap Reminder to add one."
            }
        }
        adapter.rows = rows
        empty.text = emptyText
        empty.visibility = if (rows.none { it is Row.Entry || it is Row.Backlog }) View.VISIBLE else View.GONE
        if (empty.visibility == View.VISIBLE && rows.isNotEmpty()) {
            // A note row above it: keep the empty text below the note.
            empty.translationY = 72 * resources.displayMetrics.density
        } else empty.translationY = 0f
    }

    private fun showSchedule(items: List<Item>, from: LocalDate, to: LocalDate, today: LocalDate) {
        val now = System.currentTimeMillis()
        schedule.now = now
        schedule.today = today
        schedule.zone = zone
        schedule.slots = Schedule.slots(items.filter { it.kind == Kind.EVENT }, from, to, today, now, zone, firstDayOfWeek)
        empty.visibility = View.GONE
        if (list.adapter !== schedule) list.adapter = schedule
        if (toToday) {
            toToday = false
            (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(Schedule.todayIndex(schedule.slots, today), 0)
        }
        list.post { if (tab == Tab.SCHEDULE) scheduleTitle() }
    }

    private fun newEntry(
        startKind: Kind = if (tab == Tab.REMINDERS) Kind.REMINDER else Kind.EVENT,
        day: LocalDate = if (tab == Tab.MONTH) selected else LocalDate.now(zone),
    ) {
        val calendars = calendars
        if (!store.canWrite()) { askForAccess(); return }
        EditSheet(this, store, prefs, calendars, existing = null, day = day,
            startKind = startKind,
            background = ::background, ask = ::askOne, onSaved = ::saved).show()
    }

    /** A Backlog to-do: its subgoals here, the rest in Thoughts. */
    private fun openBacklog(item: BacklogItem) = TodoSheet(this, item,
        onSteps = { steps -> keepSteps { ThoughtsBacklog.setSteps(this, item.id, steps) } },
        onOpenThoughts = { openThoughts(showNotes = true) }).show()

    private fun setSteps(item: Item, steps: List<Step>) {
        val todo = item.todoId
        if (todo == null && !store.canWrite()) { askForAccess(); return }
        keepSteps { if (todo != null) ThoughtsBacklog.setSteps(this, todo, steps) else store.setSteps(item, steps) }
    }

    private fun keepSteps(write: () -> Unit) = background(write) { error ->
        // A sheet may cover the page: a toast shows above it.
        if (error != null) android.widget.Toast.makeText(this, "Subgoals not saved: ${error.message}", android.widget.Toast.LENGTH_LONG).show()
        reload()
    }

    private fun open(item: Item) {
        val todo = item.todoId ?: return open(item, item.steps.takeIf { item.kind == Kind.REMINDER })
        var steps: List<Step>? = null
        background({ steps = ThoughtsBacklog.load(this).firstOrNull { it.id == todo }?.steps }) { open(item, steps) }
    }

    private fun open(item: Item, steps: List<Step>?) {
        val calRows = Calendars.classify(calendars)
        val calRow = calRows.firstOrNull { it.cal.id == item.calendarId }
        val person = calRow?.takeIf { it.section == CalendarSection.PEOPLE }?.let(WithPerson::fromRow)
        val copyKind = if (item.kind == Kind.TODO) Kind.EVENT else item.kind
        val preferredId = if (copyKind == Kind.REMINDER) prefs.lastReminderCalendar else prefs.lastEventCalendar
        val remindersId = store.remindersCalendar(calendars)?.id
        val targetCal = Calendars.defaultTarget(calendars, copyKind, preferredId, remindersId)
        val targetRow = targetCal?.let { t -> calRows.firstOrNull { it.cal.id == t.id } }
        val mineIds = calRows.filter { it.section == CalendarSection.MINE }.map { it.cal.id }.toSet()
        val myCopy = person?.let { WithPerson.findCopy(item, it, loadedItems, mineIds) }

        EntrySheet(
            activity = this,
            item = item,
            calendarRow = calRow,
            targetRow = targetRow,
            person = person,
            myCopy = myCopy,
            zone = zone,
            steps = steps,
            onSteps = ::setSteps,
            onEdit = ::edit,
            onDelete = ::delete,
            onDone = ::setDone,
            onReschedule = ::reschedule,
            onAddToMine = ::addToMyCalendar,
            onOpenCopy = ::open,
            onOpenThoughts = { openThoughts() },
            onOpenGoogle = ::openInGoogle,
        ).show()
    }

    private fun addToMyCalendar(item: Item, target: Cal, person: WithPerson?) {
        if (!store.canWrite()) { askForAccess(); return }
        val copyKind = if (item.kind == Kind.TODO) Kind.EVENT else item.kind
        val itemZone = if (item.allDay) ZoneOffset.UTC else zone
        val start = CalendarStore.zoned(item.begin, itemZone)
        val end = when {
            copyKind == Kind.REMINDER -> start
            item.allDay -> {
                val rawEnd = CalendarStore.zoned(item.end, ZoneOffset.UTC)
                if (rawEnd.isAfter(start)) rawEnd else start.plusDays(1)
            }
            item.end > item.begin -> CalendarStore.zoned(item.end, zone)
            else -> start
        }
        val marker = if (copyKind == Kind.REMINDER && !Kinds.isRemindersCalendar(target.name)) Kinds.TEMPO_REMINDER else null
        val description = listOfNotNull(
            marker,
            WithPerson.with(item.note, person ?: item.withPerson).ifBlank { null },
            Steps.with("", item.steps.map { it.copy(done = false) }).ifEmpty { null },
        ).joinToString("\n\n")
        val draft = Draft(
            kind = copyKind,
            title = item.shownTitle,
            calendarId = target.id,
            allDay = copyKind == Kind.EVENT && item.allDay,
            start = start,
            end = end,
            repeat = Repeat.NEVER,
            alertMinutes = if (copyKind == Kind.REMINDER) 0 else 10,
            location = if (copyKind == Kind.EVENT) item.location else "",
            description = description,
        )
        var insertedId = -1L
        background({ insertedId = store.insert(draft) }) { error ->
            if (error != null) { snack("Not added: ${error.message}"); return@background }
            reload()
            val targetName = Calendars.classify(calendars).firstOrNull { it.cal.id == target.id }?.title ?: target.name
            val message = if (person != null) "Added to $targetName · ${person.label}" else "Added to $targetName"
            bar(message)
                .setAction("Undo") {
                    if (insertedId > 0) background({ store.delete(insertedId) }) { reload() }
                }
                .show()
        }
    }

    private fun reschedule(item: Item) {
        if (!store.canWrite()) { askForAccess(); return }
        val today = LocalDate.now(zone)
        val day = Days.firstDay(item, zone)
        val next = maxOf(day.plusDays(1), today)
        val labels = buildList {
            add(Days.heading(next, today))
            add("Choose date…")
            if (!item.allDay) add("Choose date and time…")
            add("Open in Google Calendar")
        }
        MaterialAlertDialogBuilder(this).setTitle("Reschedule · " + item.shownTitle)
            .setItems(labels.toTypedArray()) { _, index ->
                when {
                    index == 0 -> moveReminder(item, next)
                    index == labels.lastIndex -> openInGoogle(item)
                    else -> pickReminderDate(item, maxOf(today, day), index == 2)
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun pickReminderDate(item: Item, initial: LocalDate, changeTime: Boolean) {
        val picker = MaterialDatePicker.Builder.datePicker().setTitleText("Reschedule")
            .setSelection(CalendarStore.utcMidnight(initial))
            .setCalendarConstraints(CalendarConstraints.Builder().setValidator(
                DateValidatorPointForward.from(CalendarStore.utcMidnight(LocalDate.now(zone)))).build())
            .build()
        picker.addOnPositiveButtonClickListener { millis ->
            val day = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
            if (changeTime) {
                val at = CalendarStore.zoned(item.begin, zone)
                val clock = MaterialTimePicker.Builder().setTimeFormat(TimeFormat.CLOCK_24H)
                    .setHour(at.hour).setMinute(at.minute).setTitleText("Reminder time").build()
                clock.addOnPositiveButtonClickListener { moveReminder(item, day, LocalTime.of(clock.hour, clock.minute)) }
                clock.show(supportFragmentManager, "reschedule-time")
            } else moveReminder(item, day)
        }
        picker.show(supportFragmentManager, "reschedule-date")
    }

    private fun moveReminder(item: Item, day: LocalDate, time: LocalTime? = null) {
        val moved = ReminderDates.move(item, day, zone, time)
        if (moved.begin == item.begin) return
        background({ store.reschedule(item, moved) }) { error ->
            reload()
            if (error != null) { snack("Not moved: ${error.message}"); return@background }
            val at = if (item.allDay) "" else " · " + Days.time(moved.begin, zone)
            bar("Moved to " + Days.date(day, LocalDate.now(zone)) + at).setAction("Undo") {
                    background({ store.reschedule(moved, item) }) { failure ->
                        if (failure != null) snack("Couldn’t undo: ${failure.message}")
                        reload()
                    }
                }.show()
        }
    }

    private fun edit(item: Item) {
        if (!store.canWrite()) { askForAccess(); return }
        EditSheet(this, store, prefs, calendars, existing = item, day = Days.firstDay(item, zone), startKind = item.kind,
            background = ::background, ask = ::askOne, onSaved = ::saved).show()
    }

    private fun saved(text: String, waits: Boolean) {
        snack(text)
        reload()
        syncTriggers()
        if (waits) allowTriggers()
    }

    private fun syncTriggers() {
        val app = applicationContext
        thread(name = "Tempo when") { Triggers.sync(app) }
    }

    private fun askOne(permission: String, then: (Boolean) -> Unit) = ask(listOf(permission), then)

    private fun ask(permissions: List<String>, then: (Boolean) -> Unit) {
        if (permissions.all { Triggers.granted(this, it) }) { then(true); return }
        asked = then
        askFor.launch(permissions.toTypedArray())
    }

    /** Asks, one after the other, for what the reminders that wait for something still need to ring with Tempo closed. */
    private fun allowTriggers() {
        val app = applicationContext
        var need: Triggers.Need? = null
        background({ need = Triggers.missing(app) }) { _ ->
            when (need) {
                null -> { syncTriggers(); reload() }
                Triggers.Need.LOCATE -> explain("Your position", "To notice when you arrive or leave, so that Quiora writes to you, Tempo needs your precise position. " +
                    "Android asks for it twice: now choose “While using the app”, then “Allow all the time”.") {
                    askNext(listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), "use your precise position")
                }
                Triggers.Need.LOCATE_ALWAYS -> explain("Also when Tempo is closed", "Choose “Allow all the time” on the next screen. " +
                    "Otherwise the reminder only works while Tempo is open.") {
                    askNext(listOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), "use your position all the time")
                }
                Triggers.Need.BLUETOOTH -> askNext(listOf("android.permission.BLUETOOTH_CONNECT"), "see nearby devices")
                Triggers.Need.BATTERY -> {
                    Triggers.batteryAsked(app)
                    explain("On time", "Let Tempo run in the background, or the phone may stop it and the reminder comes late.") {
                        runCatching {
                            startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                android.net.Uri.parse("package:$packageName")))
                        }
                    }
                    syncTriggers()
                    reload()
                }
            }
        }
    }

    private fun explain(title: String, text: String, next: () -> Unit) {
        MaterialAlertDialogBuilder(this).setTitle(title).setMessage(text).setNegativeButton("Not now", null)
            .setPositiveButton("Continue") { _, _ -> next() }.show()
    }

    private fun askNext(permissions: List<String>, what: String) = ask(permissions) { given ->
        if (given) allowTriggers() else {
            reload()
            MaterialAlertDialogBuilder(this).setMessage("The reminder is saved, but Quiora can’t write to you about it until Tempo may $what.")
                .setNegativeButton("Not now", null)
                .setPositiveButton("Open settings") { _, _ ->
                    runCatching {
                        startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName")))
                    }
                }.show()
        }
    }

    private fun delete(item: Item) {
        if (item.repeating) {
            val date = Days.date(Days.firstDay(item, zone), LocalDate.now(zone))
            MaterialAlertDialogBuilder(this).setTitle("Delete “${item.shownTitle}”")
                .setItems(arrayOf("Only on $date", "Every time")) { _, which ->
                    background({ if (which == 0) store.cancelOne(item) else store.delete(item.eventId) }) { error ->
                        if (error != null) snack("Not deleted: ${error.message}") else { snack("Deleted"); reload() }
                    }
                }.setNegativeButton("Cancel", null).show()
            return
        }
        MaterialAlertDialogBuilder(this).setTitle("Delete “${item.shownTitle}”?")
            .setMessage("It goes from ${item.calendarName} in Google Calendar too. Hide keeps the event in your calendar.")
            .setPositiveButton("Delete") { _, _ ->
                background({ store.delete(item.eventId) }) { error ->
                    if (error != null) snack("Not deleted: ${error.message}") else { snack("Deleted"); reload() }
                }
            }.setNegativeButton("Cancel", null).show()
    }

    /** Done (or Not done) for this time of a reminder, written in the entry ([CalendarStore.setDone]), with Undo. */
    private fun setDone(item: Item, done: Boolean) {
        if (!item.writable) { snack("${item.calendarName} cannot be changed from the phone."); return }
        if (!store.canWrite()) { askForAccess(); return }
        background({ store.setDone(item, done); if (item.trigger != null) Triggers.again(applicationContext, item.eventId) }) { error ->
            if (error != null) { snack("Not changed: ${error.message}"); return@background }
            reload()
            if (item.trigger != null) syncTriggers()
            if (!done) return@background
            bar("Done: ${item.shownTitle}")
                .setAction("Undo") {
                    background({ store.setDone(item, false) }) { reload(); if (item.trigger != null) syncTriggers() }
                }
                .show()
        }
    }

    private fun chooseHide(item: Item) {
        HideDialogs(this, prefs, store, executor, ::reload).choose(item)
    }

    private fun showHidden() {
        HideDialogs(this, prefs, store, executor, ::reload).manage(calendars)
    }

    private fun chooseCalendars() {
        val all = calendars
        if (all.isEmpty()) { snack("No calendars on this phone yet."); return }
        CalendarsSheet(this, all, prefs, ::reload).show()
    }

    private fun openThoughts(showNotes: Boolean = false) {
        val intent = packageManager.getLaunchIntentForPackage(THOUGHTS) ?: run { snack("Thoughts is not on this phone."); return }
        if (showNotes) intent.putExtra("showNotes", true)
        startActivity(intent)
    }

    private fun openInGoogle(item: Item) {
        val intent = Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, item.eventId))
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, item.begin)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, item.end)
        runCatching { startActivity(intent) }.onFailure { snack("No calendar app can open it.") }
    }

    private fun background(work: () -> Unit, done: (Throwable?) -> Unit) {
        executor.execute {
            val error = runCatching(work).exceptionOrNull()
            main.post { if (!isFinishing) done(error) }
        }
    }

    private fun snack(text: String) = bar(text, Snackbar.LENGTH_SHORT).show()

    /** A message above the New button, or on the day's list while that covers it. */
    private fun bar(text: String, duration: Int = Snackbar.LENGTH_LONG): Snackbar =
        daySheet?.let { Snackbar.make(it.root, text, duration) } ?: Snackbar.make(list, text, duration).setAnchorView(add)

    companion object {
        private const val MENU_PREVIOUS = 1
        private const val MENU_NEXT = 2
        private const val MENU_TODAY = 3
        private const val MENU_CALENDARS = 4
        private const val MENU_HIDDEN = 5
        private const val MENU_SYNC = 6
        private const val MENU_COMPLETED = 7
        private const val MENU_CARRY = 8
        private const val MENU_MONTH_REMINDERS = 9
        private const val STATE_SHOW_COMPLETED = "show_completed"
        private const val STATE_MONTH = "month"
        /** Months loaded on each side of the shown one, so a swipe finds its entries already there. */
        private const val MONTHS_AROUND = 3L
        private const val AHEAD_DAYS = 120L
        private const val SCHEDULE_DAYS = 240L
        private const val BACK_WEEKS = 8L
        private const val OVERDUE_DAYS = 30L
        private const val THOUGHTS = "org.tbend.thoughts"
        /** Extras Thoughts sends: the day ("2026-12-24"), an entry ("eventId:begin"), or to choose calendars. */
        const val EXTRA_DAY = "org.tbend.tempo.extra.DAY"
        const val EXTRA_ENTRY = "org.tbend.tempo.extra.ENTRY"
        const val EXTRA_CALENDARS = "org.tbend.tempo.extra.CALENDARS"
        /** Go to the Reminders tab ([Triggers]' notification). */
        const val EXTRA_REMINDERS = "org.tbend.tempo.extra.REMINDERS"
        const val EXTRA_NEW_REMINDER = "org.tbend.tempo.extra.NEW_REMINDER"
        private val MONTH_TITLE = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)
        private val MONTH_ONLY = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH)
    }
}
