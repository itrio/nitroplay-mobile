package dev.jdtech.jellyfin.nitroplay

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.toColorInt
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jdtech.jellyfin.DiscoverDetailRoute
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.presentation.film.components.ItemTopBar
import dev.jdtech.jellyfin.presentation.film.components.OverviewText
import dev.jdtech.jellyfin.presentation.theme.spacings
import dev.jdtech.jellyfin.presentation.utils.parallaxLayoutModifier
import dev.jdtech.jellyfin.presentation.utils.rememberSafePadding
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

data class NitroPlayMediaDetailUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val detail: NpCatalogDetail? = null,
    val actionBusy: Boolean = false,
)

@HiltViewModel
class NitroPlayMediaDetailViewModel
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    val client: NitroPlaySocialClient,
    val sessionManager: NitroPlaySessionManager,
) : ViewModel() {
    private val _state = MutableStateFlow(NitroPlayMediaDetailUiState())
    val state: StateFlow<NitroPlayMediaDetailUiState> = _state.asStateFlow()

    private var currentKey: Pair<String, Int>? = null

    private suspend fun toast(msg: String) {
        withContext(Dispatchers.Main) { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
    }

    fun load(mediaType: String, tmdbId: Int, force: Boolean = false) {
        val key = mediaType to tmdbId
        if (!force && currentKey == key && _state.value.detail != null) return
        currentKey = key
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val detail = client.getCatalogDetail(mediaType, tmdbId)
                _state.update { it.copy(loading = false, detail = detail, error = null) }
            } catch (ex: Exception) {
                Timber.e(ex, "Error loading NitroPlay catalog detail %s/%d", mediaType, tmdbId)
                _state.update {
                    it.copy(
                        loading = false,
                        error = ex.localizedMessage ?: "Erro ao carregar detalhes",
                    )
                }
            }
        }
    }

    fun refresh() {
        val key = currentKey ?: return
        load(key.first, key.second, force = true)
    }

    fun submitRequest(note: String?) {
        val detail = _state.value.detail ?: return
        if (_state.value.actionBusy) return
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(actionBusy = true) }
            try {
                client.createOrVoteRequest(
                    tmdbId = detail.media.tmdbId,
                    mediaType = detail.media.mediaType,
                    note = note?.trim()?.takeIf { it.isNotEmpty() },
                )
                toast("Pedido enviado para a NitroPlay")
                refresh()
            } catch (ex: Exception) {
                Timber.e(ex, "Error creating request")
                toast("Não foi possível enviar o pedido")
            } finally {
                _state.update { it.copy(actionBusy = false) }
            }
        }
    }

    fun toggleRequestVote() {
        val req = _state.value.detail?.media?.activeRequest ?: return
        if (_state.value.actionBusy) return
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(actionBusy = true) }
            try {
                val updated = client.toggleRequestVote(req.id)
                toast(if (updated.hasMyVote) "Voto +1 registrado" else "Voto removido")
                refresh()
            } catch (ex: Exception) {
                Timber.e(ex, "Error toggling vote")
                toast("Erro ao atualizar voto")
            } finally {
                _state.update { it.copy(actionBusy = false) }
            }
        }
    }

    fun toggleWatchlist() {
        val detail = _state.value.detail ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val added = client.toggleWatchlist(detail.media.mediaType, detail.media.tmdbId)
                _state.update { curr ->
                    curr.copy(detail = curr.detail?.copy(inMyWatchlist = added))
                }
                toast(if (added) "Salvo em Quero Ver" else "Removido de Quero Ver")
            } catch (_: Exception) {
                toast("Erro ao atualizar Quero Ver")
            }
        }
    }

    fun rateMedia(rating: Double?) {
        val detail = _state.value.detail ?: return
        if (rating == null) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val activeRoom = sessionManager.state.value.watchRoom
                client.createSession(
                    NpCreateSessionRequest(
                        tmdbId = detail.media.tmdbId,
                        mediaType = detail.media.mediaType,
                        jellyfinItemId = detail.media.jellyfinItemId,
                        location = activeRoom?.locationLabel,
                        companionUserIds = activeRoom?.companionUserIds.orEmpty(),
                        rating = rating,
                        liked = rating >= 4.5,
                        fallbackTitle = detail.media.title,
                        fallbackPosterPath = detail.media.posterUrl,
                        fallbackReleaseYear = detail.media.releaseYear,
                    ),
                )
                toast("Avaliação salva (${rating.toString().removeSuffix(".0")}/5)")
                refresh()
            } catch (_: Exception) {
                toast("Erro ao salvar avaliação")
            }
        }
    }
}

private val STATUS_LABELS =
    mapOf(
        "Released" to "Lançado",
        "Returning Series" to "Em exibição",
        "Ended" to "Finalizada",
        "Canceled" to "Cancelada",
        "In Production" to "Em produção",
        "Post Production" to "Pós-produção",
        "Planned" to "Planejado",
        "Upcoming" to "Em breve",
    )

private val LANG_LABELS =
    mapOf(
        "en" to "Inglês",
        "pt" to "Português",
        "es" to "Espanhol",
        "fr" to "Francês",
        "de" to "Alemão",
        "it" to "Italiano",
        "ja" to "Japonês",
        "ko" to "Coreano",
        "zh" to "Chinês",
        "hi" to "Hindi",
        "ru" to "Russo",
    )

private fun formatRuntimeBr(minutes: Int?): String? {
    if (minutes == null || minutes <= 0) return null
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h == 0 -> "${m}min"
        m == 0 -> "${h}h"
        else -> "${h}h ${m}min"
    }
}

private fun formatDateBr(isoDate: String?): String? {
    if (isoDate.isNullOrBlank()) return null
    val parts = isoDate.split("-")
    return if (parts.size == 3) "${parts[2]}/${parts[1]}/${parts[0]}" else isoDate
}

private fun formatUsd(amount: Long?): String? {
    if (amount == null || amount <= 0L) return null
    return try {
        val fmt = NumberFormat.getCurrencyInstance(Locale.US)
        fmt.maximumFractionDigits = 0
        fmt.format(amount)
    } catch (_: Exception) {
        "US$ $amount"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NitroPlayMediaDetailScreen(
    mediaType: String,
    tmdbId: Int,
    navigateBack: () -> Unit,
    navigateHome: () -> Unit,
    onOpenMovie: (UUID) -> Unit,
    onOpenShow: (UUID) -> Unit,
    onOpenDiscoverDetail: (DiscoverDetailRoute) -> Unit,
    viewModel: NitroPlayMediaDetailViewModel = hiltViewModel(key = "np_detail_${mediaType}_$tmdbId"),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current
    val safePadding = rememberSafePadding()
    val scrollState = rememberScrollState()

    var showRequestDialog by remember { mutableStateOf(false) }
    var requestNote by remember { mutableStateOf("") }
    var showRateDialog by remember { mutableStateOf(false) }
    var showTrailerPicker by remember { mutableStateOf(false) }

    LaunchedEffect(mediaType, tmdbId) { viewModel.load(mediaType, tmdbId) }

    val openUrl: (String) -> Unit = { url ->
        try {
            uriHandler.openUri(url)
        } catch (ex: Exception) {
            Timber.w(ex, "Could not open URL: %s", url)
        }
    }

    val paddingStart = safePadding.start + MaterialTheme.spacings.default
    val paddingEnd = safePadding.end + MaterialTheme.spacings.default
    val paddingBottom = safePadding.bottom + MaterialTheme.spacings.large

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        when {
            state.loading && state.detail == null -> {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            }
            state.error != null && state.detail == null -> {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = state.error ?: "Erro ao carregar",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = viewModel::refresh) { Text("Tentar novamente") }
                }
            }
            state.detail != null -> {
                val detail = state.detail!!
                val bgColor = MaterialTheme.colorScheme.background
                val backdropUrl =
                    viewModel.client.resolveImageUrl(
                        detail.media.backdropUrl ?: detail.media.posterUrl,
                    )
                val posterUrl = viewModel.client.resolveImageUrl(detail.media.posterUrl)
                val runtimeStr = formatRuntimeBr(detail.media.runtimeMinutes)
                val statusLabel = detail.status?.let { STATUS_LABELS[it] ?: it }
                val languageLabel =
                    detail.originalLanguage?.takeIf { it.isNotBlank() }?.let {
                        LANG_LABELS[it.lowercase(Locale.ROOT)] ?: it.uppercase(Locale.ROOT)
                    }

                val factItems =
                    remember(detail) {
                        buildList {
                            statusLabel?.let { add("Status" to it) }
                            detail.releaseDate?.let {
                                val lbl = if (detail.media.mediaType == "tv") "Estreia" else "Lançamento"
                                add(lbl to (formatDateBr(it) ?: it))
                            }
                            languageLabel?.let { add("Idioma original" to it) }
                            if (detail.directors.isNotEmpty()) {
                                val lbl = if (detail.media.mediaType == "tv") "Criação" else "Direção"
                                add(lbl to detail.directors.joinToString(", "))
                            }
                            if (detail.writers.isNotEmpty()) {
                                add("Roteiro" to detail.writers.joinToString(", "))
                            }
                            if (detail.studios.isNotEmpty()) {
                                val lbl =
                                    if (detail.media.mediaType == "tv") "Emissoras / Estúdios"
                                    else "Estúdios"
                                add(lbl to detail.studios.joinToString(", "))
                            }
                            if (detail.countries.isNotEmpty()) {
                                add("País" to detail.countries.joinToString(", "))
                            }
                            formatUsd(detail.budget)?.let { add("Orçamento" to it) }
                            formatUsd(detail.revenue)?.let { add("Bilheteria" to it) }
                            detail.numberOfEpisodes?.takeIf { it > 0 }?.let { eps ->
                                add(
                                    "Episódios" to
                                        "$eps episódios em ${detail.numberOfSeasons ?: 1} temporada(s)",
                                )
                            }
                        }
                    }

                Column(modifier = Modifier.fillMaxSize().verticalScroll(scrollState)) {
                    // Parallax Backdrop + Poster & Title Header (native Findroid look)
                    Box(modifier = Modifier.fillMaxWidth().height(340.dp).clipToBounds()) {
                        AsyncImage(
                            model = backdropUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            placeholder = ColorPainter(MaterialTheme.colorScheme.surfaceContainer),
                            modifier =
                                Modifier.fillMaxSize()
                                    .parallaxLayoutModifier(scrollState = scrollState, rate = 2),
                        )
                        Box(
                            modifier =
                                Modifier.fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            colorStops =
                                                arrayOf(
                                                    0.0f to bgColor.copy(alpha = 0.25f),
                                                    0.45f to bgColor.copy(alpha = 0.55f),
                                                    0.82f to bgColor.copy(alpha = 0.92f),
                                                    1.0f to bgColor,
                                                ),
                                        ),
                                    ),
                        )
                        Row(
                            modifier =
                                Modifier.align(Alignment.BottomStart)
                                    .fillMaxWidth()
                                    .padding(start = paddingStart, end = paddingEnd, bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.medium),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            if (posterUrl != null) {
                                AsyncImage(
                                    model = posterUrl,
                                    contentDescription = detail.media.title,
                                    contentScale = ContentScale.Crop,
                                    modifier =
                                        Modifier.width(104.dp)
                                            .aspectRatio(2f / 3f)
                                            .clip(MaterialTheme.shapes.small),
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                // Status / Certification pills
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    val statusPill =
                                        when {
                                            detail.media.isAvailableInLibrary ->
                                                "Disponível" to MaterialTheme.colorScheme.primaryContainer
                                            detail.media.activeRequest?.status == "approved" ->
                                                "Pedido aprovado" to MaterialTheme.colorScheme.secondaryContainer
                                            detail.media.activeRequest != null ->
                                                "Pedido (${detail.media.activeRequest.voteCount})" to
                                                    MaterialTheme.colorScheme.tertiaryContainer
                                            else -> null
                                        }
                                    statusPill?.let { (lbl, color) ->
                                        Surface(shape = MaterialTheme.shapes.extraSmall, color = color) {
                                            Text(
                                                text = lbl,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier =
                                                    Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                    detail.certification?.takeIf { it.isNotBlank() }?.let { cert ->
                                        Surface(
                                            shape = MaterialTheme.shapes.extraSmall,
                                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        ) {
                                            Text(
                                                text = cert,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                modifier =
                                                    Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }

                                Text(
                                    text = detail.media.title,
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )

                                detail.media.originalTitle
                                    ?.takeIf { it.isNotBlank() && it != detail.media.title }
                                    ?.let { orig ->
                                        Text(
                                            text = orig,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }

                                val metaLine =
                                    buildList {
                                        add(if (detail.media.mediaType == "tv") "Série" else "Filme")
                                        detail.media.releaseYear?.let { add(it.toString()) }
                                        runtimeStr?.let { add(it) }
                                        detail.numberOfSeasons?.takeIf { it > 0 }?.let { n ->
                                            add("$n temp.")
                                        }
                                    }.joinToString(" · ")
                                Text(
                                    text = metaLine,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    // Main Content Body
                    Column(
                        modifier = Modifier.padding(start = paddingStart, end = paddingEnd),
                        verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.medium),
                    ) {
                        // Ratings Row (TMDB + Friends)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.medium),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            detail.media.tmdbRating?.takeIf { it > 0 }?.let { score ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        painter = painterResource(CoreR.drawable.ic_star),
                                        contentDescription = null,
                                        tint = Color("#F2C94C".toColorInt()),
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    val countPart =
                                        detail.voteCount?.takeIf { it > 0 }?.let { " ($it)" } ?: ""
                                    Text(
                                        text = "TMDB ${String.format(Locale.US, "%.1f", score)}$countPart",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                            detail.media.friendsAverageRating?.takeIf { it > 0 }?.let { fScore ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        painter = painterResource(CoreR.drawable.ic_users),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text =
                                            "Amigos ${String.format(Locale.US, "%.1f", fScore)}/5 (${detail.media.friendsWatchedCount})",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }

                        // Tagline
                        detail.tagline?.takeIf { it.isNotBlank() }?.let { tag ->
                            Text(
                                text = "“$tag”",
                                style = MaterialTheme.typography.bodyMedium,
                                fontStyle = FontStyle.Italic,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        // Primary Action Button (Play / Request / Vote)
                        val isAvailable =
                            detail.media.isAvailableInLibrary &&
                                !detail.media.jellyfinItemId.isNullOrBlank()
                        val activeReq = detail.media.activeRequest
                        Button(
                            onClick = {
                                when {
                                    isAvailable -> {
                                        try {
                                            val uuid =
                                                UUID.fromString(
                                                    NitroPlaySocialClient.formatUuid(
                                                        detail.media.jellyfinItemId!!,
                                                    ),
                                                )
                                            if (detail.media.mediaType == "tv") onOpenShow(uuid)
                                            else onOpenMovie(uuid)
                                        } catch (ex: Exception) {
                                            Timber.w(ex, "Invalid item UUID")
                                        }
                                    }
                                    activeReq != null -> viewModel.toggleRequestVote()
                                    else -> {
                                        requestNote = ""
                                        showRequestDialog = true
                                    }
                                }
                            },
                            enabled = !state.actionBusy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(
                                painter =
                                    painterResource(
                                        when {
                                            isAvailable -> CoreR.drawable.ic_play
                                            activeReq?.hasMyVote == true -> CoreR.drawable.ic_check
                                            else -> CoreR.drawable.ic_plus
                                        },
                                    ),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text =
                                    when {
                                        isAvailable -> "Assistir na NitroPlay"
                                        activeReq != null && activeReq.hasMyVote ->
                                            "Pedido votado (${activeReq.voteCount})"
                                        activeReq != null ->
                                            "Votar no pedido +1 (${activeReq.voteCount})"
                                        else -> "Pedir na NitroPlay"
                                    },
                            )
                        }

                        // Secondary Action Row (Trailer, Rate, Watchlist, IMDb)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.small),
                            verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.small),
                        ) {
                            if (detail.trailers.isNotEmpty()) {
                                FilledTonalButton(
                                    onClick = {
                                        if (detail.trailers.size == 1) {
                                            openUrl(detail.trailers.first().url)
                                        } else {
                                            showTrailerPicker = true
                                        }
                                    },
                                ) {
                                    Icon(
                                        painter = painterResource(CoreR.drawable.ic_film),
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Trailer")
                                }
                            }

                            FilledTonalButton(onClick = { showRateDialog = true }) {
                                Icon(
                                    painter = painterResource(CoreR.drawable.ic_star),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    detail.myLatestRating?.let {
                                        "Nota: ${String.format(Locale.US, "%.1f", it).removeSuffix(".0")}/5"
                                    } ?: "Avaliar",
                                )
                            }

                            OutlinedButton(onClick = viewModel::toggleWatchlist) {
                                Icon(
                                    painter =
                                        painterResource(
                                            if (detail.inMyWatchlist) CoreR.drawable.ic_heart_filled
                                            else CoreR.drawable.ic_heart,
                                        ),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(if (detail.inMyWatchlist) "Em Quero Ver" else "Quero Ver")
                            }

                            detail.imdbId?.takeIf { it.isNotBlank() }?.let { imdb ->
                                OutlinedButton(
                                    onClick = { openUrl("https://www.imdb.com/title/$imdb") },
                                ) {
                                    Icon(
                                        painter = painterResource(CoreR.drawable.ic_globe),
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("IMDb")
                                }
                            }
                        }

                        // Genres Chips
                        if (detail.media.genres.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                detail.media.genres.forEach { genre ->
                                    AssistChip(onClick = {}, label = { Text(genre) })
                                }
                            }
                        }

                        // Expandable Synopsis (native Findroid OverviewText)
                        detail.media.overview?.takeIf { it.isNotBlank() }?.let { ov ->
                            OverviewText(text = ov, maxCollapsedLines = 4)
                        }

                        // Seerr-style Rich Metadata Facts Card
                        if (factItems.isNotEmpty()) {
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(MaterialTheme.spacings.default),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = "Informações da obra",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    factItems.forEach { (label, value) ->
                                        Column {
                                            Text(
                                                text = label.uppercase(Locale.ROOT),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            Text(
                                                text = value,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                            )
                                        }
                                    }
                                    if (detail.keywords.isNotEmpty()) {
                                        HorizontalDivider()
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            detail.keywords.take(10).forEach { kw ->
                                                Surface(
                                                    shape = MaterialTheme.shapes.extraSmall,
                                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                ) {
                                                    Text(
                                                        text = kw,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        modifier =
                                                            Modifier.padding(
                                                                horizontal = 8.dp,
                                                                vertical = 4.dp,
                                                            ),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Seasons Breakdown (TV Series)
                        if (detail.seasons.isNotEmpty()) {
                            Text(
                                text = "Temporadas (${detail.seasons.size})",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                detail.seasons.forEach { season ->
                                    Surface(
                                        shape = MaterialTheme.shapes.small,
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            AsyncImage(
                                                model = viewModel.client.resolveImageUrl(season.posterUrl),
                                                contentDescription = season.name,
                                                contentScale = ContentScale.Crop,
                                                placeholder =
                                                    ColorPainter(
                                                        MaterialTheme.colorScheme.surfaceContainerHigh,
                                                    ),
                                                modifier =
                                                    Modifier.width(56.dp)
                                                        .aspectRatio(2f / 3f)
                                                        .clip(MaterialTheme.shapes.extraSmall),
                                            )
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                Text(
                                                    text = season.name,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                                val sMeta =
                                                    buildString {
                                                        append(
                                                            "${season.episodeCount} episódio${if (season.episodeCount == 1) "" else "s"}",
                                                        )
                                                        formatDateBr(season.airDate)?.let {
                                                            append(" · $it")
                                                        }
                                                    }
                                                Text(
                                                    text = sMeta,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                                season.overview?.takeIf { it.isNotBlank() }?.let { ov ->
                                                    Text(
                                                        text = ov,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 3,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Cast Horizontal Strip
                    if (detail.cast.isNotEmpty()) {
                        Spacer(Modifier.height(MaterialTheme.spacings.large))
                        Text(
                            text = "Elenco Principal",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = paddingStart, end = paddingEnd),
                        )
                        Spacer(Modifier.height(MaterialTheme.spacings.small))
                        LazyRow(
                            contentPadding = PaddingValues(start = paddingStart, end = paddingEnd),
                            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.medium),
                        ) {
                            items(detail.cast, key = { "${it.id}_${it.name}" }) { person ->
                                Column(modifier = Modifier.width(104.dp)) {
                                    Surface(
                                        shape = MaterialTheme.shapes.small,
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    ) {
                                        Box(
                                            modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            if (!person.profileUrl.isNullOrBlank()) {
                                                AsyncImage(
                                                    model = person.profileUrl,
                                                    contentDescription = person.name,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize(),
                                                )
                                            } else {
                                                Icon(
                                                    painter = painterResource(CoreR.drawable.ic_user),
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(32.dp),
                                                )
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = person.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    person.character?.takeIf { it.isNotBlank() }?.let { role ->
                                        Text(
                                            text = role,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Friends Ratings Section
                    if (detail.friendsRatings.isNotEmpty()) {
                        Spacer(Modifier.height(MaterialTheme.spacings.large))
                        Column(
                            modifier = Modifier.padding(start = paddingStart, end = paddingEnd),
                            verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.small),
                        ) {
                            Text(
                                text = "Avaliações dos amigos (${detail.friendsRatings.size})",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            detail.friendsRatings.forEach { fr ->
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = fr.user.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            fr.rating?.let { r ->
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Icon(
                                                        painter = painterResource(CoreR.drawable.ic_star),
                                                        contentDescription = null,
                                                        tint = Color("#F2C94C".toColorInt()),
                                                        modifier = Modifier.size(14.dp),
                                                    )
                                                    Spacer(Modifier.width(4.dp))
                                                    Text(
                                                        text =
                                                            "${String.format(Locale.US, "%.1f", r).removeSuffix(".0")}/5",
                                                        style = MaterialTheme.typography.labelLarge,
                                                    )
                                                }
                                            }
                                        }
                                        val sub =
                                            buildString {
                                                append(fr.watchedAtUtc.take(10))
                                                fr.location?.takeIf { it.isNotBlank() }?.let {
                                                    append(" · $it")
                                                }
                                            }
                                        Text(
                                            text = sub,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        fr.reviewText?.takeIf { it.isNotBlank() }?.let { rev ->
                                            Text(
                                                text = "“$rev”",
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Recommendations Shelf
                    if (detail.recommendations.isNotEmpty()) {
                        Spacer(Modifier.height(MaterialTheme.spacings.large))
                        Text(
                            text = "Recomendações",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = paddingStart, end = paddingEnd),
                        )
                        Spacer(Modifier.height(MaterialTheme.spacings.small))
                        LazyRow(
                            contentPadding = PaddingValues(start = paddingStart, end = paddingEnd),
                            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.medium),
                        ) {
                            items(detail.recommendations, key = { "rec_${it.mediaType}_${it.tmdbId}" }) { rec ->
                                DiscoverPosterCard(
                                    media = rec,
                                    resolveUrl = viewModel.client::resolveImageUrl,
                                    onClick = {
                                        onOpenDiscoverDetail(
                                            DiscoverDetailRoute(rec.mediaType, rec.tmdbId),
                                        )
                                    },
                                )
                            }
                        }
                    }

                    // Similar Shelf
                    if (detail.similar.isNotEmpty()) {
                        Spacer(Modifier.height(MaterialTheme.spacings.large))
                        Text(
                            text = "Títulos similares",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = paddingStart, end = paddingEnd),
                        )
                        Spacer(Modifier.height(MaterialTheme.spacings.small))
                        LazyRow(
                            contentPadding = PaddingValues(start = paddingStart, end = paddingEnd),
                            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.medium),
                        ) {
                            items(detail.similar, key = { "sim_${it.mediaType}_${it.tmdbId}" }) { sim ->
                                DiscoverPosterCard(
                                    media = sim,
                                    resolveUrl = viewModel.client::resolveImageUrl,
                                    onClick = {
                                        onOpenDiscoverDetail(
                                            DiscoverDetailRoute(sim.mediaType, sim.tmdbId),
                                        )
                                    },
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(paddingBottom))
                }

                // Request confirmation dialog (with optional note)
                if (showRequestDialog) {
                    AlertDialog(
                        onDismissRequest = { if (!state.actionBusy) showRequestDialog = false },
                        title = { Text("Pedir na NitroPlay") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text =
                                        buildString {
                                            append(detail.media.title)
                                            detail.media.releaseYear?.let { append(" ($it)") }
                                        },
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text =
                                        "O administrador será notificado e você receberá um aviso quando estiver disponível.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OutlinedTextField(
                                    value = requestNote,
                                    onValueChange = { requestNote = it },
                                    label = { Text("Observação (opcional)") },
                                    placeholder = { Text("Ex: Dual áudio, 4K, Temporada 1...") },
                                    maxLines = 3,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    showRequestDialog = false
                                    viewModel.submitRequest(requestNote)
                                },
                                enabled = !state.actionBusy,
                            ) {
                                Text("Confirmar pedido")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showRequestDialog = false }) { Text("Cancelar") }
                        },
                    )
                }

                // Trailer Picker Dialog (when multiple trailers exist)
                if (showTrailerPicker) {
                    AlertDialog(
                        onDismissRequest = { showTrailerPicker = false },
                        title = { Text("Escolher trailer") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                detail.trailers.forEach { video ->
                                    Row(
                                        modifier =
                                            Modifier.fillMaxWidth()
                                                .clip(MaterialTheme.shapes.small)
                                                .clickable {
                                                    showTrailerPicker = false
                                                    openUrl(video.url)
                                                }
                                                .padding(vertical = 10.dp, horizontal = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Icon(
                                            painter = painterResource(CoreR.drawable.ic_play),
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Text(
                                            text = video.name.ifBlank { "Trailer" },
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { showTrailerPicker = false }) { Text("Fechar") }
                        },
                    )
                }

                // Rating Dialog
                if (showRateDialog) {
                    NitroPlayQuickRatingDialog(
                        title = detail.media.title,
                        subtitle = "Avaliar no Diário NitroPlay",
                        onDismiss = { showRateDialog = false },
                        onConfirm = { rating ->
                            showRateDialog = false
                            viewModel.rateMedia(rating)
                        },
                    )
                }
            }
        }

        // Native Findroid floating back/home bar
        ItemTopBar(
            hasBackButton = true,
            hasHomeButton = true,
            onBackClick = navigateBack,
            onHomeClick = navigateHome,
        )
    }
}
