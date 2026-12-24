package cc.tomko.outify.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.tomko.outify.core.SpClient
import cc.tomko.outify.core.model.OutifyUri
import cc.tomko.outify.core.spirc.SpircWrapper
import cc.tomko.outify.data.repository.FriendActivity
import cc.tomko.outify.data.repository.parseFriendActivity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class FriendActivityState(
    /** Null until the first successful load. */
    val friends: List<FriendActivity>? = null,
    val failed: Boolean = false,
)

@HiltViewModel
class FriendActivityViewModel @Inject constructor(
    private val spClient: SpClient,
    private val spirc: SpircWrapper,
) : ViewModel() {
    private val _state = MutableStateFlow(FriendActivityState())
    val state = _state.asStateFlow()

    /** A failed refresh keeps the list already shown. */
    suspend fun refresh() {
        if (_state.value.failed) _state.value = _state.value.copy(failed = false)
        // Also catches the UnsatisfiedLinkError of a native library built before this feature.
        val result = withContext(Dispatchers.IO) {
            runCatching { parseFriendActivity(requireNotNull(spClient.getFriendActivity())) }
        }
        // Only the error type: the body and messages can name the user's friends.
        result.exceptionOrNull()?.let { Log.w("FriendActivity", "cannot load: ${it.javaClass.simpleName}") }
        _state.value = result.fold(
            onSuccess = { FriendActivityState(friends = it) },
            onFailure = { _state.value.copy(failed = true) },
        )
    }

    fun retry() {
        viewModelScope.launch { refresh() }
    }

    fun play(uri: String) {
        viewModelScope.launch(Dispatchers.IO) { spirc.load(OutifyUri.fromUriString(uri), null) }
    }
}
