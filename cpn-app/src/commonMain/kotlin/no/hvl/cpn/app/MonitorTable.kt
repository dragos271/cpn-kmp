package no.hvl.cpn.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import no.hvl.cpn.api.perf.MonitorSpec

/** What each monitor type measures, as the table shows it. */
private val MEASURES =
    listOf(
        "marking-size" to "Tokens on a place",
        "occurrences" to "How often it occurs",
        "observe" to "A value when it occurs",
    )

/**
 * The monitors of a performance study as a table: one row per monitor with its name, what it
 * measures, the place or transition it measures, and that type's options. It edits the same
 * [MonitorSpec]s as a monitor file, so the table and the JSON view can be swapped freely.
 */
@Composable
fun MonitorTable(
    monitors: List<MonitorSpec>,
    places: List<String>,
    transitions: List<String>,
    timed: Boolean,
    onChange: (List<MonitorSpec>) -> Unit,
    modifier: Modifier = Modifier,
) {
    fun update(
        index: Int,
        change: (MonitorSpec) -> MonitorSpec,
    ) = onChange(monitors.mapIndexed { i, m -> if (i == index) change(m) else m })

    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Header("Name", Modifier.width(NAME_WIDTH))
            Header("Measures", Modifier.width(MEASURE_WIDTH))
            Header("Place or transition", Modifier.width(TARGET_WIDTH))
            Header("Options", Modifier.weight(1f))
        }
        HorizontalDivider()
        if (monitors.isEmpty()) {
            Text(
                "No monitors yet: add one, load a monitor file, or measure every place and transition.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(4.dp),
            )
        }
        monitors.forEachIndexed { index, monitor ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    monitor.name,
                    { name -> update(index) { it.copy(name = name) } },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.width(NAME_WIDTH),
                )
                Choice(
                    MEASURES.firstOrNull { it.first == monitor.type }?.second ?: monitor.type,
                    MEASURES.map { it.second },
                    Modifier.width(MEASURE_WIDTH),
                ) { label ->
                    val type = MEASURES.first { it.second == label }.first
                    update(index) { it.retyped(type, places, transitions) }
                }
                val onPlace = monitor.type == "marking-size"
                Choice(
                    if (onPlace) {
                        monitor.places.joinToString(" + ").ifEmpty { "Choose a place" }
                    } else {
                        monitor.transition
                            ?: "Choose a transition"
                    },
                    if (onPlace) places else transitions,
                    Modifier.width(TARGET_WIDTH),
                ) { target ->
                    update(index) { if (onPlace) it.copy(places = listOf(target)) else it.copy(transition = target) }
                }
                Row(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    when (monitor.type) {
                        "marking-size" ->
                            if (timed) {
                                Checkbox(monitor.available, { available -> update(index) { it.copy(available = available) } })
                                Text(
                                    "Only tokens available now",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        "observe" -> {
                            OutlinedTextField(
                                monitor.expression.orEmpty(),
                                { e -> update(index) { it.copy(expression = e) } },
                                label = { Text("Value (CPN ML)") },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                monitor.condition.orEmpty(),
                                { c -> update(index) { it.copy(condition = c.ifBlank { null }) } },
                                label = { Text("Only when (optional)") },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        else -> Unit
                    }
                }
                TextButton(onClick = { onChange(monitors.filterIndexed { i, _ -> i != index }) }) { Text("Remove") }
            }
        }
    }
}

/** [this] measuring [type] instead, keeping its name and a sensible place or transition. */
private fun MonitorSpec.retyped(
    type: String,
    places: List<String>,
    transitions: List<String>,
): MonitorSpec =
    when (type) {
        this.type -> this
        "marking-size" -> MonitorSpec(name, type, places = listOfNotNull(places.firstOrNull()))
        "occurrences" -> MonitorSpec(name, type, transition = transition ?: transitions.firstOrNull())
        else -> MonitorSpec(name, type, transition = transition ?: transitions.firstOrNull(), expression = expression ?: "")
    }

@Composable
private fun Header(
    text: String,
    modifier: Modifier,
) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

/** A button showing [selected] that opens a menu of [options]. */
@Composable
private fun Choice(
    selected: String,
    options: List<String>,
    modifier: Modifier,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text(selected, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("▾")
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            for (option in options) {
                DropdownMenuItem(text = { Text(option) }, onClick = {
                    open = false
                    onSelect(option)
                })
            }
        }
    }
}

private val NAME_WIDTH = 280.dp
private val MEASURE_WIDTH = 220.dp
private val TARGET_WIDTH = 200.dp
