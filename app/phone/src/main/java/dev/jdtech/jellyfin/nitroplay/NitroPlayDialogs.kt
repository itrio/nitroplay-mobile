package dev.jdtech.jellyfin.nitroplay

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.presentation.theme.spacings
import javax.inject.Inject

@HiltViewModel
class NitroPlayOverlayViewModel
@Inject
constructor(val sessionManager: NitroPlaySessionManager) : ViewModel()

@Composable
fun NitroPlayOverlayHost(
    isOfflineMode: Boolean,
    viewModel: NitroPlayOverlayViewModel = hiltViewModel(),
) {
    val state by viewModel.sessionManager.state.collectAsStateWithLifecycle()

    LaunchedEffect(isOfflineMode) {
        if (!isOfflineMode) {
            viewModel.sessionManager.onSessionActive()
        }
    }

    if (state.showWatchRoomDialog && !isOfflineMode) {
        NitroPlayWatchRoomSheet(
            room = state.watchRoom,
            friends = state.friends,
            openedAutomatically = state.openedAutomatically,
            onSkipSolo = { disableFuture ->
                viewModel.sessionManager.saveWatchRoom(
                    emptyList(),
                    disableFuturePrompts = disableFuture,
                )
            },
            onConfirmGroup = { ids -> viewModel.sessionManager.saveWatchRoom(ids) },
            onDismiss = {
                viewModel.sessionManager.dismissWatchRoomDialog(disableFuturePrompts = false)
            },
        )
    } else if (!isOfflineMode) {
        state.pendingRatingPrompt?.let { prompt ->
            val subtitle = buildString {
                append("Salvo automaticamente no diário")
                prompt.companionsSummary?.takeIf { it.isNotBlank() }?.let { append(" com $it") }
                prompt.location?.takeIf { it.isNotBlank() }?.let { append(" ($it)") }
            }
            NitroPlayQuickRatingDialog(
                title = prompt.title,
                subtitle = subtitle,
                onDismiss = viewModel.sessionManager::dismissRatingPrompt,
                onConfirm = viewModel.sessionManager::submitQuickRating,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NitroPlayWatchRoomSheet(
    room: NpActiveWatchRoom?,
    friends: List<NpUserSummary>,
    openedAutomatically: Boolean,
    onSkipSolo: (disableFuturePrompts: Boolean) -> Unit,
    onConfirmGroup: (companionIds: List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedFriends by remember(room) {
        mutableStateOf((room?.companionUserIds ?: emptyList()).toSet())
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .padding(horizontal = MaterialTheme.spacings.default)
                    .padding(bottom = MaterialTheme.spacings.large),
        ) {
            Text(
                text = "Quem está assistindo?",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text =
                    "O que vocês assistirem entra automaticamente no diário de todos os marcados.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(MaterialTheme.spacings.medium))

            if (friends.isEmpty()) {
                Text(
                    text = "Nenhum outro usuário encontrado neste servidor.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = MaterialTheme.spacings.small),
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                    items(friends, key = { it.id }) { friend ->
                        val isSelected = friend.id in selectedFriends
                        val toggle = {
                            selectedFriends =
                                if (isSelected) selectedFriends - friend.id
                                else selectedFriends + friend.id
                        }
                        ListItem(
                            modifier = Modifier.clickable(onClick = toggle),
                            leadingContent = {
                                Surface(
                                    shape = CircleShape,
                                    color =
                                        if (isSelected) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surfaceContainerHighest,
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = friend.name.take(1).uppercase(),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color =
                                                if (isSelected)
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            },
                            headlineContent = { Text(text = friend.name) },
                            trailingContent = {
                                Switch(checked = isSelected, onCheckedChange = { toggle() })
                            },
                        )
                    }
                }
            }

            Spacer(Modifier.height(MaterialTheme.spacings.medium))
            HorizontalDivider()
            Spacer(Modifier.height(MaterialTheme.spacings.medium))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = { onSkipSolo(false) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Só eu")
                }
                Button(
                    onClick = {
                        if (selectedFriends.isEmpty()) onSkipSolo(false)
                        else onConfirmGroup(selectedFriends.toList())
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        if (selectedFriends.isNotEmpty()) "Confirmar (${selectedFriends.size + 1})"
                        else "Continuar",
                    )
                }
            }

            if (openedAutomatically) {
                Spacer(Modifier.height(4.dp))
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TextButton(onClick = { onSkipSolo(true) }) {
                        Text("Não perguntar ao abrir")
                    }
                }
            }
        }
    }
}

@Composable
fun NitroPlayQuickRatingDialog(
    title: String,
    subtitle: String,
    initialRating: Double = 4.0,
    onDismiss: () -> Unit,
    onConfirm: (rating: Double?) -> Unit,
) {
    var selectedRating by remember(title, initialRating) { mutableDoubleStateOf(initialRating) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (star in 1..5) {
                        val filled = selectedRating >= star.toDouble()
                        IconButton(onClick = { selectedRating = star.toDouble() }) {
                            Icon(
                                painter = painterResource(CoreR.drawable.ic_star),
                                contentDescription = "$star estrelas",
                                tint =
                                    if (filled) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.size(32.dp),
                            )
                        }
                    }
                }
                Text(
                    text = "Nota: ${selectedRating.toString().removeSuffix(".0")}/5",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Agora não") } },
        confirmButton = {
            Button(onClick = { onConfirm(selectedRating) }) { Text("Salvar nota") }
        },
    )
}
