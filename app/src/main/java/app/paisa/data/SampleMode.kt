package app.paisa.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.paisa.sample.SampleData
import app.paisa.sms.SmsStore
import java.time.LocalDate

/**
 * "Try sample data": shows made-up data from a separate database so the app can be demoed or explored
 * before granting SMS access. The real database is never read or written while it is on, except that
 * new bank SMS keep arriving into it in the background. Sync is off while it is on.
 */
object SampleMode {

    private const val PREFS = "paisa_mode"
    private const val KEY = "sample_on"

    /** Compose-visible flag, so the banner and screens switch at once. */
    var active by mutableStateOf(false)
        private set

    @Volatile private var loaded = false
    @Volatile private var on = false

    fun isOn(context: Context): Boolean {
        if (!loaded) load(context)
        return on
    }

    fun load(context: Context) {
        on = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)
        loaded = true
        active = on
    }

    /** Builds a fresh sample database (dates up to today) and switches the app to it. */
    fun enter(context: Context, today: LocalDate = LocalDate.now()) {
        PaisaDb.dropSample(context)
        val db = PaisaDb.sample(context)
        val sample = SampleData.build(today)
        val sms = SmsStore.of(db)
        sample.sms.forEach { sms.insert(it.sender, it.body, it.receivedAt) }
        val plan = PlanStore.of(db)
        sample.notes.forEach { (k, n) -> plan.setNote(k, n) }
        sample.splits.forEach { (k, s) -> plan.setSplit(k, s) }
        sample.settlements.forEach { (k, s) -> plan.setSettlement(k, s) }
        sample.passLinks.forEach { plan.addPassLink(it) }
        plan.setSetting(PlanStore.OWNER, sample.owner)
        plan.setSetting(PlanStore.SETUP_DONE, "1")
        set(context, true)
    }

    /** Back to the user's own data; the sample database is deleted. */
    fun exit(context: Context) {
        set(context, false)
        PaisaDb.dropSample(context)
    }

    /** Unit tests only. */
    internal fun resetForTests() { loaded = false; on = false; active = false }

    private fun set(context: Context, value: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, value).apply()
        on = value
        loaded = true
        active = value
    }
}
