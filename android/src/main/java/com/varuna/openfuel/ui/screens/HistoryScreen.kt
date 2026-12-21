package com.varuna.openfuel.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.varuna.openfuel.R
import com.varuna.openfuel.core.model.Regions
import com.varuna.openfuel.ui.HistoryRange
import com.varuna.openfuel.ui.MainViewModel
import com.varuna.openfuel.ui.RegionNames
import com.varuna.openfuel.ui.UiState
import com.varuna.openfuel.ui.fuelLabel
import com.varuna.openfuel.util.Format
import java.time.format.DateTimeFormatter

/** Averages since 2007, for Spain or one province, and the average now. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(ui: UiState, vm: MainViewModel, onBack: () -> Unit) {
    val settings = ui.settings ?: return
    val state by vm.history.collectAsStateWithLifecycle()
    LaunchedEffect(settings.fuel) { vm.loadHistory() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.history_title, stringResource(fuelLabel(settings.fuel)))) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // The average now: Spain from the packages, the region from the prices on screen.
            val regionPrices = ui.allStations.mapNotNull { it.prices[settings.fuel] }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.history_average_now), style = MaterialTheme.typography.titleSmall)
                    val national = state.nationalNow
                    Text(
                        if (national != null) {
                            stringResource(R.string.history_average_spain, Format.price(national.price), national.day.format(DAY))
                        } else {
                            stringResource(R.string.history_average_spain_unknown)
                        },
                    )
                    if (regionPrices.isNotEmpty()) {
                        Text(
                            stringResource(
                                R.string.history_average_region,
                                Format.price(regionPrices.average()),
                                regionPrices.size,
                            ),
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HistoryRange.entries.forEach { range ->
                    FilterChip(
                        selected = state.range == range,
                        onClick = { vm.loadHistory(range = range) },
                        label = { Text(stringResource(rangeLabel(range))) },
                    )
                }
            }
            ProvincePicker(state.provinceId) { vm.loadHistory(provinceId = it) }

            Box(Modifier.fillMaxWidth().height(220.dp)) {
                when {
                    state.loading -> CircularProgressIndicator(Modifier.padding(16.dp))
                    state.failed || state.points.size < 2 ->
                        Text(stringResource(R.string.history_unavailable), style = MaterialTheme.typography.bodySmall)
                    else -> HistoryChart(
                        state.points,
                        Modifier.fillMaxWidth().height(180.dp),
                        gapDays = if (state.range == HistoryRange.YEAR) 1 else 45,
                    )
                }
            }
            if (state.range != HistoryRange.YEAR) {
                Text(stringResource(R.string.history_monthly), style = MaterialTheme.typography.bodySmall)
            }
            Text(stringResource(R.string.history_source), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ProvincePicker(selected: String?, onSelect: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val spain = stringResource(R.string.history_scope_spain)
    Box {
        TextButton(onClick = { open = true }) {
            Text(selected?.let { RegionNames.province(it) } ?: spain)
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(spain) }, onClick = { open = false; onSelect(null) })
            Regions.provinces.sortedBy { RegionNames.province(it) }.forEach { p ->
                DropdownMenuItem(text = { Text(RegionNames.province(p)) }, onClick = { open = false; onSelect(p.id) })
            }
        }
    }
}

fun rangeLabel(range: HistoryRange): Int = when (range) {
    HistoryRange.YEAR -> R.string.history_range_year
    HistoryRange.FIVE_YEARS -> R.string.history_range_five
    HistoryRange.ALL -> R.string.history_range_all
}

private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")
