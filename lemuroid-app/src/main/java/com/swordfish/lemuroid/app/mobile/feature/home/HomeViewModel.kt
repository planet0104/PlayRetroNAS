package com.swordfish.lemuroid.app.mobile.feature.home

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.swordfish.lemuroid.app.shared.library.PendingOperationsMonitor
import com.swordfish.lemuroid.app.shared.settings.LibrarySourceActivity
import com.swordfish.lemuroid.lib.core.CoresSelection
import com.swordfish.lemuroid.lib.library.GameSystem
import com.swordfish.lemuroid.lib.library.SystemID
import com.swordfish.lemuroid.lib.library.db.RetrogradeDatabase
import com.swordfish.lemuroid.lib.library.db.dao.SystemCount
import com.swordfish.lemuroid.lib.library.db.entity.Game
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class HomeViewModel(
    appContext: Context,
    private val retrogradeDb: RetrogradeDatabase,
    private val coresSelection: CoresSelection,
) : ViewModel() {
    companion object {
        const val DEBOUNCE_TIME = 100L

        // Tabs follow this order. Systems that are not listed stay after these, by name.
        // China home and arcade popularity, most familiar machines first.
        private val SYSTEM_ORDER =
            listOf(
                "nes",
                "fbneo",
                "md",
                "snes",
                "gb",
                "psx",
                "gba",
                "gbc",
                "nds",
                "psp",
                "dos",
                "pce",
                "n64",
                "sms",
                "gg",
                "ws",
                "wsc",
                "ngp",
                "ngc",
            )
    }

    class Factory(
        val appContext: Context,
        val retrogradeDb: RetrogradeDatabase,
        val coresSelection: CoresSelection,
    ) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HomeViewModel(appContext, retrogradeDb, coresSelection) as T
        }
    }

    data class UIState(
        val systems: List<SystemCount> = emptyList(),
        val selectedSystemId: String? = null,
        val games: List<Game> = emptyList(),
        val indexInProgress: Boolean = true,
        val showNoNotificationPermissionCard: Boolean = false,
        val showNoMicrophonePermissionCard: Boolean = false,
        val showNoGamesCard: Boolean = false,
        val loaded: Boolean = false,
    )

    private val microphonePermissionEnabledState = MutableStateFlow(true)
    private val notificationsPermissionEnabledState = MutableStateFlow(true)
    private val selectedSystemId = MutableStateFlow<String?>(null)
    private val uiStates = MutableStateFlow(UIState())

    fun getViewStates(): StateFlow<UIState> {
        return uiStates
    }

    fun changeLocalStorageFolder(context: Context) {
        LibrarySourceActivity.show(context)
    }

    fun updatePermissions(context: Context) {
        notificationsPermissionEnabledState.value = isNotificationsPermissionGranted(context)
        microphonePermissionEnabledState.value = isMicrophonePermissionGranted(context)
    }

    fun selectSystem(systemId: String) {
        selectedSystemId.value = systemId
    }

    fun selectAdjacentSystem(offset: Int) {
        val systems = uiStates.value.systems
        if (systems.isEmpty()) return
        val current = systems.indexOfFirst { it.systemId == selectedSystemId.value }.coerceAtLeast(0)
        val next = (current + offset).mod(systems.size)
        selectedSystemId.value = systems[next].systemId
    }

    private fun isNotificationsPermissionGranted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true
        }
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun isMicrophonePermissionGranted(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    init {
        viewModelScope.launch {
            val systemsFlow =
                retrogradeDb.gameDao().selectSystemsWithCount()
                    .map { systems -> systems.sortedWith(compareBy({ orderOf(it.systemId) }, { it.systemId })) }

            val gamesFlow =
                combine(systemsFlow, selectedSystemId) { systems, selected ->
                    val systemId =
                        selected?.takeIf { id -> systems.any { it.systemId == id } }
                            ?: systems.firstOrNull()?.systemId
                    if (systemId != null && systemId != selected) {
                        selectedSystemId.value = systemId
                    }
                    systemId
                }.flatMapLatest { systemId ->
                    if (systemId == null) {
                        flowOf(emptyList())
                    } else {
                        retrogradeDb.gameDao().observeBySystem(systemId)
                    }
                }

            combine(
                combine(systemsFlow, selectedSystemId, gamesFlow) { systems, selected, games ->
                    Triple(systems, selected, games)
                },
                indexingInProgress(appContext),
                notificationsPermissionEnabledState,
                microphoneNotification(retrogradeDb),
            ) { library, indexInProgress, notificationsEnabled, showMicrophoneCard ->
                val (systems, selected, games) = library
                UIState(
                    systems = systems,
                    selectedSystemId = selected ?: systems.firstOrNull()?.systemId,
                    games = games,
                    indexInProgress = indexInProgress,
                    showNoNotificationPermissionCard = !notificationsEnabled,
                    showNoMicrophonePermissionCard = showMicrophoneCard,
                    showNoGamesCard = systems.isEmpty(),
                    loaded = true,
                )
            }
                .debounce(DEBOUNCE_TIME)
                .flowOn(Dispatchers.IO)
                .collect { uiStates.value = it }
        }
    }

    private fun orderOf(systemId: String): Int {
        val index = SYSTEM_ORDER.indexOf(systemId)
        return if (index >= 0) index else SYSTEM_ORDER.size
    }

    private fun indexingInProgress(appContext: Context) =
        PendingOperationsMonitor(appContext).isDirectoryScanInProgress()

    private fun dsGamesCount(retrogradeDb: RetrogradeDatabase): Flow<Int> {
        return retrogradeDb.gameDao().selectSystemsWithCount()
            .map { systems ->
                systems
                    .firstOrNull { it.systemId == SystemID.NDS.dbname }
                    ?.count
                    ?: 0
            }
            .distinctUntilChanged()
    }

    private fun microphoneNotification(db: RetrogradeDatabase): Flow<Boolean> {
        return microphonePermissionEnabledState
            .flatMapLatest { isMicrophoneEnabled ->
                if (isMicrophoneEnabled) {
                    flowOf(false)
                } else {
                    combine(
                        ndsCoreSupportsMicrophone(),
                        dsGamesCount(db),
                    ) { supportsMicrophone, dsCount ->
                        supportsMicrophone && dsCount > 0
                    }
                }
                    .distinctUntilChanged()
            }
    }

    private fun ndsCoreSupportsMicrophone(): Flow<Boolean> {
        return flow {
            val ndsSystem = GameSystem.findById(SystemID.NDS.dbname)
            emit(coresSelection.getCoreConfigForSystem(ndsSystem).supportsMicrophone)
        }
    }
}
