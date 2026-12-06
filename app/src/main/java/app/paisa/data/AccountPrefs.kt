package app.paisa.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** Rows the user deleted, how each account is treated, and accounts added before their first SMS. */
private const val DELETED = "deleted_rows"
private const val ACCOUNT_MODES = "account_modes"
private const val MANUAL = "manual_accounts"
private const val BUDGETS_SET = PlanStore.BUDGETS

/** How an account seen in SMS is treated. */
enum class AccountMode {
    /** Shown and counted everywhere (the default). */
    COUNT,
    /** Shown on the Wealth tab but left out of net worth. */
    SKIP,
    /** Hidden with all its transactions, as if its SMS never came. */
    REMOVE,
}

/** An account typed in before any SMS from it arrived. Once one does, the SMS takes over. */
data class ManualAccount(val id: String, val bank: String, val last4: String, val isCard: Boolean, val balancePaise: Long?, val asOf: LocalDate)

private fun PlanStore.strings(key: String): Set<String> = runCatching {
    val a = JSONArray(setting(key) ?: "[]"); (0 until a.length()).map { a.getString(it) }.toSet()
}.getOrDefault(emptySet())

fun PlanStore.deletedRows(): Set<String> = strings(DELETED)

fun PlanStore.setDeleted(key: String, deleted: Boolean) {
    val now = if (deleted) deletedRows() + key else deletedRows() - key
    setSetting(DELETED, JSONArray(now.toList()).toString())
}

fun PlanStore.restoreDeleted() = clearSetting(DELETED)

fun PlanStore.accountModes(): Map<String, AccountMode> = runCatching {
    val o = JSONObject(setting(ACCOUNT_MODES) ?: "{}")
    o.keys().asSequence().associateWith { AccountMode.valueOf(o.getString(it)) }
}.getOrDefault(emptyMap())

fun PlanStore.setAccountMode(accountKey: String, mode: AccountMode) {
    val o = JSONObject(setting(ACCOUNT_MODES) ?: "{}")
    if (mode == AccountMode.COUNT) o.remove(accountKey) else o.put(accountKey, mode.name)
    setSetting(ACCOUNT_MODES, o.toString())
}

fun PlanStore.manualAccounts(): List<ManualAccount> = runCatching {
    val a = JSONArray(setting(MANUAL) ?: "[]")
    (0 until a.length()).map { i ->
        a.getJSONObject(i).let {
            ManualAccount(
                it.getString("id"), it.getString("bank"), it.getString("last4"), it.getBoolean("card"),
                if (it.has("paise")) it.getLong("paise") else null, LocalDate.parse(it.getString("asOf")),
            )
        }
    }
}.getOrDefault(emptyList())

fun PlanStore.setManualAccounts(list: List<ManualAccount>) = setSetting(MANUAL, JSONArray().apply {
    list.forEach { m ->
        put(JSONObject().put("id", m.id).put("bank", m.bank).put("last4", m.last4).put("card", m.isCard).put("asOf", m.asOf.toString())
            .apply { m.balancePaise?.let { put("paise", it) } })
    }
}.toString())

/** False until the user saves budgets once: until then the app shows starter budgets. */
fun PlanStore.budgetsSet(): Boolean = setting(BUDGETS_SET) != null
