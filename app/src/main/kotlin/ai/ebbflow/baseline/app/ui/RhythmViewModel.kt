package ai.ebbflow.baseline.app.ui

import ai.ebbflow.baseline.app.rhythm.RhythmRepository
import ai.ebbflow.baseline.app.rhythm.RhythmState
import ai.ebbflow.baseline.app.rhythm.Backup
import ai.ebbflow.rhythm.Age
import ai.ebbflow.rhythm.NotARecord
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

    private val backups = Backup(app)
    private val _backup = MutableStateFlow(backups.status())
    val backup: StateFlow<Backup.Status> = _backup
    private val _writing = MutableStateFlow(false)
    val writing: StateFlow<Boolean> = _writing
    private val _restoring = MutableStateFlow<Restoring?>(null)
    val restoring: StateFlow<Restoring?> = _restoring

    private fun backing(work: suspend () -> Boolean) = viewModelScope.launch {
        _writing.value = true; _backup.value = backups.status()
        val ok = runCatching { work() }.getOrDefault(false)
        _writing.value = false; _backup.value = backups.status()
        _message.value = if (ok) "Your backup was written and opened again to check it." else "The backup was not written. Try another folder."
    }

    val backupActions = BackupActions(
        start = { uri, pass -> backing { backups.start(uri, pass) } },
        now = { backing { backups.run() } },
        stop = { backups.stop(); _backup.value = backups.status(); _message.value = "Backups stopped. The files already written are still in your folder." },
        check = ::check,
        restore = ::restore,
        cancel = { _restoring.value = null },
    )

    private fun open(uri: Uri) = getApplication<Application>().contentResolver.openInputStream(uri) ?: throw NotARecord("That file could not be opened.")

    private fun check(uri: Uri, pass: CharArray?) { viewModelScope.launch {
        _restoring.value = Restoring.Working
        runCatching { repo.check({ open(uri) }, pass) }
            .onSuccess { _restoring.value = Restoring.Confirm(uri, pass, it) }
            .onFailure { trouble(it, uri) }
    } }

    private fun restore(uri: Uri, pass: CharArray?) { viewModelScope.launch {
        _restoring.value = Restoring.Working
        runCatching { repo.restore({ open(uri) }, pass) }
            .onSuccess { _restoring.value = null; _message.value = "Your record was restored: ${plural(it.readings, "reading")}."; repo.sync() }
            .onFailure { trouble(it, uri) }
    } }

    private fun trouble(e: Throwable, uri: Uri) {
        _restoring.value = when (e) { is RhythmRepository.Locked -> Restoring.Passphrase(uri); is Age.WrongPassphrase -> Restoring.Passphrase(uri, wrong = true); else -> null }
        if (_restoring.value == null) _message.value = if (e is NotARecord || e is Age.Damaged) e.message else "That file could not be restored."
    }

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
