package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.engines.AffiliateResearchItem
import com.example.engines.BusinessOpportunityItem
import com.example.engines.DigitalProductItem
import com.example.engines.FreelanceClientLead
import com.example.engines.MoneyLedgerSnapshot
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusGreen
import java.util.Locale

private enum class BusinessDept(val label: String) {
    MONEY("Money"),
    FREELANCE("Freelance"),
    PRODUCTS("Products"),
    IDEAS("Ideas / ROI"),
    AFFILIATE("Affiliate")
}

@Composable
fun BusinessCommandTabContent(
    ledger: MoneyLedgerSnapshot,
    clients: List<FreelanceClientLead>,
    products: List<DigitalProductItem>,
    opportunities: List<BusinessOpportunityItem>,
    affiliates: List<AffiliateResearchItem>,
    onAddClient: (String, String, Double, String) -> Unit,
    onAdvanceClient: (String) -> Unit,
    onDeleteClient: (String) -> Unit,
    onAddProduct: (String, String, String, Double) -> Unit,
    onRecordProductSale: (String, Double) -> Unit,
    onDeleteProduct: (String) -> Unit,
    onAddOpportunity: (String, String, String, Double, Double, String, String) -> Unit,
    onDeleteOpportunity: (String) -> Unit,
    onAddAffiliate: (String, String, Double, String) -> Unit,
    onDeleteAffiliate: (String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var dept by remember { mutableStateOf(BusinessDept.MONEY) }

    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        BusinessDept.entries.forEach { item ->
            val selected = item == dept
            if (selected) {
                Button(onClick = { dept = item }, modifier = Modifier.height(48.dp)) { Text(item.label) }
            } else {
                OutlinedButton(onClick = { dept = item }, modifier = Modifier.height(48.dp)) { Text(item.label) }
            }
        }
    }

    when (dept) {
        BusinessDept.MONEY -> {
            HubSectionCard {
                Text("Money Command Center", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
                Spacer(modifier = Modifier.height(6.dp))
                Text("Actual Recorded Revenue: ₹${fmt(ledger.actualRevenueInr)}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = StatusGreen)
                Text("Recorded Expenses (Room): ₹${fmt(ledger.recordedExpensesInr)}", style = MaterialTheme.typography.bodySmall, color = StatusError)
                Text("Actual Net: ₹${fmt(ledger.actualNetInr)}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = if (ledger.actualNetInr >= 0) StatusGreen else StatusError)
                Spacer(modifier = Modifier.height(6.dp))
                Text("Pending Client Payments: ₹${fmt(ledger.pendingPaymentsInr)}", style = MaterialTheme.typography.bodySmall, color = StatusAmber)
                Text("Estimated Pipeline (NOT actual): ₹${fmt(ledger.estimatedPipelineInr)}", style = MaterialTheme.typography.bodySmall, color = colors.primary)
                Spacer(modifier = Modifier.height(6.dp))
                Text(ledger.honestyNote, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
        }
        BusinessDept.FREELANCE -> {
            var name by remember { mutableStateOf("") }
            var niche by remember { mutableStateOf("") }
            var quote by remember { mutableStateOf("") }
            HubSectionCard {
                Text("Freelancing Client CRM", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Client / Lead Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(value = niche, onValueChange = { niche = it }, label = { Text("Niche / Service") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = quote, onValueChange = { quote = it }, label = { Text("Quote ₹") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = {
                        onAddClient(name, niche, quote.toDoubleOrNull() ?: 0.0, "")
                        name = ""; niche = ""; quote = ""
                    },
                    enabled = name.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) { Text("Add Lead / Client") }
            }
            clients.forEach { c ->
                HubSectionCard {
                    Text("${c.name} • ${c.status.label}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
                    Text("${c.niche} • Quote: ₹${fmt(c.quotedAmountInr)} • Paid: ₹${fmt(c.paidAmountInr)}", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = { onAdvanceClient(c.id) }, modifier = Modifier.weight(1f).height(48.dp)) { Text("Next Stage") }
                        OutlinedButton(onClick = { onDeleteClient(c.id) }, modifier = Modifier.height(48.dp)) { Text("Delete") }
                    }
                }
            }
        }
        BusinessDept.PRODUCTS -> {
            var title by remember { mutableStateOf("") }
            var format by remember { mutableStateOf("Template") }
            var problem by remember { mutableStateOf("") }
            var price by remember { mutableStateOf("") }
            HubSectionCard {
                Text("Digital Product Lab", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Product Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(value = format, onValueChange = { format = it }, label = { Text("Format") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = price, onValueChange = { price = it }, label = { Text("Price ₹") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(value = problem, onValueChange = { problem = it }, label = { Text("Problem it solves") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = {
                        onAddProduct(title, format, problem, price.toDoubleOrNull() ?: 0.0)
                        title = ""; problem = ""; price = ""
                    },
                    enabled = title.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) { Text("Add Digital Product") }
            }
            products.forEach { p ->
                HubSectionCard {
                    Text("${p.title} (${p.format})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
                    Text("Price: ₹${fmt(p.plannedPriceInr)} • Actual Sales: ₹${fmt(p.actualSalesInr)}", style = MaterialTheme.typography.labelSmall, color = StatusGreen)
                    if (p.targetProblem.isNotBlank()) Text(p.targetProblem, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { onRecordProductSale(p.id, p.plannedPriceInr.coerceAtLeast(1.0)) },
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) { Text("+1 Actual Sale") }
                        OutlinedButton(onClick = { onDeleteProduct(p.id) }, modifier = Modifier.height(48.dp)) { Text("Delete") }
                    }
                }
            }
        }
        BusinessDept.IDEAS -> {
            var title by remember { mutableStateOf("") }
            var problem by remember { mutableStateOf("") }
            var cost by remember { mutableStateOf("") }
            var estRev by remember { mutableStateOf("") }
            HubSectionCard {
                Text("Business Opportunity & ROI Estimator", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Opportunity Idea") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(value = problem, onValueChange = { problem = it }, label = { Text("Customer Problem / Gap") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(value = cost, onValueChange = { cost = it }, label = { Text("Est. Cost ₹") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = estRev, onValueChange = { estRev = it }, label = { Text("Est. Rev/mo ₹") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = {
                        onAddOpportunity(title, problem, "Service / Digital", cost.toDoubleOrNull() ?: 0.0, estRev.toDoubleOrNull() ?: 0.0, "", "")
                        title = ""; problem = ""; cost = ""; estRev = ""
                    },
                    enabled = title.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) { Text("Save & Calculate Estimated ROI") }
            }
            opportunities.forEach { o ->
                HubSectionCard {
                    Text(o.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
                    Text("Est. Cost: ₹${fmt(o.estimatedCostInr)} • Est. Rev: ₹${fmt(o.estimatedMonthlyRevInr)} • Est. ROI: ${fmt(o.estimatedRoiPct)}% (not guaranteed)", style = MaterialTheme.typography.labelSmall, color = StatusAmber)
                    Text("Risk: ${o.riskNote}", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    Text("Validation: ${o.validationPlan}", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(onClick = { onDeleteOpportunity(o.id) }, modifier = Modifier.height(48.dp)) { Text("Delete") }
                }
            }
        }
        BusinessDept.AFFILIATE -> {
            var product by remember { mutableStateOf("") }
            var terms by remember { mutableStateOf("") }
            var comm by remember { mutableStateOf("") }
            HubSectionCard {
                Text("Affiliate Research Tracker", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(value = product, onValueChange = { product = it }, label = { Text("Product / Program") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(value = terms, onValueChange = { terms = it }, label = { Text("Terms / Cookie") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = comm, onValueChange = { comm = it }, label = { Text("Comm %") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = {
                        onAddAffiliate(product, terms, comm.toDoubleOrNull() ?: 0.0, "")
                        product = ""; terms = ""; comm = ""
                    },
                    enabled = product.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) { Text("Add Affiliate Program") }
            }
            affiliates.forEach { a ->
                HubSectionCard {
                    Text("${a.productName} • ${fmt(a.commissionPct)}%", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurface)
                    Text("Terms: ${a.programTerms}", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(onClick = { onDeleteAffiliate(a.id) }, modifier = Modifier.height(48.dp)) { Text("Delete") }
                }
            }
        }
    }
}

private fun fmt(v: Double): String = String.format(Locale.US, "%.0f", v)
