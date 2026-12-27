package dev.jdtech.jellyfin.nitroplay

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jdtech.jellyfin.core.R as CoreR
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
class NitroPlayItemSocialViewModel
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val client: NitroPlaySocialClient,
    private val sessionManager: NitroPlaySessionManager,
) : ViewModel() {
    private val _detail = MutableStateFlow<NpCatalogDetail?>(null)
    val detail: StateFlow<NpCatalogDetail?> = _detail.asStateFlow()

    fun loadForItem(itemId: UUID) {
        viewModelScope.launch(Dispatchers.IO) {
            _detail.update { client.getLibraryItemSocial(itemId) }
        }
    }

    fun rateItem(itemId: UUID, currentDetail: NpCatalogDetail, rating: Double?) {
        if (rating == null) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val activeCompanions =
                    sessionManager.state.value.watchRoom?.companionUserIds.orEmpty()
                val autoLocation = sessionManager.state.value.watchRoom?.locationLabel
                client.createSession(
                    NpCreateSessionRequest(
                        tmdbId = currentDetail.media.tmdbId,
                        mediaType = currentDetail.media.mediaType,
                        jellyfinItemId = itemId.toString(),
                        location = autoLocation,
                        companionUserIds = activeCompanions,
                        rating = rating,
                        liked = rating >= 4.5,
                        fallbackTitle = currentDetail.media.title,
                        fallbackPosterPath = currentDetail.media.posterUrl,
                        fallbackReleaseYear = currentDetail.media.releaseYear,
                    ),
                )
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                            context,
                            "Avaliação salva (${rating.toString().removeSuffix(".0")}/5)",
                            Toast.LENGTH_SHORT,
                        )
                        .show()
                }
                loadForItem(itemId)
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "Erro ao salvar avaliação", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

/**
 * Discreet, native Material 3 friends rating + Rate chip for MovieScreen and ShowScreen.
 */
@Composable
fun NitroPlayItemSocialRow(
    itemId: UUID,
    modifier: Modifier = Modifier,
    viewModel: NitroPlayItemSocialViewModel = hiltViewModel(key = "np_item_$itemId"),
) {
    val detail by viewModel.detail.collectAsStateWithLifecycle()
    var showRatingDialog by remember { mutableStateOf(false) }

    LaunchedEffect(itemId) { viewModel.loadForItem(itemId) }

    val loaded = detail ?: return

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AssistChip(
            onClick = { showRatingDialog = true },
            leadingIcon = {
                Icon(
                    painter = painterResource(CoreR.drawable.ic_star),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            },
            label = {
                Text(
                    text =
                        loaded.myLatestRating?.let {
                            "Minha nota: ${it.toString().removeSuffix(".0")}/5"
                        } ?: "Avaliar",
                )
            },
        )

        loaded.media.friendsAverageRating?.let { avg ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    painter = painterResource(CoreR.drawable.ic_star),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(4.dp))
                val names =
                    loaded.friendsRatings.take(2).joinToString(", ") { fr ->
                        fr.rating?.let { "${fr.user.name} ${it.toString().removeSuffix(".0")}" }
                            ?: fr.user.name
                    }
                Text(
                    text =
                        buildString {
                            append("Amigos: $avg/5")
                            if (names.isNotBlank()) append(" ($names)")
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    if (showRatingDialog) {
        NitroPlayQuickRatingDialog(
            title = loaded.media.title,
            subtitle = "Avaliar no Diário NitroPlay",
            initialRating = loaded.myLatestRating ?: 4.0,
            onDismiss = { showRatingDialog = false },
            onConfirm = { rating ->
                showRatingDialog = false
                viewModel.rateItem(itemId, loaded, rating)
            },
        )
    }
}
