package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.rhythm.RhythmRepository
import ai.ebbflow.baseline.app.rhythm.RhythmState
import ai.ebbflow.rhythm.SourceRules
import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class RhythmViewModel(app: Application) : AndroidViewModel(app) {
    val repo = RhythmRepository.get(app)
    val state: StateFlow<RhythmState> = repo.state

    private val _message = MutableStateFlow<String?>(null)
    /** One short line after something the person started finishes, shown once. */
    val message: StateFlow<String?> = _message
    fun messageShown() { _message.value = null }

    init { sync() }

    fun sync() = viewModelScope.launch { repo.sync() }

    fun refreshSources() = viewModelScope.launch { repo.refreshSources() }

    fun select(key: String, on: Boolean) = viewModelScope.launch { repo.setSelected(key, on) }

    fun setRules(rules: SourceRules) = viewModelScope.launch { repo.setRules(rules); _message.value = "Your record was settled again under the new rule." }

    fun watchPhone() = viewModelScope.launch { repo.watchPhone() }

    fun export(uri: Uri) = viewModelScope.launch {
        if (repo.sampleMode) return@launch
        runCatching {
            getApplication<Application>().contentResolver.openOutputStream(uri)?.use { repo.export(it) }
        }.onSuccess { _message.value = "Your record was saved." }
            .onFailure { _message.value = "The export did not finish: ${it.message ?: "unknown error"}." }
    }

    fun enterSample(days: Int = 120, density: Double = 1.0) = viewModelScope.launch { repo.enterSample(days, density) }

    fun leaveSample() = viewModelScope.launch { repo.leaveSample(); repo.sync() }

    fun withdraw(id: String) = viewModelScope.launch {
        val n = repo.withdraw(id)
        _message.value = "Withdrew ${plural(n, "reading")}. Ebbflow will not read this source until you connect it again."
    }

    fun reconnect(id: String) = viewModelScope.launch { repo.reconnect(id); repo.sync() }

    fun saveBaseline(uri: Uri) = viewModelScope.launch {
        val file = state.value.baselineHistory.firstOrNull() ?: return@launch
        getApplication<Application>().contentResolver.openOutputStream(uri)?.use { it.write(file.toJson().toByteArray()) }
    }
}
