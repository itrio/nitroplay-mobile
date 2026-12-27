package dev.jdtech.jellyfin.nitroplay

import android.content.Context
import android.widget.Toast
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

data class NitroPlayWatchRoomUiState(
    val watchRoom: NpActiveWatchRoom? = null,
    val friends: List<NpUserSummary> = emptyList(),
    val showWatchRoomDialog: Boolean = false,
    val openedAutomatically: Boolean = false,
    val pendingRatingPrompt: NpPendingWatchPrompt? = null,
) {
    val activeCompanionCount: Int
        get() = watchRoom?.takeIf { it.isActive }?.companions?.size ?: 0

    val activeCompanionsSummary: String?
        get() {
            val room = watchRoom ?: return null
            if (!room.isActive || room.companions.isEmpty()) return null
            return room.companions.joinToString(", ") { it.name }
        }
}

/**
 * Process-wide singleton that persists Collective Watch Session state across all
 * screen transitions and Activity recreations so startup prompts never re-open mid-session.
 */
@Singleton
class NitroPlaySessionManager
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val client: NitroPlaySocialClient,
    private val appPreferences: AppPreferences,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val promptedUsersInSession = mutableSetOf<String>()
    private val dismissedPromptIds = mutableSetOf<String>()

    private val _state = MutableStateFlow(NitroPlayWatchRoomUiState())
    val state: StateFlow<NitroPlayWatchRoomUiState> = _state.asStateFlow()

    private suspend fun toast(msg: String) {
        withContext(Dispatchers.Main) {
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun onSessionActive() {
        val userId = client.currentUserId() ?: return
        val userKey = userId.replace("-", "").lowercase()
        val alreadyPrompted = userKey in promptedUsersInSession

        scope.launch {
            try {
                val room = client.getWatchRoom()
                val friends =
                    client.getUsers().filter { it.id.replace("-", "").lowercase() != userKey }
                val askOnStart = appPreferences.getValue(appPreferences.askWatchRoomOnStart)
                val shouldAutoPrompt = !alreadyPrompted && askOnStart && friends.isNotEmpty()
                if (!alreadyPrompted) {
                    promptedUsersInSession.add(userKey)
                }
                _state.update { current ->
                    val showNow = current.showWatchRoomDialog || shouldAutoPrompt
                    current.copy(
                        watchRoom = room,
                        friends = friends,
                        showWatchRoomDialog = showNow,
                        openedAutomatically =
                            if (current.showWatchRoomDialog) current.openedAutomatically
                            else shouldAutoPrompt,
                    )
                }
            } catch (ex: Exception) {
                Timber.d(ex, "Could not sync NitroPlay WatchRoom on session start")
            }
        }
    }

    fun openWatchRoomManually() {
        val userId = client.currentUserId() ?: return
        val userKey = userId.replace("-", "").lowercase()
        promptedUsersInSession.add(userKey)

        scope.launch {
            try {
                val room = client.getWatchRoom()
                val friends =
                    client.getUsers().filter { it.id.replace("-", "").lowercase() != userKey }
                _state.update {
                    it.copy(
                        watchRoom = room,
                        friends = friends,
                        showWatchRoomDialog = true,
                        openedAutomatically = false,
                    )
                }
            } catch (ex: Exception) {
                Timber.w(ex, "Could not load friends for WatchRoom")
                toast("Não foi possível carregar os usuários")
            }
        }
    }

    fun dismissWatchRoomDialog(disableFuturePrompts: Boolean = false) {
        client.currentUserId()?.replace("-", "")?.lowercase()?.let {
            promptedUsersInSession.add(it)
        }
        if (disableFuturePrompts) {
            appPreferences.setValue(appPreferences.askWatchRoomOnStart, false)
        }
        _state.update { it.copy(showWatchRoomDialog = false, openedAutomatically = false) }
    }

    fun saveWatchRoom(companionIds: List<String>, disableFuturePrompts: Boolean = false) {
        client.currentUserId()?.replace("-", "")?.lowercase()?.let {
            promptedUsersInSession.add(it)
        }
        if (disableFuturePrompts) {
            appPreferences.setValue(appPreferences.askWatchRoomOnStart, false)
        }
        _state.update { it.copy(showWatchRoomDialog = false, openedAutomatically = false) }

        scope.launch {
            try {
                // Location is always resolved automatically by the server from the device
                val updated = client.setWatchRoom(companionIds, customLocationName = null)
                _state.update { it.copy(watchRoom = updated) }
                val msg =
                    if (updated.isActive && updated.companions.isNotEmpty()) {
                        "Assistindo com ${updated.companions.joinToString(", ") { it.name }}"
                    } else {
                        "Assistindo sozinho"
                    }
                toast(msg)
            } catch (ex: Exception) {
                Timber.w(ex, "Could not save WatchRoom")
            }
        }
    }

    fun onPlaybackFinished() {
        if (client.currentUserId() == null) return
        scope.launch {
            val prompts = client.getPendingPrompts()
            val next = prompts.firstOrNull { it.id !in dismissedPromptIds }
            if (next != null) {
                _state.update { it.copy(pendingRatingPrompt = next) }
            }
        }
    }

    fun dismissRatingPrompt() {
        val current = _state.value.pendingRatingPrompt ?: return
        dismissedPromptIds.add(current.id)
        _state.update { it.copy(pendingRatingPrompt = null) }
        scope.launch { client.dismissPrompt(current.id) }
    }

    fun submitQuickRating(rating: Double?) {
        val current = _state.value.pendingRatingPrompt ?: return
        dismissedPromptIds.add(current.id)
        _state.update { it.copy(pendingRatingPrompt = null) }
        if (rating == null) {
            scope.launch { client.dismissPrompt(current.id) }
            return
        }
        scope.launch {
            try {
                if (!current.sessionId.isNullOrBlank()) {
                    client.rateSession(
                        current.sessionId,
                        NpRateSessionRequest(rating = rating, liked = rating >= 4.5),
                    )
                } else {
                    client.createSession(
                        NpCreateSessionRequest(
                            tmdbId = current.tmdbId,
                            mediaType = current.mediaType,
                            seasonNumber = current.seasonNumber,
                            episodeNumber = current.episodeNumber,
                            jellyfinItemId = current.jellyfinItemId,
                            rating = rating,
                            dismissPromptId = current.id,
                            fallbackTitle = current.title,
                            fallbackPosterPath = current.posterUrl,
                        ),
                    )
                }
                toast("Avaliação salva (${rating.toString().removeSuffix(".0")}/5)")
            } catch (ex: Exception) {
                Timber.e(ex, "Failed to submit quick rating")
                toast("Erro ao salvar avaliação")
            }
        }
    }
}
