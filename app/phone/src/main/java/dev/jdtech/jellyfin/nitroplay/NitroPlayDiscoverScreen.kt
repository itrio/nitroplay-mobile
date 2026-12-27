package dev.jdtech.jellyfin.nitroplay

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.presentation.theme.spacings
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

data class NitroPlayDiscoverUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val discover: NpDiscoverHome = NpDiscoverHome(),
    val requests: List<NpMediaRequest> = emptyList(),
    val feed: List<NpActivityFeedItem> = emptyList(),
    val diary: List<NpWatchSession> = emptyList(),
    val notifications: NpNotificationListResponse = NpNotificationListResponse(),
    val searchResults: List<NpMediaSummary>? = null,
    val searching: Boolean = false,
)

@HiltViewModel
class NitroPlayDiscoverViewModel
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    val client: NitroPlaySocialClient,
    val sessionManager: NitroPlaySessionManager,
) : ViewModel() {
    private val _state = MutableStateFlow(NitroPlayDiscoverUiState())
    val state: StateFlow<NitroPlayDiscoverUiState> = _state.asStateFlow()

    init {
        refreshAll()
    }

    private suspend fun toast(msg: String) {
        withContext(Dispatchers.Main) { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
    }

    fun refreshAll() {
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(loading = true, error = null) }
            try {
                coroutineScope {
                    val discoverDef = async { client.getDiscover() }
                    val requestsDef = async { client.listRequests() }
                    val feedDef = async { client.getFeed() }
                    val diaryDef = async { client.getDiary() }
                    val notifDef = async { client.getNotifications() }
                    _state.update {
                        it.copy(
                            loading = false,
                            discover = discoverDef.await(),
                            requests = requestsDef.await(),
                            feed = feedDef.await(),
                            diary = diaryDef.await(),
                            notifications = notifDef.await(),
                        )
                    }
                }
            } catch (ex: Exception) {
                Timber.e(ex, "Error loading NitroPlay Social data")
                _state.update {
                    it.copy(loading = false, error = ex.localizedMessage ?: "Erro ao carregar")
                }
            }
        }
    }

    fun runSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            _state.update { it.copy(searchResults = null, searching = false) }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(searching = true) }
            try {
                val results = client.search(trimmed)
                _state.update { it.copy(searching = false, searchResults = results) }
            } catch (ex: Exception) {
                Timber.e(ex, "Error searching NitroPlay catalog")
                _state.update { it.copy(searching = false, searchResults = emptyList()) }
                toast("Erro na busca")
            }
        }
    }

    fun requestOrVote(media: NpMediaSummary) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (media.activeRequest != null) {
                    val updated = client.toggleRequestVote(media.activeRequest.id)
                    toast(if (updated.hasMyVote) "Voto adicionado (+1)" else "Voto removido")
                } else {
                    client.createOrVoteRequest(media.tmdbId, media.mediaType)
                    toast("Pedido enviado para a NitroPlay")
                }
                refreshAll()
            } catch (ex: Exception) {
                Timber.e(ex, "Error creating/voting request")
                toast("Não foi possível enviar o pedido")
            }
        }
    }

    fun toggleRequestVote(request: NpMediaRequest) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val updated = client.toggleRequestVote(request.id)
                toast(if (updated.hasMyVote) "Voto adicionado (+1)" else "Voto removido")
                refreshAll()
            } catch (ex: Exception) {
                Timber.e(ex, "Error toggling vote")
                toast("Erro ao votar")
            }
        }
    }

    fun toggleWatchlist(media: NpMediaSummary) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val added = client.toggleWatchlist(media.mediaType, media.tmdbId)
                toast(if (added) "Salvo em Quero Ver" else "Removido de Quero Ver")
            } catch (_: Exception) {
                toast("Erro ao atualizar lista")
            }
        }
    }

    fun rateMedia(media: NpMediaSummary, rating: Double?) {
        if (rating == null) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val activeCompanions =
                    sessionManager.state.value.watchRoom?.companionUserIds.orEmpty()
                val autoLocation = sessionManager.state.value.watchRoom?.locationLabel
                client.createSession(
                    NpCreateSessionRequest(
                        tmdbId = media.tmdbId,
                        mediaType = media.mediaType,
                        jellyfinItemId = media.jellyfinItemId,
                        location = autoLocation,
                        companionUserIds = activeCompanions,
                        rating = rating,
                        liked = rating >= 4.5,
                        fallbackTitle = media.title,
                        fallbackPosterPath = media.posterUrl,
                        fallbackReleaseYear = media.releaseYear,
                    ),
                )
                toast("Avaliação salva (${rating.toString().removeSuffix(".0")}/5)")
                refreshAll()
            } catch (_: Exception) {
                toast("Erro ao salvar avaliação")
            }
        }
    }

    fun rateExistingSession(sessionId: String, rating: Double?) {
        if (rating == null) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                client.rateSession(
                    sessionId,
                    NpRateSessionRequest(rating = rating, liked = rating >= 4.5),
                )
                toast("Avaliação salva (${rating.toString().removeSuffix(".0")}/5)")
                refreshAll()
            } catch (_: Exception) {
                toast("Erro ao salvar avaliação")
            }
        }
    }

    fun markNotificationsRead() {
        viewModelScope.launch(Dispatchers.IO) {
            client.markAllNotificationsRead()
            refreshAll()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NitroPlayDiscoverScreen(
    onOpenMovie: (UUID) -> Unit,
    onOpenShow: (UUID) -> Unit,
    viewModel: NitroPlayDiscoverViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var selectedMedia by remember { mutableStateOf<NpMediaSummary?>(null) }
    var rateMediaTarget by remember { mutableStateOf<NpMediaSummary?>(null) }
    var rateSessionTarget by remember { mutableStateOf<Pair<String, String>?>(null) }

    val tabTitles = remember { listOf("Descobrir", "Pedidos", "Buscar", "Atividade", "Diário") }

    val openLibraryItem: (String, String) -> Unit = { rawId, mediaType ->
        try {
            val uuid = UUID.fromString(NitroPlaySocialClient.formatUuid(rawId))
            if (mediaType == "tv") onOpenShow(uuid) else onOpenMovie(uuid)
        } catch (ex: Exception) {
            Timber.w(ex, "Invalid Jellyfin item UUID: %s", rawId)
        }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(title = { Text("Descobrir") })
                PrimaryScrollableTabRow(selectedTabIndex = selectedTab, edgePadding = 16.dp) {
                    tabTitles.forEachIndexed { idx, title ->
                        Tab(
                            selected = selectedTab == idx,
                            onClick = { selectedTab = idx },
                            text = { Text(title) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = state.loading && selectedTab != 2,
            onRefresh = viewModel::refreshAll,
            modifier = Modifier.fillMaxSize().padding(innerPadding),
        ) {
            when {
                state.error != null && selectedTab != 2 -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = state.error ?: "Erro ao carregar",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(onClick = viewModel::refreshAll) { Text("Tentar novamente") }
                        }
                    }
                }
                selectedTab == 0 -> {
                    DiscoverShelvesTab(
                        discover = state.discover,
                        resolveUrl = viewModel.client::resolveImageUrl,
                        onClickMedia = { selectedMedia = it },
                    )
                }
                selectedTab == 1 -> {
                    RequestsTab(
                        requests = state.requests,
                        resolveUrl = viewModel.client::resolveImageUrl,
                        onVote = viewModel::toggleRequestVote,
                        onPlay = { req ->
                            req.fulfilledJellyfinItemId?.let { id ->
                                openLibraryItem(id, req.media.mediaType)
                            }
                        },
                    )
                }
                selectedTab == 2 -> {
                    SearchTab(
                        results = state.searchResults,
                        searching = state.searching,
                        resolveUrl = viewModel.client::resolveImageUrl,
                        onSearch = viewModel::runSearch,
                        onClickMedia = { selectedMedia = it },
                    )
                }
                selectedTab == 3 -> {
                    ActivityTab(
                        feed = state.feed,
                        notifications = state.notifications,
                        onMarkAllRead = viewModel::markNotificationsRead,
                        onRateSession = { id, title -> rateSessionTarget = id to title },
                    )
                }
                selectedTab == 4 -> {
                    DiaryTab(
                        diary = state.diary,
                        resolveUrl = viewModel.client::resolveImageUrl,
                        onRateSession = { id, title -> rateSessionTarget = id to title },
                    )
                }
            }
        }
    }

    selectedMedia?.let { media ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { selectedMedia = null }, sheetState = sheetState) {
            Column(
                modifier =
                    Modifier.fillMaxWidth()
                        .padding(horizontal = MaterialTheme.spacings.default)
                        .padding(bottom = MaterialTheme.spacings.large),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.small),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.medium)) {
                    AsyncImage(
                        model = viewModel.client.resolveImageUrl(media.posterUrl),
                        contentDescription = media.title,
                        contentScale = ContentScale.Crop,
                        modifier =
                            Modifier.width(84.dp)
                                .aspectRatio(2f / 3f)
                                .clip(MaterialTheme.shapes.small),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(text = media.title, style = MaterialTheme.typography.titleLarge)
                        val meta = buildString {
                            media.releaseYear?.let { append(it) }
                            media.friendsAverageRating?.let {
                                if (isNotEmpty()) append(" · ")
                                append("Amigos: $it/5")
                            }
                        }
                        if (meta.isNotBlank()) {
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        media.overview?.takeIf { it.isNotBlank() }?.let { ov ->
                            Text(
                                text = ov,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))

                if (media.isAvailableInLibrary && !media.jellyfinItemId.isNullOrBlank()) {
                    Button(
                        onClick = {
                            selectedMedia = null
                            openLibraryItem(media.jellyfinItemId, media.mediaType)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            painter = painterResource(CoreR.drawable.ic_play),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Assistir agora")
                    }
                } else {
                    val reqLabel =
                        when {
                            media.activeRequest == null -> "Pedir na NitroPlay"
                            media.activeRequest.hasMyVote ->
                                "Remover voto (${media.activeRequest.voteCount})"
                            else -> "Votar no pedido +1 (${media.activeRequest.voteCount})"
                        }
                    Button(
                        onClick = {
                            selectedMedia = null
                            viewModel.requestOrVote(media)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(reqLabel)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.small),
                ) {
                    FilledTonalButton(
                        onClick = {
                            selectedMedia = null
                            rateMediaTarget = media
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            painter = painterResource(CoreR.drawable.ic_star),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Avaliar")
                    }
                    OutlinedButton(
                        onClick = {
                            selectedMedia = null
                            viewModel.toggleWatchlist(media)
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            painter = painterResource(CoreR.drawable.ic_heart),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Quero Ver")
                    }
                }
            }
        }
    }

    rateMediaTarget?.let { media ->
        NitroPlayQuickRatingDialog(
            title = media.title,
            subtitle = "Avaliar no Diário NitroPlay",
            onDismiss = { rateMediaTarget = null },
            onConfirm = { rating ->
                rateMediaTarget = null
                viewModel.rateMedia(media, rating)
            },
        )
    }

    rateSessionTarget?.let { (sessionId, title) ->
        NitroPlayQuickRatingDialog(
            title = title,
            subtitle = "Avaliar sessão compartilhada",
            onDismiss = { rateSessionTarget = null },
            onConfirm = { rating ->
                rateSessionTarget = null
                viewModel.rateExistingSession(sessionId, rating)
            },
        )
    }
}

@Composable
private fun DiscoverPosterCard(
    media: NpMediaSummary,
    resolveUrl: (String?) -> String?,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier.width(136.dp).clip(MaterialTheme.shapes.small).clickable(onClick = onClick),
    ) {
        Surface(
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Box {
                AsyncImage(
                    model = resolveUrl(media.posterUrl),
                    contentDescription = media.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
                )
                val badge =
                    when {
                        media.isAvailableInLibrary -> "Disponível"
                        media.activeRequest != null -> "Pedido"
                        else -> null
                    }
                if (badge != null) {
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f),
                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                    ) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = media.title,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DiscoverShelvesTab(
    discover: NpDiscoverHome,
    resolveUrl: (String?) -> String?,
    onClickMedia: (NpMediaSummary) -> Unit,
) {
    val shelves =
        remember(discover) {
            listOf(
                    "Em alta na semana" to discover.trending,
                    "Filmes populares" to discover.popularMovies,
                    "Séries populares" to discover.popularSeries,
                    "Próximos lançamentos" to discover.upcomingMovies,
                )
                .filter { it.second.isNotEmpty() }
        }

    if (shelves.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = "Nenhum título disponível no momento.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    LazyColumn(
        contentPadding = PaddingValues(vertical = MaterialTheme.spacings.medium),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.large),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(shelves, key = { it.first }) { (title, items) ->
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.small)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = MaterialTheme.spacings.default),
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = MaterialTheme.spacings.default),
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.medium),
                ) {
                    items(items, key = { "${it.mediaType}_${it.tmdbId}" }) { media ->
                        DiscoverPosterCard(
                            media = media,
                            resolveUrl = resolveUrl,
                            onClick = { onClickMedia(media) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RequestsTab(
    requests: List<NpMediaRequest>,
    resolveUrl: (String?) -> String?,
    onVote: (NpMediaRequest) -> Unit,
    onPlay: (NpMediaRequest) -> Unit,
) {
    if (requests.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = "Nenhum pedido na fila.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(requests, key = { it.id }) { req ->
            val isAvailable =
                req.status == "available" && !req.fulfilledJellyfinItemId.isNullOrBlank()
            val statusLabel =
                when (req.status) {
                    "available" -> "Disponível"
                    "approved" -> "Aprovado"
                    "declined" -> "Recusado"
                    else -> "Pendente"
                }
            ListItem(
                modifier = Modifier.clickable { if (isAvailable) onPlay(req) else onVote(req) },
                leadingContent = {
                    AsyncImage(
                        model = resolveUrl(req.media.posterUrl),
                        contentDescription = req.media.title,
                        contentScale = ContentScale.Crop,
                        modifier =
                            Modifier.width(42.dp)
                                .aspectRatio(2f / 3f)
                                .clip(MaterialTheme.shapes.extraSmall),
                    )
                },
                headlineContent = { Text(req.media.title) },
                supportingContent = { Text("Pedido por ${req.requestedBy.name} · $statusLabel") },
                trailingContent = {
                    Text(
                        text = if (isAvailable) "Assistir" else "+1 (${req.voteCount})",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                },
            )
        }
    }
}

@Composable
private fun SearchTab(
    results: List<NpMediaSummary>?,
    searching: Boolean,
    resolveUrl: (String?) -> String?,
    onSearch: (String) -> Unit,
    onClickMedia: (NpMediaSummary) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxSize().padding(MaterialTheme.spacings.default),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.medium),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Buscar filme ou série para pedir ou avaliar") },
            singleLine = true,
            leadingIcon = {
                Icon(painter = painterResource(CoreR.drawable.ic_search), contentDescription = null)
            },
            trailingIcon = {
                if (searching) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                } else if (query.isNotBlank()) {
                    TextButton(onClick = { onSearch(query) }) { Text("Buscar") }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch(query) }),
            modifier = Modifier.fillMaxWidth(),
        )

        when {
            results == null -> {
                Text(
                    text = "Digite o título para procurar no catálogo global e pedir na NitroPlay.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            results.isEmpty() -> {
                Text(
                    text = "Nenhum resultado encontrado.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(results, key = { "${it.mediaType}_${it.tmdbId}" }) { media ->
                        ListItem(
                            modifier = Modifier.clickable { onClickMedia(media) },
                            leadingContent = {
                                AsyncImage(
                                    model = resolveUrl(media.posterUrl),
                                    contentDescription = media.title,
                                    contentScale = ContentScale.Crop,
                                    modifier =
                                        Modifier.width(42.dp)
                                            .aspectRatio(2f / 3f)
                                            .clip(MaterialTheme.shapes.extraSmall),
                                )
                            },
                            headlineContent = { Text(media.title) },
                            supportingContent = {
                                Text(
                                    buildString {
                                        append(if (media.mediaType == "tv") "Série" else "Filme")
                                        media.releaseYear?.let { append(" · $it") }
                                        if (media.isAvailableInLibrary) append(" · Disponível")
                                    },
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ActivityTab(
    feed: List<NpActivityFeedItem>,
    notifications: NpNotificationListResponse,
    onMarkAllRead: () -> Unit,
    onRateSession: (String, String) -> Unit,
) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        if (notifications.items.isNotEmpty()) {
            item {
                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .padding(horizontal = MaterialTheme.spacings.default, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Notificações (${notifications.unreadCount} não lidas)",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (notifications.unreadCount > 0) {
                        TextButton(onClick = onMarkAllRead) { Text("Marcar lidas") }
                    }
                }
            }
            items(notifications.items.take(8), key = { it.id }) { n ->
                val canRate = n.type == "tagged_watch" && !n.referenceId.isNullOrBlank()
                ListItem(
                    modifier =
                        Modifier.clickable(enabled = canRate) {
                            n.referenceId?.let { onRateSession(it, n.title) }
                        },
                    headlineContent = { Text(n.title) },
                    supportingContent = { Text(n.body) },
                    trailingContent =
                        if (canRate) {
                            {
                                Text(
                                    "Avaliar",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        } else null,
                )
            }
        }

        item {
            Text(
                text = "Atividade dos amigos",
                style = MaterialTheme.typography.titleSmall,
                modifier =
                    Modifier.padding(
                        horizontal = MaterialTheme.spacings.default,
                        vertical = 12.dp,
                    ),
            )
        }

        if (feed.isEmpty()) {
            item {
                Text(
                    text = "Nenhuma atividade recente.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = MaterialTheme.spacings.default),
                )
            }
        } else {
            items(feed, key = { it.id }) { ev ->
                val action =
                    when (ev.eventType) {
                        "watch_session" ->
                            if (ev.session?.isGroupSession == true) "assistiu em grupo"
                            else "assistiu"
                        "rating" -> "avaliou"
                        "request" -> "pediu na NitroPlay"
                        "request_available" -> "adicionou à biblioteca"
                        else -> "interagiu com"
                    }
                val supporting =
                    ev.session?.let { s ->
                        val participants =
                            s.participants.joinToString(", ") { p ->
                                p.rating?.let {
                                    "${p.user.name} (${it.toString().removeSuffix(".0")}/5)"
                                } ?: p.user.name
                            }
                        val loc = s.location?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""
                        "$participants$loc"
                    }
                ListItem(
                    modifier =
                        Modifier.clickable(enabled = ev.session != null) {
                            ev.session?.let { s -> onRateSession(s.id, ev.media?.title ?: "") }
                        },
                    headlineContent = {
                        Text("${ev.actor.name} $action ${ev.media?.title ?: ""}")
                    },
                    supportingContent = supporting?.let { { Text(it) } },
                )
            }
        }
    }
}

@Composable
private fun DiaryTab(
    diary: List<NpWatchSession>,
    resolveUrl: (String?) -> String?,
    onRateSession: (String, String) -> Unit,
) {
    if (diary.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = "Seu diário está vazio. Tudo que você assistir entra automaticamente.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(MaterialTheme.spacings.large),
            )
        }
        return
    }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(diary, key = { it.id }) { s ->
            val details = buildString {
                append(s.watchedAtUtc.take(10))
                s.location?.takeIf { it.isNotBlank() }?.let { append(" · $it") }
                if (s.participants.size > 1) {
                    append(" · Com ${s.participants.joinToString(", ") { it.user.name }}")
                }
            }
            ListItem(
                modifier = Modifier.clickable { onRateSession(s.id, s.media.title) },
                leadingContent = {
                    AsyncImage(
                        model = resolveUrl(s.media.posterUrl),
                        contentDescription = s.media.title,
                        contentScale = ContentScale.Crop,
                        modifier =
                            Modifier.width(42.dp)
                                .aspectRatio(2f / 3f)
                                .clip(MaterialTheme.shapes.extraSmall),
                    )
                },
                headlineContent = { Text(s.media.title) },
                supportingContent = { Text(details) },
                trailingContent = {
                    Text(
                        "Avaliar",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                },
            )
        }
    }
}
