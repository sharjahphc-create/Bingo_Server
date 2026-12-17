package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.entity.AuditLogEntity
import com.example.domain.model.ActorType
import com.example.ui.theme.BingoServerTheme
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AuditLogScreen(
    logs: List<AuditLogEntity>,
    selectedFilter: ActorType?,
    onFilterChange: (ActorType?) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxSize()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.audit_header_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedFilter == null,
                        onClick = { onFilterChange(null) },
                        label = { Text(stringResource(R.string.filter_all)) },
                        modifier = Modifier.testTag("audit_filter_all")
                    )
                    FilterChip(
                        selected = selectedFilter == ActorType.ADMIN,
                        onClick = { onFilterChange(ActorType.ADMIN) },
                        label = { Text(stringResource(R.string.filter_admin)) },
                        modifier = Modifier.testTag("audit_filter_admin")
                    )
                    FilterChip(
                        selected = selectedFilter == ActorType.PLAYER,
                        onClick = { onFilterChange(ActorType.PLAYER) },
                        label = { Text(stringResource(R.string.filter_player)) },
                        modifier = Modifier.testTag("audit_filter_player")
                    )
                    FilterChip(
                        selected = selectedFilter == ActorType.SYSTEM,
                        onClick = { onFilterChange(ActorType.SYSTEM) },
                        label = { Text(stringResource(R.string.filter_system)) },
                        modifier = Modifier.testTag("audit_filter_system")
                    )
                }
            }

            if (logs.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.widthIn(max = 360.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = CircleShape
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ReceiptLong,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(18.dp).size(30.dp)
                            )
                        }
                        Text(
                            text = stringResource(R.string.audit_empty_title),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.audit_empty_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 16.dp)
                ) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().testTag("audit_log_list"),
                        contentPadding = PaddingValues(vertical = 4.dp)
                    ) {
                        items(logs, key = { it.logId }) { log ->
                            AuditLogRow(log = log)
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AuditLogRow(log: AuditLogEntity) {
    val formatter = remember { SimpleDateFormat("MMM dd HH:mm:ss", Locale.getDefault()) }
    val timeText = remember(log.timestamp) { formatter.format(Date(log.timestamp)) }
    val actor = ActorType.fromStored(log.actorType)

    val badgeBg = when (actor) {
        ActorType.ADMIN -> MaterialTheme.colorScheme.primaryContainer
        ActorType.PLAYER -> MaterialTheme.colorScheme.secondaryContainer
        ActorType.SYSTEM -> MaterialTheme.colorScheme.surfaceVariant
    }
    val badgeInk = when (actor) {
        ActorType.ADMIN -> MaterialTheme.colorScheme.onPrimaryContainer
        ActorType.PLAYER -> MaterialTheme.colorScheme.onSecondaryContainer
        ActorType.SYSTEM -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(color = badgeBg, shape = MaterialTheme.shapes.small) {
                    Text(
                        text = actor.name,
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeInk,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Text(
                    text = log.action,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Text(
                text = timeText,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Text(
            text = log.details,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (!log.clientIp.isNullOrBlank()) {
            Text(
                text = "IP ${log.clientIp}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AuditLogPreview() {
    BingoServerTheme {
        AuditLogScreen(
            logs = listOf(
                AuditLogEntity(
                    logId = 1L,
                    timestamp = 1700000000000L,
                    actorType = "SYSTEM",
                    action = "SERVER_STARTED",
                    details = "Started server on port 8080 (lobby K7M4P9)"
                ),
                AuditLogEntity(
                    logId = 2L,
                    timestamp = 1700000005000L,
                    actorType = "PLAYER",
                    action = "PLAYER_JOINED",
                    details = "Player 'Jordan' registered in lobby K7M4P9.",
                    clientIp = "192.168.1.54"
                )
            ),
            selectedFilter = null,
            onFilterChange = {}
        )
    }
}
