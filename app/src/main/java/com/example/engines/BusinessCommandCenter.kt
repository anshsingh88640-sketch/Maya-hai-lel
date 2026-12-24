package com.example.engines

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class ClientLeadStatus(val label: String) {
    RESEARCHING("Lead"),
    PROPOSAL_DRAFT("Proposal Draft"),
    ACTIVE("Active Project"),
    INVOICED("Invoiced"),
    PAID("Paid")
}

data class FreelanceClientLead(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val niche: String,
    val status: ClientLeadStatus = ClientLeadStatus.RESEARCHING,
    val quotedAmountInr: Double = 0.0,
    val paidAmountInr: Double = 0.0,
    val followUpNote: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
)

data class DigitalProductItem(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val format: String, // E-Book / Template / Checklist / Course
    val targetProblem: String,
    val plannedPriceInr: Double = 0.0,
    val actualSalesInr: Double = 0.0,
    val stage: String = "Market Research"
)

data class BusinessOpportunityItem(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val customerProblem: String,
    val businessModel: String,
    val estimatedCostInr: Double,
    val estimatedMonthlyRevInr: Double,
    val riskNote: String,
    val validationPlan: String
) {
    val estimatedRoiPct: Double
        get() = BusinessCommandCenter.computeEstimatedRoiPct(estimatedCostInr, estimatedMonthlyRevInr)
}

data class AffiliateResearchItem(
    val id: String = UUID.randomUUID().toString(),
    val productName: String,
    val programTerms: String,
    val commissionPct: Double,
    val honestReviewNotes: String,
    val actualEarningsInr: Double = 0.0
)

data class MoneyLedgerSnapshot(
    val actualRevenueInr: Double,
    val estimatedPipelineInr: Double,
    val pendingPaymentsInr: Double,
    val recordedExpensesInr: Double,
    val actualNetInr: Double,
    val honestyNote: String = "Estimated earnings are kept strictly separate from actual recorded revenue. No profits are guaranteed."
)

/**
 * Maya Business Command Center covering 5 independent departments:
 * A) Freelancing CRM, B) Digital Products, C) Business Opportunities,
 * D) Affiliate Research, E) Money Command Center (strictly actual vs estimated).
 */
class BusinessCommandCenter(context: Context) {
    companion object {
        private const val PREFS_NAME = "maya_business_center_store"
        private const val KEY_CLIENTS = "clients_json"
        private const val KEY_PRODUCTS = "products_json"
        private const val KEY_OPPS = "opps_json"
        private const val KEY_AFFILIATES = "affiliates_json"

        fun computeEstimatedRoiPct(cost: Double, estimatedRevenue: Double): Double {
            if (cost <= 0.0) return 0.0
            return ((estimatedRevenue - cost) / cost) * 100.0
        }
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _clients = MutableStateFlow<List<FreelanceClientLead>>(emptyList())
    val clients: StateFlow<List<FreelanceClientLead>> = _clients.asStateFlow()

    private val _products = MutableStateFlow<List<DigitalProductItem>>(emptyList())
    val products: StateFlow<List<DigitalProductItem>> = _products.asStateFlow()

    private val _opportunities = MutableStateFlow<List<BusinessOpportunityItem>>(emptyList())
    val opportunities: StateFlow<List<BusinessOpportunityItem>> = _opportunities.asStateFlow()

    private val _affiliates = MutableStateFlow<List<AffiliateResearchItem>>(emptyList())
    val affiliates: StateFlow<List<AffiliateResearchItem>> = _affiliates.asStateFlow()

    init {
        loadAll()
    }

    fun addClientLead(name: String, niche: String, quotedAmountInr: Double, followUpNote: String = "") {
        val clean = name.trim()
        if (clean.isBlank()) return
        _clients.value = listOf(
            FreelanceClientLead(
                name = clean,
                niche = niche.trim().ifBlank { "General" },
                quotedAmountInr = quotedAmountInr.coerceAtLeast(0.0),
                followUpNote = followUpNote.trim()
            )
        ) + _clients.value
        persistClients()
    }

    fun markClientPaid(id: String) {
        _clients.value = _clients.value.map { c ->
            if (c.id == id) c.copy(status = ClientLeadStatus.PAID, paidAmountInr = c.quotedAmountInr) else c
        }
        persistClients()
    }

    fun advanceClientStatus(id: String) {
        val statuses = ClientLeadStatus.entries
        _clients.value = _clients.value.map { c ->
            if (c.id != id) c
            else {
                val next = statuses[(c.status.ordinal + 1).coerceAtMost(statuses.lastIndex)]
                c.copy(
                    status = next,
                    paidAmountInr = if (next == ClientLeadStatus.PAID) c.quotedAmountInr else c.paidAmountInr
                )
            }
        }
        persistClients()
    }

    fun deleteClient(id: String) {
        _clients.value = _clients.value.filterNot { it.id == id }
        persistClients()
    }

    fun addDigitalProduct(title: String, format: String, problem: String, priceInr: Double) {
        val clean = title.trim()
        if (clean.isBlank()) return
        _products.value = listOf(
            DigitalProductItem(
                title = clean,
                format = format.trim().ifBlank { "Template" },
                targetProblem = problem.trim(),
                plannedPriceInr = priceInr.coerceAtLeast(0.0)
            )
        ) + _products.value
        persistProducts()
    }

    fun recordProductSale(id: String, amountInr: Double) {
        if (amountInr <= 0.0) return
        _products.value = _products.value.map { p ->
            if (p.id == id) p.copy(actualSalesInr = p.actualSalesInr + amountInr) else p
        }
        persistProducts()
    }

    fun deleteProduct(id: String) {
        _products.value = _products.value.filterNot { it.id == id }
        persistProducts()
    }

    fun addOpportunity(
        title: String,
        problem: String,
        model: String,
        costInr: Double,
        estimatedRevInr: Double,
        riskNote: String,
        validationPlan: String
    ) {
        val clean = title.trim()
        if (clean.isBlank()) return
        _opportunities.value = listOf(
            BusinessOpportunityItem(
                title = clean,
                customerProblem = problem.trim(),
                businessModel = model.trim().ifBlank { "Service / Digital" },
                estimatedCostInr = costInr.coerceAtLeast(0.0),
                estimatedMonthlyRevInr = estimatedRevInr.coerceAtLeast(0.0),
                riskNote = riskNote.trim().ifBlank { "Unvalidated demand — test before spending." },
                validationPlan = validationPlan.trim().ifBlank { "Interview 5 potential buyers first." }
            )
        ) + _opportunities.value
        persistOpportunities()
    }

    fun deleteOpportunity(id: String) {
        _opportunities.value = _opportunities.value.filterNot { it.id == id }
        persistOpportunities()
    }

    fun addAffiliate(productName: String, terms: String, commissionPct: Double, notes: String) {
        val clean = productName.trim()
        if (clean.isBlank()) return
        _affiliates.value = listOf(
            AffiliateResearchItem(
                productName = clean,
                programTerms = terms.trim().ifBlank { "Verify cookie duration & payout minimum." },
                commissionPct = commissionPct.coerceIn(0.0, 100.0),
                honestReviewNotes = notes.trim()
            )
        ) + _affiliates.value
        persistAffiliates()
    }

    fun deleteAffiliate(id: String) {
        _affiliates.value = _affiliates.value.filterNot { it.id == id }
        persistAffiliates()
    }

    fun buildMoneyLedger(recordedExpensesInr: Double): MoneyLedgerSnapshot {
        val actualFreelance = _clients.value.sumOf { it.paidAmountInr }
        val actualDigital = _products.value.sumOf { it.actualSalesInr }
        val actualAffiliate = _affiliates.value.sumOf { it.actualEarningsInr }
        val actualRevenue = actualFreelance + actualDigital + actualAffiliate

        val pendingPayments = _clients.value
            .filter { it.status == ClientLeadStatus.INVOICED || it.status == ClientLeadStatus.ACTIVE }
            .sumOf { (it.quotedAmountInr - it.paidAmountInr).coerceAtLeast(0.0) }

        val estimatedPipeline =
            _clients.value.filter { it.status == ClientLeadStatus.RESEARCHING || it.status == ClientLeadStatus.PROPOSAL_DRAFT }
                .sumOf { it.quotedAmountInr } +
                _opportunities.value.sumOf { it.estimatedMonthlyRevInr }

        return MoneyLedgerSnapshot(
            actualRevenueInr = actualRevenue,
            estimatedPipelineInr = estimatedPipeline,
            pendingPaymentsInr = pendingPayments,
            recordedExpensesInr = recordedExpensesInr.coerceAtLeast(0.0),
            actualNetInr = actualRevenue - recordedExpensesInr.coerceAtLeast(0.0)
        )
    }

    private fun loadAll() {
        _clients.value = parseArray(KEY_CLIENTS) { o ->
            FreelanceClientLead(
                id = o.optString("id", UUID.randomUUID().toString()),
                name = o.optString("name"),
                niche = o.optString("niche", "General"),
                status = runCatching { ClientLeadStatus.valueOf(o.optString("status")) }.getOrDefault(ClientLeadStatus.RESEARCHING),
                quotedAmountInr = o.optDouble("quotedAmountInr", 0.0),
                paidAmountInr = o.optDouble("paidAmountInr", 0.0),
                followUpNote = o.optString("followUpNote"),
                createdAtMs = o.optLong("createdAtMs", System.currentTimeMillis())
            )
        }
        _products.value = parseArray(KEY_PRODUCTS) { o ->
            DigitalProductItem(
                id = o.optString("id", UUID.randomUUID().toString()),
                title = o.optString("title"),
                format = o.optString("format", "Template"),
                targetProblem = o.optString("targetProblem"),
                plannedPriceInr = o.optDouble("plannedPriceInr", 0.0),
                actualSalesInr = o.optDouble("actualSalesInr", 0.0),
                stage = o.optString("stage", "Market Research")
            )
        }
        _opportunities.value = parseArray(KEY_OPPS) { o ->
            BusinessOpportunityItem(
                id = o.optString("id", UUID.randomUUID().toString()),
                title = o.optString("title"),
                customerProblem = o.optString("customerProblem"),
                businessModel = o.optString("businessModel"),
                estimatedCostInr = o.optDouble("estimatedCostInr", 0.0),
                estimatedMonthlyRevInr = o.optDouble("estimatedMonthlyRevInr", 0.0),
                riskNote = o.optString("riskNote"),
                validationPlan = o.optString("validationPlan")
            )
        }
        _affiliates.value = parseArray(KEY_AFFILIATES) { o ->
            AffiliateResearchItem(
                id = o.optString("id", UUID.randomUUID().toString()),
                productName = o.optString("productName"),
                programTerms = o.optString("programTerms"),
                commissionPct = o.optDouble("commissionPct", 0.0),
                honestReviewNotes = o.optString("honestReviewNotes"),
                actualEarningsInr = o.optDouble("actualEarningsInr", 0.0)
            )
        }
    }

    private fun <T> parseArray(key: String, mapper: (JSONObject) -> T): List<T> =
        runCatching {
            val arr = JSONArray(prefs.getString(key, "[]").orEmpty())
            buildList { for (i in 0 until arr.length()) add(mapper(arr.getJSONObject(i))) }
        }.getOrDefault(emptyList())

    private fun persistClients() {
        val arr = JSONArray()
        _clients.value.forEach {
            arr.put(JSONObject().apply {
                put("id", it.id); put("name", it.name); put("niche", it.niche)
                put("status", it.status.name); put("quotedAmountInr", it.quotedAmountInr)
                put("paidAmountInr", it.paidAmountInr); put("followUpNote", it.followUpNote)
                put("createdAtMs", it.createdAtMs)
            })
        }
        prefs.edit().putString(KEY_CLIENTS, arr.toString()).apply()
    }

    private fun persistProducts() {
        val arr = JSONArray()
        _products.value.forEach {
            arr.put(JSONObject().apply {
                put("id", it.id); put("title", it.title); put("format", it.format)
                put("targetProblem", it.targetProblem); put("plannedPriceInr", it.plannedPriceInr)
                put("actualSalesInr", it.actualSalesInr); put("stage", it.stage)
            })
        }
        prefs.edit().putString(KEY_PRODUCTS, arr.toString()).apply()
    }

    private fun persistOpportunities() {
        val arr = JSONArray()
        _opportunities.value.forEach {
            arr.put(JSONObject().apply {
                put("id", it.id); put("title", it.title); put("customerProblem", it.customerProblem)
                put("businessModel", it.businessModel); put("estimatedCostInr", it.estimatedCostInr)
                put("estimatedMonthlyRevInr", it.estimatedMonthlyRevInr); put("riskNote", it.riskNote)
                put("validationPlan", it.validationPlan)
            })
        }
        prefs.edit().putString(KEY_OPPS, arr.toString()).apply()
    }

    private fun persistAffiliates() {
        val arr = JSONArray()
        _affiliates.value.forEach {
            arr.put(JSONObject().apply {
                put("id", it.id); put("productName", it.productName); put("programTerms", it.programTerms)
                put("commissionPct", it.commissionPct); put("honestReviewNotes", it.honestReviewNotes)
                put("actualEarningsInr", it.actualEarningsInr)
            })
        }
        prefs.edit().putString(KEY_AFFILIATES, arr.toString()).apply()
    }
}
