package app.paisa.data

import app.paisa.budget.Asset
import app.paisa.budget.AssetKind
import app.paisa.budget.Insights
import app.paisa.budget.Loan
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** Policies, assets, loans and the budget signal setting, typed in the app and kept only on this phone. */
private const val POLICIES = "policies"
private const val ASSETS = "assets"
private const val LOANS = "loans"
private const val SENS = "budget_sensitivity"

private fun <T> PlanStore.readList(key: String, parse: (JSONObject) -> T): List<T> = runCatching {
    val a = JSONArray(setting(key) ?: "[]")
    (0 until a.length()).mapNotNull { i -> runCatching { parse(a.getJSONObject(i)) }.getOrNull() }
}.getOrDefault(emptyList())

private fun <T> PlanStore.writeList(key: String, list: List<T>, toJson: (T) -> JSONObject) =
    setSetting(key, JSONArray().apply { list.forEach { put(toJson(it)) } }.toString())

fun PlanStore.policies(): List<Insights.Policy> =
    readList(POLICIES) { Insights.Policy(it.getString("name"), it.getLong("paise"), it.getInt("due")) }

fun PlanStore.setPolicies(list: List<Insights.Policy>) =
    writeList(POLICIES, list) { JSONObject().put("name", it.name).put("paise", it.premiumPaise).put("due", it.dueMonth) }

fun PlanStore.assets(): List<Asset> = readList(ASSETS) {
    Asset(
        it.getString("id"), AssetKind.valueOf(it.getString("kind")), it.getString("name"), it.getLong("paise"),
        LocalDate.parse(it.getString("asOf")), it.optLong("monthly"), it.optDouble("growth", 0.0),
        it.optString("loan").ifEmpty { null },
    )
}

fun PlanStore.setAssets(list: List<Asset>) = writeList(ASSETS, list) {
    JSONObject().put("id", it.id).put("kind", it.kind.name).put("name", it.name).put("paise", it.valuePaise)
        .put("asOf", it.asOf.toString()).put("monthly", it.monthlyPaise).put("growth", it.growthPct).put("loan", it.loanId ?: "")
}

fun PlanStore.loans(): List<Loan> = readList(LOANS) {
    Loan(it.getString("id"), it.getString("name"), it.getLong("paise"), it.getLong("emi"), it.getDouble("rate"), LocalDate.parse(it.getString("asOf")))
}

fun PlanStore.setLoans(list: List<Loan>) = writeList(LOANS, list) {
    JSONObject().put("id", it.id).put("name", it.name).put("paise", it.outstandingPaise).put("emi", it.emiPaise)
        .put("rate", it.ratePct).put("asOf", it.asOf.toString())
}

fun PlanStore.sensitivity(): Insights.Sensitivity =
    runCatching { Insights.Sensitivity.valueOf(setting(SENS)!!) }.getOrDefault(Insights.Sensitivity.NORMAL)

fun PlanStore.setSensitivity(s: Insights.Sensitivity) = setSetting(SENS, s.name)

private const val SALARY_EARLY = "salary_early"

/** Salary landing in the last 7 days of a month counts as the next month's money in. On unless turned off. */
fun PlanStore.salaryEarly(): Boolean = setting(SALARY_EARLY) != "0"

fun PlanStore.setSalaryEarly(on: Boolean) = setSetting(SALARY_EARLY, if (on) "1" else "0")
