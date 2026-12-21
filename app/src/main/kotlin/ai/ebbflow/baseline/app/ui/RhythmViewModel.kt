package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.rhythm.RhythmRepository
import ai.ebbflow.baseline.app.rhythm.RhythmState
import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class RhythmViewModel(app: Application) : AndroidViewModel(app) {
    val repo = RhythmRepository.get(app)
    val state: StateFlow<RhythmState> = repo.state

    init { sync() }

    fun sync() = viewModelScope.launch { repo.sync() }

    fun refreshSources() = viewModelScope.launch { repo.refreshSources() }

    fun select(key: String, on: Boolean) = viewModelScope.launch { repo.setSelected(key, on) }

    fun export(uri: Uri) = viewModelScope.launch {
        getApplication<Application>().contentResolver.openOutputStream(uri)?.use { repo.export(it) }
    }

    fun saveBaseline(uri: Uri) = viewModelScope.launch {
        val file = state.value.baselineHistory.firstOrNull() ?: return@launch
        getApplication<Application>().contentResolver.openOutputStream(uri)?.use { it.write(file.toJson().toByteArray()) }
    }
}
